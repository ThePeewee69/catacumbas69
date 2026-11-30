package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.media.PlexAuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Signing in to Plex from Settings → Plex, as Sonarr's "Authenticate with Plex.tv" (orch.md decision 126). Under
 * {@code /api/v1}, so only through the Dex session, never with the API key; the token is never in an answer.
 */
@Tag(name = "Plex sign-in (Catasonarr's own)")
@RestController
@RequestMapping("/api/v1/plex/auth")
public class PlexAuthController {

    private final PlexAuthService auth;

    /**
     * Creates the controller.
     *
     * @param auth Plex's sign-in
     */
    public PlexAuthController(PlexAuthService auth) {
        this.auth = auth;
    }

    /**
     * Starts a sign-in: a PIN from plex.tv and the address of plex.tv's sign-in page for it.
     *
     * @return {@code id} and {@code url}
     */
    @Operation(summary = "Start signing in to Plex")
    @PostMapping
    public Map<String, Object> start() {
        PlexAuthService.Pin pin = auth.start();
        return Map.of("id", pin.id(), "url", pin.url());
    }

    /**
     * Whether the sign-in with a PIN ended; when it did, Catasonarr keeps the token.
     *
     * @param id the PIN's id
     * @param principal who
     * @param request the request
     * @return {@code done}
     */
    @Operation(summary = "Whether signing in to Plex ended")
    @GetMapping("/{id}")
    public Map<String, Object> check(@PathVariable long id, Principal principal, HttpServletRequest request) {
        return Map.of("done", auth.check(id, RequestActor.of(principal, request)));
    }
}
