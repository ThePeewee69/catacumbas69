package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.decision.ProfileQualities;
import com.catacumbas69.catasonarr.decision.Upgradable;
import com.catacumbas69.catasonarr.model.CustomFormat;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.QualityProfile;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.quality.Qualities;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * Sonarr's Wanted (orch.md decision 145): the episodes <b>missing</b> (already aired, without a file) and those whose
 * file has <b>not met the cutoff</b> of its series' profile (its quality or its custom formats' score), as Sonarr's
 * {@code MissingEpisodeSearch} and {@code CutoffUnmetEpisodeSearch} see them. Monitored only means the episode and its
 * series are monitored. Read whole from MongoDB (three queries), then sorted and paged here.
 */
@Service
public class WantedService {

    /**
     * One wanted episode.
     *
     * @param episode the episode
     * @param series its series
     * @param file its file, for the cutoff unmet; {@code null} when missing
     * @param score its file's custom formats' score
     */
    public record Wanted(Episode episode, Series series, EpisodeFile file, int score) {
    }

    private final MongoTemplate mongo;
    private final Library library;
    private final CustomFormatCalculator formats;
    private final Clock clock;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param library the series and their profiles
     * @param formats the files' custom formats
     * @param clock the time
     */
    public WantedService(MongoTemplate mongo, Library library, CustomFormatCalculator formats, Clock clock) {
        this.mongo = mongo;
        this.library = library;
        this.formats = formats;
        this.clock = clock;
    }

    /**
     * The episodes already aired without a file.
     *
     * @param monitoredOnly only those monitored, of monitored series
     * @return them, newest first
     */
    public List<Wanted> missing(boolean monitoredOnly) {
        Map<Integer, Series> series = series(monitoredOnly);
        Map<Integer, EpisodeFile> withFiles = filesByEpisode();
        Criteria aired = Criteria.where("airDateUtc").lt(clock.instant());
        if (monitoredOnly) {
            aired = aired.and("monitored").is(true);
        }
        return mongo.find(Query.query(aired), Episode.class).stream()
                .filter(e -> series.containsKey(e.seriesId()) && !withFiles.containsKey(e.id()))
                .map(e -> new Wanted(e, series.get(e.seriesId()), null, 0))
                .sorted(order("airDateUtc", false)).toList();
    }

    /**
     * The episodes whose file has not met its profile's cutoff.
     *
     * @param monitoredOnly only those monitored, of monitored series
     * @return them, newest first
     */
    public List<Wanted> cutoffUnmet(boolean monitoredOnly) {
        Map<Integer, Series> series = series(monitoredOnly);
        Map<Integer, EpisodeFile> withFiles = filesByEpisode();
        Map<Integer, QualityProfile> profiles = new HashMap<>();
        Query q = monitoredOnly ? Query.query(Criteria.where("monitored").is(true)) : new Query();
        List<Wanted> found = new ArrayList<>();
        for (Episode e : mongo.find(q, Episode.class)) {
            Series s = series.get(e.seriesId());
            EpisodeFile f = withFiles.get(e.id());
            if (s == null || f == null || f.quality() == null) {
                continue;
            }
            QualityProfile profile = profiles.computeIfAbsent(s.qualityProfileId(), k -> library.profile(s));
            if (profile == null) {
                continue;
            }
            List<CustomFormat> cfs = formats.forFile(f, s);
            if (Upgradable.cutoffNotMet(profile, f.quality(), cfs, null)) {
                found.add(new Wanted(e, s, f, ProfileQualities.score(profile, cfs)));
            }
        }
        return found.stream().sorted(order("airDateUtc", false)).toList();
    }

    /**
     * The order of a wanted list by one of its columns, ties newest first (decision 145).
     *
     * @param sortKey {@code airDateUtc} (also Sonarr's {@code episodes.airDateUtc}), {@code series}
     *                ({@code series.sortTitle}), {@code episode} (series, season, number), {@code title} or
     *                {@code quality}
     * @param ascending A to Z, oldest or lowest first
     * @return the order
     */
    public static Comparator<Wanted> order(String sortKey, boolean ascending) {
        String k = sortKey == null ? "" : sortKey.toLowerCase(Locale.ROOT);
        Comparator<Wanted> series = Comparator.comparing(w -> sortTitle(w.series()));
        Comparator<Wanted> by;
        if (k.startsWith("series")) {
            by = series;
        } else if (k.equals("episode") || k.endsWith("episodenumber") || k.endsWith("seasonnumber")) {
            by = series.thenComparingInt((Wanted w) -> w.episode().seasonNumber())
                    .thenComparingInt(w -> w.episode().episodeNumber());
        } else if (k.endsWith("title")) {
            by = Comparator.comparing(w -> w.episode().title() == null ? ""
                    : w.episode().title().toLowerCase(Locale.ROOT));
        } else if (k.startsWith("quality") || k.endsWith("quality")) {
            by = Comparator.comparingInt((Wanted w) -> w.file() == null || w.file().quality() == null ? -1
                    : Qualities.byId(w.file().quality().quality.id()).map(Qualities.Default::weight).orElse(0))
                    .thenComparingInt(Wanted::score);
        } else {
            by = Comparator.comparing((Wanted w) -> w.episode().airDateUtc(),
                    Comparator.nullsFirst(Comparator.naturalOrder()));
        }
        Comparator<Wanted> newestFirst = Comparator.comparing((Wanted w) -> w.episode().airDateUtc(),
                Comparator.nullsLast(Comparator.<Instant>reverseOrder()))
                .thenComparing(Comparator.comparingInt((Wanted w) -> w.episode().id()).reversed());
        return (ascending ? by : by.reversed()).thenComparing(newestFirst);
    }

    private Map<Integer, Series> series(boolean monitoredOnly) {
        return library.allSeries().stream().filter(s -> !monitoredOnly || s.monitored())
                .collect(Collectors.toMap(Series::id, Function.identity(), (a, b) -> a));
    }

    private Map<Integer, EpisodeFile> filesByEpisode() {
        Map<Integer, EpisodeFile> byEpisode = new HashMap<>();
        for (EpisodeFile f : mongo.findAll(EpisodeFile.class)) {
            if (f.episodeIds() != null) {
                f.episodeIds().forEach(id -> byEpisode.put(id, f));
            }
        }
        return byEpisode;
    }

    private static String sortTitle(Series s) {
        String t = s.sortTitle() != null ? s.sortTitle() : s.title();
        return t == null ? "" : t.toLowerCase(Locale.ROOT);
    }
}
