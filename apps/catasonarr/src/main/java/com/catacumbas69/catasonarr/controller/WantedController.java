package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.download.QueueService;
import com.catacumbas69.catasonarr.dto.PagingResource;
import com.catacumbas69.catasonarr.dto.SeriesResource;
import com.catacumbas69.catasonarr.model.Series;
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
 * Sonarr's {@code /api/v3/wanted/missing} and {@code /api/v3/wanted/cutoff} (orch.md decision 145): the episodes
 * missing and those below their profile's cutoff, paged and sorted over the whole list, as Sonarr answers them;
 * Homarr and the page read them.
 */
@Tag(name = "Wanted (Sonarr API v3)")
@RestController
public class WantedController {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final WantedService wanted;
    private final ObjectMapper json;

    /**
     * Creates the controller.
     *
     * @param wanted the wanted episodes
     * @param json writes the episodes as maps, to add their file
     */
    public WantedController(WantedService wanted, ObjectMapper json) {
        this.wanted = wanted;
        this.json = json;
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
            @RequestParam(defaultValue = "false") boolean lightSeries) {
        return page(wanted.missing(monitored), page, pageSize, sortKey, sortDirection, includeSeries, lightSeries);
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
            @RequestParam(defaultValue = "false") boolean lightSeries) {
        return page(wanted.cutoffUnmet(monitored), page, pageSize, sortKey, sortDirection, includeSeries,
                lightSeries);
    }

    @SuppressWarnings("checkstyle:parameternumber")
    private PagingResource<Map<String, Object>> page(List<WantedService.Wanted> all, int page, int pageSize,
                                                     String sortKey, String sortDirection, boolean includeSeries,
                                                     boolean lightSeries) {
        int size = Math.max(1, pageSize);
        int from = Math.max(0, page - 1) * size;
        Map<Integer, Object> seriesById = new HashMap<>();
        List<Map<String, Object>> records = all.stream()
                .sorted(WantedService.order(sortKey, "ascending".equalsIgnoreCase(sortDirection)))
                .skip(from).limit(size)
                .map(w -> resource(w, includeSeries ? seriesById.computeIfAbsent(w.series().id(),
                        id -> lightSeries ? light(w.series()) : SonarrResources.series(w.series(), null)) : null))
                .toList();
        return new PagingResource<>(Math.max(1, page), size, sortKey, sortDirection, all.size(), records);
    }

    private Map<String, Object> resource(WantedService.Wanted w, Object series) {
        int fileId = w.file() == null ? 0 : w.file().id();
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
            f.put("qualityCutoffNotMet", true);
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
