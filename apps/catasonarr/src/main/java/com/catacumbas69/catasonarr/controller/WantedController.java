package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.download.QueueService;
import com.catacumbas69.catasonarr.dto.PagingResource;
import com.catacumbas69.catasonarr.dto.SeriesResource;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.WantedRecalculator;
import com.catacumbas69.catasonarr.service.WantedService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sonarr's {@code /api/v3/wanted/missing} and {@code /api/v3/wanted/cutoff} (orch.md decisions 145 and 149): the
 * episodes missing and those below their profile's cutoff, paged and sorted over the whole list by MongoDB, as Sonarr
 * answers them; Homarr and the page read them. Catasonarr's own {@code /api/v3/wanted/count} gives both counts and
 * whether they are still being calculated, for the badges.
 */
@Tag(name = "Wanted (Sonarr API v3)")
@RestController
public class WantedController {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final WantedService wanted;
    private final WantedRecalculator recalculator;
    private final ObjectMapper json;

    /**
     * Creates the controller.
     *
     * @param wanted the wanted episodes
     * @param recalculator whether the stored fields are still being filled in
     * @param json writes the episodes as maps, to add their file
     */
    public WantedController(WantedService wanted, WantedRecalculator recalculator, ObjectMapper json) {
        this.wanted = wanted;
        this.recalculator = recalculator;
        this.json = json;
    }

    /**
     * Catasonarr's own: how many are missing and below the cutoff, and whether the backfill is still running (then
     * the lists are not complete yet).
     *
     * @param monitored only monitored episodes of monitored series
     * @param seriesIds Catasonarr's own: only these series (the page's filter by name), or all when absent
     * @return {@code missing}, {@code cutoffUnmet}, {@code calculating}, {@code done} and {@code total} (series)
     */
    @Operation(summary = "How many are missing and below the cutoff")
    @GetMapping("/api/v3/wanted/count")
    public Map<String, Object> count(@RequestParam(defaultValue = "true") boolean monitored,
                                     @RequestParam(required = false) List<Integer> seriesIds) {
        WantedRecalculator.Status status = recalculator.status();
        WantedService.Counts counts = wanted.counts(monitored, seriesIds);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("missing", counts.missing());
        m.put("cutoffUnmet", counts.cutoffUnmet());
        m.put("calculating", status.calculating());
        m.put("done", status.done());
        m.put("total", status.total());
        return m;
    }

    /**
     * A page of the missing episodes.
     *
     * @param page from 1
     * @param pageSize per page
     * @param sortKey {@code episodes.airDateUtc} (Sonarr's default), {@code series.sortTitle}, {@code episode},
     *                {@code title}
     * @param sortDirection {@code ascending} or {@code descending}
     * @param monitored only monitored episodes of monitored series (Sonarr's default)
     * @param includeSeries add each episode's series
     * @param lightSeries Catasonarr's own: the series as its id and titles only, for its page
     * @param seriesIds Catasonarr's own: only these series (the page's filter by name), or all when absent
     * @return the page
     */
    @Operation(summary = "The missing episodes")
    @GetMapping("/api/v3/wanted/missing")
    @SuppressWarnings("checkstyle:parameternumber")
    public PagingResource<Map<String, Object>> missing(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "episodes.airDateUtc") String sortKey,
            @RequestParam(defaultValue = "descending") String sortDirection,
            @RequestParam(defaultValue = "true") boolean monitored,
            @RequestParam(defaultValue = "false") boolean includeSeries,
            @RequestParam(defaultValue = "false") boolean lightSeries,
            @RequestParam(required = false) List<Integer> seriesIds) {
        boolean ascending = "ascending".equalsIgnoreCase(sortDirection);
        return page(wanted.missing(monitored, seriesIds, sortKey, ascending, page, pageSize), page, pageSize,
                sortKey, sortDirection, includeSeries, lightSeries);
    }

    /**
     * A page of the episodes whose file has not met the cutoff, each with its file ({@code episodeFile}: quality,
     * custom formats' score, path).
     *
     * @param page from 1
     * @param pageSize per page
     * @param sortKey as for the missing, and {@code quality}
     * @param sortDirection {@code ascending} or {@code descending}
     * @param monitored only monitored episodes of monitored series (Sonarr's default)
     * @param includeSeries add each episode's series
     * @param lightSeries Catasonarr's own: the series as its id and titles only, for its page
     * @param seriesIds Catasonarr's own: only these series (the page's filter by name), or all when absent
     * @return the page
     */
    @Operation(summary = "The episodes below their profile's cutoff")
    @GetMapping("/api/v3/wanted/cutoff")
    @SuppressWarnings("checkstyle:parameternumber")
    public PagingResource<Map<String, Object>> cutoff(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "episodes.airDateUtc") String sortKey,
            @RequestParam(defaultValue = "descending") String sortDirection,
            @RequestParam(defaultValue = "true") boolean monitored,
            @RequestParam(defaultValue = "false") boolean includeSeries,
            @RequestParam(defaultValue = "false") boolean lightSeries,
            @RequestParam(required = false) List<Integer> seriesIds) {
        boolean ascending = "ascending".equalsIgnoreCase(sortDirection);
        return page(wanted.cutoffUnmet(monitored, seriesIds, sortKey, ascending, page, pageSize), page, pageSize,
                sortKey, sortDirection, includeSeries, lightSeries);
    }

    @SuppressWarnings("checkstyle:parameternumber")
    private PagingResource<Map<String, Object>> page(WantedService.Page found, int page, int pageSize,
                                                     String sortKey, String sortDirection, boolean includeSeries,
                                                     boolean lightSeries) {
        Map<Integer, Object> seriesById = new HashMap<>();
        List<Map<String, Object>> records = found.records().stream()
                .map(w -> resource(w, includeSeries ? seriesById.computeIfAbsent(w.series().id(),
                        id -> lightSeries ? light(w.series()) : SonarrResources.series(w.series(), null)) : null))
                .toList();
        return new PagingResource<>(Math.max(1, page), Math.max(1, pageSize), sortKey, sortDirection,
                (int) found.total(), records);
    }

    private Map<String, Object> resource(WantedService.Wanted w, Object series) {
        int fileId = w.episode().episodeFileId();
        Map<String, Object> m = new LinkedHashMap<>(json.convertValue(
                SonarrResources.episode(w.episode(), null, fileId), MAP));
        if (series != null) {
            m.put("series", series instanceof SeriesResource r ? json.convertValue(r, MAP) : series);
        }
        if (w.file() != null) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("id", w.file().id());
            f.put("relativePath", w.file().relativePath());
            f.put("size", w.file().size());
            f.put("quality", QueueService.quality(w.file().quality()));
            f.put("customFormatScore", w.score());
            f.put("qualityCutoffNotMet", w.file().cutoffNotMet());
            m.put("episodeFile", f);
        }
        return m;
    }

    /** A series as the page needs it in a list: its id and titles. */
    private static Map<String, Object> light(Series s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.id());
        m.put("title", s.title());
        m.put("sortTitle", s.sortTitle());
        return m;
    }
}
