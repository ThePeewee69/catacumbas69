package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.SeriesService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The titles saved to search a series by (orch.md decision 181, Catasonarr's own): saved from the interactive
 * search, seen and forgotten there and in Edit. They are searched first, and never used to recognise a release.
 */
@RestController
@RequestMapping("/api/v1/series/{id}/search-terms")
@Tag(name = "Search titles (Catasonarr's own)")
public class SearchTermsController {

    private final SeriesService series;

    /**
     * Creates the controller.
     *
     * @param series the series
     */
    public SearchTermsController(SeriesService series) {
        this.series = series;
    }

    /**
     * The titles saved for a series' searches.
     *
     * @param id the series
     * @return {@code searchTerms}
     */
    @Operation(summary = "The titles saved for a series' searches")
    @GetMapping
    public Map<String, Object> list(@PathVariable int id) {
        return Map.of("searchTerms", terms(series.get(id)));
    }

    /**
     * Saves what was searched for as a title to search the series by; a season or episode at its end is left out.
     *
     * @param id the series
     * @param body {@code term}
     * @param principal who
     * @param request the request
     * @return {@code saved} (the title saved) and {@code searchTerms}
     */
    @Operation(summary = "Save a title to search a series by")
    @PostMapping
    public Map<String, Object> add(@PathVariable int id, @RequestBody Map<String, String> body, Principal principal,
                                   HttpServletRequest request) {
        String saved = series.addSearchTerm(id, body.get("term"), RequestActor.of(principal, request));
        return Map.of("saved", saved, "searchTerms", terms(series.get(id)));
    }

    /**
     * Forgets a title saved for a series' searches.
     *
     * @param id the series
     * @param term the title
     * @param principal who
     * @param request the request
     * @return {@code searchTerms}
     */
    @Operation(summary = "Forget a title saved to search a series by")
    @DeleteMapping
    public Map<String, Object> remove(@PathVariable int id, @RequestParam String term, Principal principal,
                                      HttpServletRequest request) {
        Series after = series.removeSearchTerm(id, term, RequestActor.of(principal, request));
        return Map.of("searchTerms", terms(after));
    }

    private static List<String> terms(Series s) {
        return s.searchTerms() == null ? List.of() : s.searchTerms();
    }
}
