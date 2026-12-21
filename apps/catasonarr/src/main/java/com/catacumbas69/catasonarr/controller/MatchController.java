package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.media.FixMatch;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.MatchSuspects;
import com.catacumbas69.catasonarr.service.SeriesService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Fix match and the series that seem to be in another series' folder (orch.md decision 176): the series TVmaze finds
 * for a folder, the suspects, and Sonarr's health checks with them. The Fix match itself is a command
 * ({@code FixMatch}, with {@code seriesId} and {@code tvdbId}), so it runs in the background and shows in System →
 * Tasks.
 */
@Tag(name = "Fix match (Catasonarr's own)")
@RestController
public class MatchController {

    private final FixMatch fixMatch;
    private final MatchSuspects suspects;
    private final SeriesService series;

    /**
     * Creates the controller.
     *
     * @param fixMatch the Fix match
     * @param suspects the suspects
     * @param series the series
     */
    public MatchController(FixMatch fixMatch, MatchSuspects suspects, SeriesService series) {
        this.fixMatch = fixMatch;
        this.suspects = suspects;
        this.series = series;
    }

    /**
     * The series TVmaze finds for a folder, each with where it is in the library, if it is.
     *
     * @param term what to search, e.g. the folder's name
     * @return the series found
     */
    @Operation(summary = "The series a folder may be")
    @GetMapping("/api/v1/fixmatch/candidates")
    public List<FixMatch.Candidate> candidates(@RequestParam(defaultValue = "") String term) {
        return fixMatch.candidates(term);
    }

    /**
     * The series that seem to be in another series' folder, with why.
     *
     * @return the suspects, by title
     */
    @Operation(summary = "The series that may be in another series' folder")
    @GetMapping("/api/v1/series/suspects")
    public List<Map<String, Object>> suspects() {
        return suspects.list(library()).stream().map(s -> Map.<String, Object>of("seriesId", s.seriesId(),
                "title", String.valueOf(s.title()), "path", String.valueOf(s.path()),
                "seasonsNotInSeries", s.seasonsNotInSeries(), "notLinked", s.notLinked(), "files", s.files(),
                "examples", s.examples(), "why", s.why(), "unrecognised", s.unrecognised())).toList();
    }

    /**
     * Sonarr's health checks: Catasonarr's suspects, when there are; empty when all is well.
     *
     * @return Sonarr's {@code HealthResource}s
     */
    @Operation(summary = "Health checks (Sonarr's)")
    @GetMapping("/api/v3/health")
    public List<Map<String, Object>> health() {
        return suspects.health(library());
    }

    private Set<Integer> library() {
        return series.all().stream().map(Series::id).collect(Collectors.toSet());
    }
}
