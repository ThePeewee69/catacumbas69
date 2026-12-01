package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.jackett.JackettService;
import com.catacumbas69.catasonarr.model.JackettSettings;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Jackett in Settings → Indexers (orch.md decision 132, Catasonarr's own, through the Dex session): its address, its
 * API key (never shown: {@code ********} when kept), whether its indexers are kept, and the last sync. In the
 * controller package, so its refusals (400 with why) go through {@link ApiExceptionHandler} like the others.
 */
@Tag(name = "Jackett (Catasonarr's own)")
@RestController
@RequestMapping("/api/v1/jackett")
public class JackettController {

    private final JackettService jackett;

    /**
     * Creates the controller.
     *
     * @param jackett Jackett
     */
    public JackettController(JackettService jackett) {
        this.jackett = jackett;
    }

    /**
     * The settings, without the key.
     *
     * @return {@code url}, {@code apiKey} ({@code ********} or empty), {@code enabled}, {@code lastSync},
     *         {@code lastResult}
     */
    @Operation(summary = "Jackett's settings")
    @GetMapping
    public ResponseEntity<Map<String, Object>> get() {
        return view(jackett.settings());
    }

    /**
     * Saves the settings and syncs (or removes Jackett's indexers when turned off).
     *
     * @param body {@code url}, {@code apiKey}, {@code enabled}
     * @param principal who
     * @param request the request
     * @return the settings
     */
    @Operation(summary = "Save Jackett's settings and sync its indexers")
    @PutMapping
    public ResponseEntity<Map<String, Object>> save(@RequestBody Map<String, Object> body, Principal principal,
                                                    HttpServletRequest request) {
        return view(jackett.save(text(body.get("url")), text(body.get("apiKey")),
                Boolean.TRUE.equals(body.get("enabled")), RequestActor.of(principal, request)));
    }

    /**
     * Reads the API key from Jackett itself (when it has no admin password) and keeps it.
     *
     * @param body {@code url}
     * @param principal who
     * @param request the request
     * @return the settings, the key as {@code ********}
     */
    @Operation(summary = "Read Jackett's API key from Jackett")
    @PostMapping("/apikey")
    public ResponseEntity<Map<String, Object>> apiKey(@RequestBody Map<String, Object> body, Principal principal,
                                                      HttpServletRequest request) {
        return view(jackett.fetchApiKey(text(body.get("url")), RequestActor.of(principal, request)));
    }

    /**
     * Tests an address and key.
     *
     * @param body {@code url}, {@code apiKey}
     * @return {@code indexers}: how many of Jackett's indexers search TV
     */
    @Operation(summary = "Test Jackett")
    @PostMapping("/test")
    public Map<String, Object> test(@RequestBody Map<String, Object> body) {
        return Map.of("indexers", jackett.test(text(body.get("url")), text(body.get("apiKey"))));
    }

    /**
     * Syncs now.
     *
     * @param principal who
     * @param request the request
     * @return the settings, with what the sync did
     */
    @Operation(summary = "Sync Jackett's indexers now")
    @PostMapping("/sync")
    public ResponseEntity<Map<String, Object>> sync(Principal principal, HttpServletRequest request) {
        return view(jackett.sync(RequestActor.of(principal, request)));
    }

    private static ResponseEntity<Map<String, Object>> view(JackettSettings s) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", s.url());
        out.put("apiKey", s.apiKey() == null || s.apiKey().isEmpty() ? "" : "********");
        out.put("enabled", s.enabled());
        out.put("lastSync", s.lastSync());
        out.put("lastResult", s.lastResult());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(out);
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }
}
