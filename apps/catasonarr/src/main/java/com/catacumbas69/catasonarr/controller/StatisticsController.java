package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.model.Viewing;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.tautulli.TautulliService;
import com.catacumbas69.catasonarr.statistics.LibraryStatistics;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Statistics pages (orch.md decision 217). Under {@code /api/v1}: only through the Dex session. They only read:
 * nothing here deletes or changes anything.
 */
@Tag(name = "Statistics (own)")
@RestController
@RequestMapping("/api/v1/statistics")
public class StatisticsController {

    private static final int MAX_MONTHS = 240;

    private final LibraryStatistics statistics;
    private final TautulliService tautulli;

    /**
     * Creates the controller.
     *
     * @param statistics the figures
     * @param tautulli whether there are viewings to count
     */
    public StatisticsController(LibraryStatistics statistics, TautulliService tautulli) {
        this.statistics = statistics;
        this.tautulli = tautulli;
    }

    /**
     * The space the series take, and how it grew.
     *
     * @param period {@code 30d}, {@code 12m} or {@code all}
     * @param tz whose days, e.g. {@code Europe/Lisbon}
     * @return {@link LibraryStatistics#space}
     */
    @Operation(summary = "The space the series take")
    @GetMapping("/space")
    public Map<String, Object> space(@RequestParam(defaultValue = "12m") String period,
                                     @RequestParam(defaultValue = "UTC") String tz) {
        return statistics.space(period, zone(tz));
    }

    /**
     * What was watched.
     *
     * @param period {@code 30d}, {@code 12m} or {@code all}; not used with {@code from}
     * @param from the first instant
     * @param to the end, not included
     * @param tz whose days
     * @return {@link LibraryStatistics#watched}
     */
    @Operation(summary = "What was watched, by time, series and person")
    @GetMapping("/watched")
    public Map<String, Object> watched(@RequestParam(defaultValue = "12m") String period,
                                       @RequestParam(required = false) Instant from,
                                       @RequestParam(required = false) Instant to,
                                       @RequestParam(defaultValue = "UTC") String tz) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new BadRequestException("from", "The first day is after the last");
        }
        return statistics.watched(period, from, to, zone(tz));
    }

    /**
     * Who watched what and when.
     *
     * @param title a title the series has in Plex; every series without it
     * @param person only this person's, a {@code key} of {@code people} in {@code /watched}; everyone's without it
     * @param from the first instant
     * @param to the end, not included
     * @return the viewings, newest first
     */
    @Operation(summary = "Who watched what and when")
    @GetMapping("/viewings")
    public List<Viewing> viewings(@RequestParam(required = false) String title,
                                  @RequestParam(required = false) String person,
                                  @RequestParam(required = false) Instant from,
                                  @RequestParam(required = false) Instant to) {
        return statistics.viewingsOf(title, person, from, to);
    }

    /**
     * How many viewings there were, for the history's summary (orch.md decision 218).
     *
     * @param from the first instant
     * @param to the end, not included
     * @param seriesId only of this series
     * @return {@code configured}, whether Tautulli is set, and {@code viewings}
     */
    @Operation(summary = "How many viewings there were")
    @GetMapping("/viewings/count")
    public Map<String, Object> count(@RequestParam(required = false) Instant from,
                                     @RequestParam(required = false) Instant to,
                                     @RequestParam(required = false) Integer seriesId) {
        Map<String, Object> v = new LinkedHashMap<>();
        boolean configured = tautulli.configured();
        v.put("configured", configured);
        v.put("viewings", configured ? statistics.count(from, to, seriesId) : 0);
        return v;
    }

    /**
     * The series on the disk that nobody watched for some months.
     *
     * @param months the months
     * @return {@link LibraryStatistics#unwatched}
     */
    @Operation(summary = "The series nobody watches")
    @GetMapping("/unwatched")
    public Map<String, Object> unwatched(@RequestParam(defaultValue = "12") int months) {
        if (months < 1 || months > MAX_MONTHS) {
            throw new BadRequestException("months", "Between 1 and " + MAX_MONTHS + " months");
        }
        return statistics.unwatched(months);
    }

    /**
     * The downloads grabbed and failed, by time and indexer.
     *
     * @param period {@code 30d}, {@code 12m} or {@code all}
     * @param tz whose days
     * @return {@link LibraryStatistics#downloads}
     */
    @Operation(summary = "The downloads, by time and indexer")
    @GetMapping("/downloads")
    public Map<String, Object> downloads(@RequestParam(defaultValue = "12m") String period,
                                         @RequestParam(defaultValue = "UTC") String tz) {
        return statistics.downloads(period, zone(tz));
    }

    private static ZoneId zone(String tz) {
        try {
            return ZoneId.of(tz);
        } catch (DateTimeException e) {
            throw new BadRequestException("tz", "No such time zone: " + tz);
        }
    }
}
