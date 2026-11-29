package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.config.AuthProperties;
import com.catacumbas69.catasonarr.service.CatasonarrEvents;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Catasonarr's own {@code /api/v1/apikey} (orch.md decision 123): the API key of the API v3 (the Sonarr's it
 * replaces), for Settings → General's <em>Show</em> and <em>Copy</em>. Behind the Dex session only: under
 * {@code /api/v1}, Sonarr's API key itself never reaches it. Each read is an event (who saw it, never the key), and
 * the answer is never cached.
 */
@Tag(name = "API key (Catasonarr)")
@RestController
public class ApiKeyController {

    private final AuthProperties auth;
    private final CatasonarrEvents events;

    /**
     * Creates the controller.
     *
     * @param auth where the key is ({@code CATASONARR_AUTH_API_KEY}, Secret {@code catasonarr-api-key})
     * @param events events
     */
    public ApiKeyController(AuthProperties auth, CatasonarrEvents events) {
        this.auth = auth;
        this.events = events;
    }

    /**
     * The API key.
     *
     * @param principal who
     * @param request the request
     * @return {@code apiKey}: the key, or empty without one (profile {@code no-auth})
     */
    @Operation(summary = "The API key of the API v3 (Dex session only)")
    @GetMapping("/api/v1/apikey")
    public ResponseEntity<Map<String, String>> apiKey(Principal principal, HttpServletRequest request) {
        String key = auth.apiKey() == null ? "" : auth.apiKey().strip();
        events.action("apikey", "revealed", "API key", RequestActor.of(principal, request), Map.of());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("apiKey", key));
    }
}
