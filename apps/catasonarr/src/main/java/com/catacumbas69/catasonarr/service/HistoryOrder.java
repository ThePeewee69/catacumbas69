package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.quality.Qualities;
import java.time.Instant;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The order of the history's pages (orch.md decision 139): by any of its columns, the whole history and not only the
 * page shown. MongoDB sorts the fields it keeps ({@link #STORED}); the series (by its sort title), the episode (its
 * series, then season and number) and the quality (its weight, then the revision) are sorted by Catasonarr, from
 * each record's {@link Keys}. Ties are newest first.
 */
public final class HistoryOrder {

    /** Sorted by MongoDB: the date, the event and the release's title. */
    public static final Set<String> STORED = Set.of("date", "eventType", "sourceTitle");

    /**
     * What a record is sorted by when Catasonarr sorts it.
     *
     * @param id the record
     * @param seriesId its series
     * @param episodeId its episode
     * @param date when
     * @param qualityId its quality's id
     * @param version the quality's revision
     * @param real the revision's real count
     */
    public record Keys(int id, int seriesId, int episodeId, Instant date, int qualityId, int version, int real) {
    }

    private HistoryOrder() {
    }

    /**
     * The column asked, as Sonarr's clients and Catasonarr's page name it.
     *
     * @param sortKey e.g. {@code date}, {@code series.sortTitle}, {@code episode}, {@code quality}
     * @return {@code date}, {@code eventType}, {@code sourceTitle}, {@code series}, {@code episode} or
     *     {@code quality}; {@code date} when unknown
     */
    public static String key(String sortKey) {
        String k = sortKey == null ? "" : sortKey.toLowerCase(Locale.ROOT);
        if (k.startsWith("series")) {
            return "series";
        }
        if (k.startsWith("episode")) {
            return "episode";
        }
        return switch (k) {
            case "eventtype", "event" -> "eventType";
            case "sourcetitle", "source", "release" -> "sourceTitle";
            case "quality" -> "quality";
            default -> "date";
        };
    }

    /**
     * The order of the records for a column Catasonarr sorts.
     *
     * @param key {@code series}, {@code episode} or {@code quality}
     * @param seriesTitles each series' sort title, by id
     * @param episodes the episodes, by id
     * @param ascending A to Z, lowest first
     * @return the order, ties newest first
     */
    public static Comparator<Keys> comparator(String key, Map<Integer, String> seriesTitles,
                                              Map<Integer, Episode> episodes, boolean ascending) {
        Comparator<Keys> series = Comparator.comparing((Keys k) -> seriesTitles.getOrDefault(k.seriesId(), ""));
        Comparator<Keys> by = switch (key) {
            case "series" -> series;
            case "episode" -> series
                    .thenComparingInt(k -> episodes.containsKey(k.episodeId())
                            ? episodes.get(k.episodeId()).seasonNumber() : -1)
                    .thenComparingInt(k -> episodes.containsKey(k.episodeId())
                            ? episodes.get(k.episodeId()).episodeNumber() : -1);
            case "quality" -> Comparator.comparingInt((Keys k) -> Qualities.byId(k.qualityId())
                    .map(Qualities.Default::weight).orElse(0))
                    .thenComparingInt(Keys::version).thenComparingInt(Keys::real);
            default -> throw new IllegalArgumentException("Sorted by MongoDB: " + key);
        };
        Comparator<Keys> newestFirst = Comparator.comparing(Keys::date, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Comparator.comparingInt(Keys::id).reversed());
        return (ascending ? by : by.reversed()).thenComparing(newestFirst);
    }
}
