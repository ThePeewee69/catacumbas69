package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catarr.imdb.ImdbDatasets;
import com.catacumbas69.catarr.model.ImdbTitle;
import com.catacumbas69.catasonarr.metadata.ImdbSource;
import com.catacumbas69.catasonarr.model.ImdbOverlay;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.SeriesService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What IMDb gave a series (orch.md decision 200), for its page: its rating, which values came from IMDb, its
 * episodes' ratings, the seasons IMDb numbers otherwise, and the choice of numbering as IMDb.
 */
@Tag(name = "IMDb of a series (own)")
@RestController
@RequestMapping("/api/v1/series/{id}/imdb")
public class ImdbSeriesController {

    private final SeriesService series;
    private final ImdbSource imdb;
    private final ImdbDatasets datasets;

    /**
     * Creates the controller.
     *
     * @param series the series
     * @param imdb what IMDb gave them
     * @param datasets IMDb's files
     */
    public ImdbSeriesController(SeriesService series, ImdbSource imdb, ImdbDatasets datasets) {
        this.series = series;
        this.imdb = imdb;
        this.datasets = datasets;
    }

    /**
     * What IMDb gave the series.
     *
     * @param id the series
     * @return {@code imdbId}, {@code rating}, {@code votes}, {@code numbering} ({@code imdb} or {@code tvmaze}),
     *         {@code differingSeasons}, {@code seriesFields}, {@code episodes} and {@code joinedAt}
     */
    @Operation(summary = "What IMDb gave a series")
    @GetMapping
    public Map<String, Object> get(@PathVariable int id) {
        return view(series.get(id));
    }

    /**
     * Numbers the series as IMDb ({@code {"numbering": "imdb"}}) or as TVmaze ({@code "tvmaze"}), and refreshes it
     * so it applies. Audited.
     *
     * @param id the series
     * @param body {@code numbering}
     * @param principal who
     * @param request the request
     * @return what IMDb gave it, after the refresh
     */
    @Operation(summary = "Number a series as IMDb or as TVmaze")
    @PutMapping("/numbering")
    public Map<String, Object> numbering(@PathVariable int id, @RequestBody Map<String, String> body,
                                         Principal principal, HttpServletRequest request) {
        String actor = RequestActor.of(principal, request);
        Series s = series.get(id);
        imdb.numbering(s, "imdb".equals(body.get("numbering")), actor);
        return view(series.refresh(id, actor));
    }

    private Map<String, Object> view(Series s) {
        ImdbOverlay o = imdb.overlay(s.id());
        ImdbTitle title = datasets.title(s.imdbId()).orElse(null);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("imdbId", s.imdbId());
        v.put("rating", title == null ? null : title.rating());
        v.put("votes", title == null ? null : title.votes());
        v.put("numbering", o != null && o.numberedAsImdb() ? "imdb" : "tvmaze");
        v.put("differingSeasons", o == null ? List.of() : o.differingSeasons());
        v.put("seriesFields", o == null ? List.of() : o.seriesFields());
        v.put("episodes", o == null ? List.of() : o.episodes());
        v.put("joinedAt", o == null ? null : o.joinedAt());
        return v;
    }
}
