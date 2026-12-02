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
import com.catacumbas69.catasonarr.quality.QualityModel;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * Sonarr's Wanted (orch.md decision 145): the episodes <b>missing</b> (already aired, without a file) and those whose
 * file has <b>not met the cutoff</b> of its series' profile (its quality or its custom formats' score), as Sonarr's
 * {@code MissingEpisodeSearch} and {@code CutoffUnmetEpisodeSearch} see them. Monitored only means the episode and its
 * series are monitored. Only ids and qualities are read for every episode and file, the whole episode or file only
 * when it is wanted; then sorted and paged here.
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

    private static final String EPISODES = "catasonarr_episodes";
    private static final String FILES = "catasonarr_episodefiles";
    private static final int BATCH = 1000;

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
     * The episodes already aired without a file. Only ids are read for all (the files' episodes, the episodes'
     * series); the whole episode is read only for those missing (decision 145, read light so the page does not
     * overrun the heap).
     *
     * @param monitoredOnly only those monitored, of monitored series
     * @return them, newest first
     */
    public List<Wanted> missing(boolean monitoredOnly) {
        Map<Integer, Series> series = series(monitoredOnly);
        Set<Integer> withFiles = episodesWithFiles();
        Criteria aired = Criteria.where("airDateUtc").lt(clock.instant());
        if (monitoredOnly) {
            aired = aired.and("monitored").is(true);
        }
        Query ids = Query.query(aired);
        ids.fields().include("seriesId");
        List<Integer> missing = new ArrayList<>();
        for (Document d : mongo.find(ids, Document.class, EPISODES)) {
            int id = number(d.get("_id"));
            if (series.containsKey(number(d.get("seriesId"))) && !withFiles.contains(id)) {
                missing.add(id);
            }
        }
        return episodes(missing).stream()
                .map(e -> new Wanted(e, series.get(e.seriesId()), null, 0))
                .sorted(order("airDateUtc", false)).toList();
    }

    /**
     * The episodes whose file has not met its profile's cutoff. The files are read light (series, episodes,
     * quality); a file's custom formats are worked out only when its quality met the cutoff and its profile scores
     * formats, the whole file read then.
     *
     * @param monitoredOnly only those monitored, of monitored series
     * @return them, newest first
     */
    public List<Wanted> cutoffUnmet(boolean monitoredOnly) {
        Map<Integer, Series> series = series(monitoredOnly);
        Map<Integer, QualityProfile> profiles = new HashMap<>();
        Query light = new Query();
        light.fields().include("seriesId", "episodeIds", "quality");
        Map<Integer, Integer> scoreOfFile = new HashMap<>();
        Set<Integer> below = new HashSet<>();
        Map<Integer, Integer> fileOfEpisode = new HashMap<>();
        List<Integer> toScore = new ArrayList<>();
        for (Document d : mongo.find(light, Document.class, FILES)) {
            Series s = series.get(number(d.get("seriesId")));
            Document quality = d.get("quality", Document.class);
            if (s == null || quality == null) {
                continue;
            }
            QualityProfile profile = profiles.computeIfAbsent(s.qualityProfileId(), k -> library.profile(s));
            if (profile == null) {
                continue;
            }
            int fileId = number(d.get("_id"));
            QualityModel model = mongo.getConverter().read(QualityModel.class, quality);
            boolean belowQuality = Upgradable.qualityCutoffNotMet(profile, model, null);
            if (!belowQuality && !scoresFormats(profile)) {
                continue; // no format can lower it below the cutoff
            }
            if (belowQuality) {
                below.add(fileId);
            }
            toScore.add(fileId);
            List<?> episodeIds = d.getList("episodeIds", Object.class, List.of());
            episodeIds.forEach(e -> fileOfEpisode.put(number(e), fileId));
        }
        Map<Integer, EpisodeFile> files = new HashMap<>();
        Set<Integer> unmet = new HashSet<>();
        for (List<Integer> batch : batches(toScore)) {
            for (EpisodeFile f : mongo.find(Query.query(Criteria.where("id").in(batch)), EpisodeFile.class)) {
                Series s = series.get(f.seriesId());
                QualityProfile profile = profiles.get(s.qualityProfileId());
                List<CustomFormat> cfs = formats.forFile(f, s);
                if (below.contains(f.id()) || Upgradable.cutoffNotMet(profile, f.quality(), cfs, null)) {
                    files.put(f.id(), f);
                    scoreOfFile.put(f.id(), ProfileQualities.score(profile, cfs));
                    unmet.add(f.id());
                }
            }
        }
        List<Integer> episodeIds = fileOfEpisode.entrySet().stream().filter(e -> unmet.contains(e.getValue()))
                .map(Map.Entry::getKey).toList();
        return episodes(episodeIds).stream()
                .filter(e -> !monitoredOnly || e.monitored())
                .map(e -> {
                    EpisodeFile f = files.get(fileOfEpisode.get(e.id()));
                    return new Wanted(e, series.get(e.seriesId()), f, scoreOfFile.get(f.id()));
                })
                .sorted(order("airDateUtc", false)).toList();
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

    /** The episodes with a file: only the files' episode ids are read. */
    private Set<Integer> episodesWithFiles() {
        Query q = new Query();
        q.fields().include("episodeIds");
        Set<Integer> ids = new HashSet<>();
        for (Document d : mongo.find(q, Document.class, FILES)) {
            d.getList("episodeIds", Object.class, List.of()).forEach(e -> ids.add(number(e)));
        }
        return ids;
    }

    /** The whole episodes of these ids, read a thousand at a time. */
    private List<Episode> episodes(List<Integer> ids) {
        List<Episode> found = new ArrayList<>();
        for (List<Integer> batch : batches(ids)) {
            found.addAll(mongo.find(Query.query(Criteria.where("id").in(batch)), Episode.class));
        }
        return found;
    }

    private static List<List<Integer>> batches(List<Integer> ids) {
        List<List<Integer>> batches = new ArrayList<>();
        for (int i = 0; i < ids.size(); i += BATCH) {
            batches.add(ids.subList(i, Math.min(ids.size(), i + BATCH)));
        }
        return batches;
    }

    /** Whether a profile gives any custom format a score: if not, no file's formats matter for its cutoff. */
    private static boolean scoresFormats(QualityProfile profile) {
        int cutoff = profile.upgradeAllowed() ? profile.cutoffFormatScore() : profile.minFormatScore();
        return cutoff > 0 || profile.formatItems() != null
                && profile.formatItems().stream().anyMatch(i -> i.score() != 0);
    }

    private static int number(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }

    private static String sortTitle(Series s) {
        String t = s.sortTitle() != null ? s.sortTitle() : s.title();
        return t == null ? "" : t.toLowerCase(Locale.ROOT);
    }
}
