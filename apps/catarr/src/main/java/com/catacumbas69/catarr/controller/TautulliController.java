package com.catacumbas69.catarr.controller;

import com.catacumbas69.catarr.tautulli.TautulliService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tautulli's address and key (orch.md decision 217), for Settings and for the menu. Under {@code /api/v1}: only
 * through the Dex session; the key is never in an answer.
 */
@Tag(name = "Tautulli (own)")
@RestController
@RequestMapping("/api/v1/tautulli")
public class TautulliController {

    private final TautulliService tautulli;

    /**
     * Creates the controller.
     *
     * @param tautulli Tautulli
     */
    public TautulliController(TautulliService tautulli) {
        this.tautulli = tautulli;
    }

    /**
     * Whether Tautulli is set, and how its readings go.
     *
     * @return {@link TautulliService#view()}
     */
    @Operation(summary = "Tautulli's connection, without its key")
    @GetMapping
    public Map<String, Object> view() {
        return tautulli.view();
    }

    /**
     * Keeps the address and the key once Tautulli accepts them, and reads its history at once. Audited.
     *
     * @param body {@code url} and {@code apiKey}; {@code ********} keeps the key kept
     * @param principal who
     * @param request the request
     * @return the view
     */
    @Operation(summary = "Save Tautulli's address and key")
    @PutMapping
    public Map<String, Object> save(@RequestBody Map<String, String> body, Principal principal,
                                    HttpServletRequest request) {
        tautulli.save(body.get("url"), body.get("apiKey"), RequestActor.of(principal, request));
        tautulli.readSoon();
        return tautulli.view();
    }

    /**
     * Forgets the address and the key. Audited.
     *
     * @param principal who
     * @param request the request
     * @return the view
     */
    @Operation(summary = "Remove Tautulli's address and key")
    @DeleteMapping
    public Map<String, Object> remove(Principal principal, HttpServletRequest request) {
        tautulli.remove(RequestActor.of(principal, request));
        return tautulli.view();
    }

    /**
     * Tests an address and a key. Audited.
     *
     * @param body {@code url} and {@code apiKey}; {@code ********} tests the key kept
     * @param principal who
     * @param request the request
     * @return the view
     */
    @Operation(summary = "Test Tautulli's address and key")
    @PostMapping("/test")
    public Map<String, Object> test(@RequestBody Map<String, String> body, Principal principal,
                                    HttpServletRequest request) {
        tautulli.test(body.get("url"), body.get("apiKey"), RequestActor.of(principal, request));
        return tautulli.view();
    }
}
