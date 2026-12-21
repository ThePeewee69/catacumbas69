package com.catacumbas69.catarr.controller;

import com.catacumbas69.catarr.imdb.ImdbDatasets;
import com.catacumbas69.catarr.imdb.OmdbService;
import com.catacumbas69.catarr.model.ImdbState;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * IMDb's files and OMDb's key (orch.md decision 200), for Settings → General → IMDb. Under {@code /api/v1}: only
 * through the Dex session; OMDb's key is never in an answer.
 */
@Tag(name = "IMDb and OMDb (own)")
@RestController
@RequestMapping("/api/v1")
public class ImdbController {

    private final ImdbDatasets datasets;
    private final OmdbService omdb;

    /**
     * Creates the controller.
     *
     * @param datasets IMDb's files
     * @param omdb OMDb
     */
    public ImdbController(ImdbDatasets datasets, OmdbService omdb) {
        this.datasets = datasets;
        this.omdb = omdb;
    }

    /**
     * Where IMDb's files stand, and OMDb's key (whether there is one) and requests today.
     *
     * @return {@code files}, {@code loadedAt}, {@code lastResult}, {@code series}, {@code episodes},
     *         {@code loading} and {@code omdb}
     */
    @Operation(summary = "IMDb's files and OMDb")
    @GetMapping("/imdb")
    public Map<String, Object> status() {
        ImdbState s = datasets.state();
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("files", s.files());
        v.put("loadedAt", s.loadedAt());
        v.put("lastResult", s.lastResult());
        v.put("series", s.series());
        v.put("episodes", s.episodes());
        v.put("wanted", s.loadedFor() == null ? 0 : s.loadedFor().size());
        v.put("loading", datasets.loading());
        v.put("omdb", omdb.view());
        return v;
    }

    /**
     * Checks IMDb's files now, on their own thread: downloads what changed and reads it.
     *
     * @param principal who
     * @param request the request
     * @return what it did
     */
    @Operation(summary = "Check IMDb's files now")
    @PostMapping("/imdb/check")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> check(Principal principal, HttpServletRequest request) {
        return Map.of("message", datasets.start(RequestActor.of(principal, request)));
    }

    /**
     * Keeps OMDb's key, after testing it; {@code ********} keeps the one kept, empty removes it. Audited.
     *
     * @param body {@code apiKey}
     * @param principal who
     * @param request the request
     * @return OMDb's view
     */
    @Operation(summary = "Save OMDb's key")
    @PutMapping("/omdb")
    public Map<String, Object> save(@RequestBody Map<String, String> body, Principal principal,
                                    HttpServletRequest request) {
        omdb.save(body.get("apiKey"), RequestActor.of(principal, request));
        return omdb.view();
    }

    /**
     * Tests a key, or the one kept, with one request.
     *
     * @param body {@code apiKey}
     * @return OMDb's view
     */
    @Operation(summary = "Test OMDb's key")
    @PostMapping("/omdb/test")
    public Map<String, Object> test(@RequestBody Map<String, String> body) {
        omdb.test(body.get("apiKey"));
        return omdb.view();
    }
}
