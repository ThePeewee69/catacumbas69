package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.quality.Qualities;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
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
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Collation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * Sonarr's Wanted (orch.md decisions 145 and 149): the episodes <b>missing</b> (already aired, without a file) and
 * those whose file has <b>not met the cutoff</b> of its series' profile (its quality or its custom formats' score),
 * as Sonarr's {@code MissingEpisodeSearch} and {@code CutoffUnmetEpisodeSearch} see them. Monitored only means the
 * episode and its series are monitored.
 *
 * <p>Read from what is stored, not worked out: each episode keeps its file's id ({@code episodeFileId}) and each file
 * whether it is below the cutoff ({@code cutoffNotMet}) and its score, kept by the files' writes and by
 * {@link WantedRecalculator}. So a page is one indexed query, sorted, skipped and limited by MongoDB; only the sorts
 * by series, by episode or by quality read the matching episodes' ids, numbers and dates (no whole episode) and sort
 * them here. Only the page's episodes, series and files are read whole.
 *
 * <p>Both lists, their counts and their searches can be narrowed to some series (orch.md decision 158): the Wanted
 * page's filter by name.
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

    /**
     * A page.
     *
     * @param records the page's episodes, in order
     * @param total how many in all
     */
    public record Page(List<Wanted> records, long total) {
    }

    /**
     * How many there are, for the menu's and the tabs' badges.
     *
     * @param missing episodes missing
     * @param cutoffUnmet episodes below the cutoff
     */
    public record Counts(long missing, long cutoffUnmet) {
    }

    /** How a list can be sorted. */
    enum SortBy {
        /** Air date, by MongoDB (Sonarr's default, {@code episodes.airDateUtc}). */
        AIRED,
        /** The episode's title, by MongoDB. */
        TITLE,
        /** The series' sort title, here. */
        SERIES,
        /** Series, season and number, here. */
        EPISODE,
        /** The file's quality, then its score, here (the cutoff unmet only). */
        QUALITY;

        /**
         * The sort of a Sonarr {@code sortKey}.
         *
         * @param sortKey e.g. {@code episodes.airDateUtc}, {@code series.sortTitle}, {@code episode},
         *                {@code episodes.title} or {@code quality}
         * @return the sort, air date when unknown
         */
        static SortBy of(String sortKey) {
            String k = sortKey == null ? "" : sortKey.toLowerCase(Locale.ROOT);
            if (k.startsWith("series")) {
                return SERIES;
            }
            if (k.equals("episode") || k.endsWith("episodenumber") || k.endsWith("seasonnumber")) {
                return EPISODE;
            }
            if (k.endsWith("title")) {
                return TITLE;
            }
            if (k.contains("quality")) {
                return QUALITY;
            }
            return AIRED;
        }
    }

    static final String EPISODES = "catasonarr_episodes";
    static final String FILES = "catasonarr_episodefiles";
    static final String SERIES = "catasonarr_series";

    private final MongoTemplate mongo;
    private final Clock clock;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param clock the time
     */
    public WantedService(MongoTemplate mongo, Clock clock) {
        this.mongo = mongo;
        this.clock = clock;
    }

    /**
     * A page of the episodes already aired without a file.
     *
     * @param monitoredOnly only those monitored, of monitored series
     * @param sortKey Sonarr's sort key
     * @param ascending oldest, A to Z or lowest first
     * @param page from 1
     * @param pageSize per page
     * @return the page
     */
    public Page missing(boolean monitoredOnly, String sortKey, boolean ascending, int page, int pageSize) {
        return missing(monitoredOnly, null, sortKey, ascending, page, pageSize);
    }

    /**
     * A page of the episodes already aired without a file, of some series only.
     *
     * @param monitoredOnly only those monitored, of monitored series
     * @param seriesIds only these series, or {@code null} for all
     * @param sortKey Sonarr's sort key
     * @param ascending oldest, A to Z or lowest first
     * @param page from 1
     * @param pageSize per page
     * @return the page
     */
    @SuppressWarnings("checkstyle:parameternumber")
    public Page missing(boolean monitoredOnly, Collection<Integer> seriesIds, String sortKey, boolean ascending,
                        int page, int pageSize) {
        Criteria which = missingCriteria(monitoredOnly, seriesIds);
        SortBy by = SortBy.of(sortKey) == SortBy.QUALITY ? SortBy.AIRED : SortBy.of(sortKey);
        return page(which, by, ascending, page, pageSize, Map.of());
    }

    /**
     * A page of the episodes whose file has not met its profile's cutoff.
     *
     * @param monitoredOnly only those monitored, of monitored series
     * @param sortKey Sonarr's sort key, or {@code quality}
     * @param ascending oldest, A to Z or lowest first
     * @param page from 1
     * @param pageSize per page
     * @return the page
     */
    public Page cutoffUnmet(boolean monitoredOnly, String sortKey, boolean ascending, int page, int pageSize) {
        return cutoffUnmet(monitoredOnly, null, sortKey, ascending, page, pageSize);
    }

    /**
     * A page of the episodes whose file has not met its profile's cutoff, of some series only.
     *
     * @param monitoredOnly only those monitored, of monitored series
     * @param seriesIds only these series, or {@code null} for all
     * @param sortKey Sonarr's sort key, or {@code quality}
     * @param ascending oldest, A to Z or lowest first
     * @param page from 1
     * @param pageSize per page
     * @return the page
     */
    @SuppressWarnings("checkstyle:parameternumber")
    public Page cutoffUnmet(boolean monitoredOnly, Collection<Integer> seriesIds, String sortKey, boolean ascending,
                            int page, int pageSize) {
        SortBy by = SortBy.of(sortKey);
        Map<Integer, Integer> rankOfFile = by == SortBy.QUALITY
                ? fileRanks(unmetFiles(monitoredOnly, seriesIds, true)) : Map.of();
        List<Integer> fileIds = by == SortBy.QUALITY ? List.copyOf(rankOfFile.keySet())
                : ids(unmetFiles(monitoredOnly, seriesIds, false));
        if (fileIds.isEmpty()) {
            return new Page(List.of(), 0);
        }
        return page(cutoffCriteria(monitoredOnly, fileIds), by, ascending, page, pageSize, rankOfFile);
    }

    /**
     * How many are missing and below the cutoff: two counts on the indexes.
     *
     * @param monitoredOnly only those monitored, of monitored series
     * @return the counts
     */
    public Counts counts(boolean monitoredOnly) {
        return counts(monitoredOnly, null);
    }

    /**
     * How many are missing and below the cutoff, of some series only.
     *
     * @param monitoredOnly only those monitored, of monitored series
     * @param seriesIds only these series, or {@code null} for all
     * @return the counts
     */
    public Counts counts(boolean monitoredOnly, Collection<Integer> seriesIds) {
        long missing = mongo.count(Query.query(missingCriteria(monitoredOnly, seriesIds)), EPISODES);
        List<Integer> fileIds = ids(unmetFiles(monitoredOnly, seriesIds, false));
        long unmet = fileIds.isEmpty() ? 0
                : mongo.count(Query.query(cutoffCriteria(monitoredOnly, fileIds)), EPISODES);
        return new Counts(missing, unmet);
    }

    // ── The queries ───────────────────────────────────────────────────────────

    /** Aired, without a file; monitored and of a monitored series when asked; of these series when given. */
    Criteria missingCriteria(boolean monitoredOnly, Collection<Integer> seriesIds) {
        Criteria c = Criteria.where("episodeFileId").is(0).and("airDateUtc").lt(clock.instant());
        if (monitoredOnly) {
            c = c.and("monitored").is(true);
        }
        Collection<Integer> series = seriesScope(monitoredOnly, seriesIds);
        if (series != null) {
            c = c.and("seriesId").in(series);
        }
        return c;
    }

    /**
     * The series a list is narrowed to: the monitored ones when asked, those given when given, both when both;
     * {@code null} when every series counts.
     */
    private Collection<Integer> seriesScope(boolean monitoredOnly, Collection<Integer> seriesIds) {
        if (!monitoredOnly) {
            return seriesIds;
        }
        List<Integer> monitored = monitoredSeries();
        if (seriesIds == null) {
            return monitored;
        }
        Set<Integer> given = Set.copyOf(seriesIds);
        return monitored.stream().filter(given::contains).toList();
    }

    /** The episodes of these files; monitored when asked (their series are, by the files' query). */
    static Criteria cutoffCriteria(boolean monitoredOnly, List<Integer> fileIds) {
        Criteria c = Criteria.where("episodeFileId").in(fileIds);
        if (monitoredOnly) {
            c = c.and("monitored").is(true);
        }
        return c;
    }

    /** The files below the cutoff, of monitored series when asked, of these when given: ids, qualities and scores. */
    private List<Document> unmetFiles(boolean monitoredOnly, Collection<Integer> seriesIds, boolean withQuality) {
        Criteria c = Criteria.where("cutoffNotMet").is(true);
        Collection<Integer> series = seriesScope(monitoredOnly, seriesIds);
        if (series != null) {
            c = c.and("seriesId").in(series);
        }
        Query q = Query.query(c);
        q.fields().include("_id");
        if (withQuality) {
            q.fields().include("quality", "customFormatScore");
        }
        return mongo.find(q, Document.class, FILES);
    }

    /** The monitored series' ids: only ids are read. */
    private List<Integer> monitoredSeries() {
        Query q = Query.query(Criteria.where("monitored").is(true));
        q.fields().include("_id");
        return ids(mongo.find(q, Document.class, SERIES));
    }

    // ── The page ──────────────────────────────────────────────────────────────

    private Page page(Criteria which, SortBy by, boolean ascending, int page, int pageSize,
                      Map<Integer, Integer> rankOfFile) {
        int size = Math.max(1, pageSize);
        long skip = (long) Math.max(0, page - 1) * size;
        long total = mongo.count(Query.query(which), EPISODES);
        if (skip >= total) {
            return new Page(List.of(), total);
        }
        List<Episode> episodes = switch (by) {
            case AIRED, TITLE -> byMongo(which, by, ascending, skip, size);
            default -> byIds(which, by, ascending, skip, size, rankOfFile);
        };
        return new Page(rows(episodes), total);
    }

    /** Sorted, skipped and limited by MongoDB; newest first among equals. */
    private List<Episode> byMongo(Criteria which, SortBy by, boolean ascending, long skip, int size) {
        Sort.Direction dir = ascending ? Sort.Direction.ASC : Sort.Direction.DESC;
        Sort newest = Sort.by(Sort.Direction.DESC, "airDateUtc").and(Sort.by(Sort.Direction.DESC, "id"));
        Query q = Query.query(which).skip(skip).limit(size);
        if (by == SortBy.TITLE) {
            q.with(Sort.by(dir, "title").and(newest))
                    .collation(Collation.of(Locale.ENGLISH).strength(Collation.ComparisonLevel.secondary()));
        } else {
            q.with(Sort.by(dir, "airDateUtc").and(Sort.by(Sort.Direction.DESC, "id")));
        }
        return mongo.find(q, Episode.class);
    }

    /** Sorted here from the episodes' ids, series, numbers, dates and files; only the page read whole. */
    private List<Episode> byIds(Criteria which, SortBy by, boolean ascending, long skip, int size,
                                Map<Integer, Integer> rankOfFile) {
        Query light = Query.query(which);
        light.fields().include("seriesId", "seasonNumber", "episodeNumber", "airDateUtc", "episodeFileId");
        List<Light> all = mongo.find(light, Document.class, EPISODES).stream().map(Light::of).toList();
        Map<Integer, String> titles = by == SortBy.QUALITY ? Map.of() : sortTitles();
        Comparator<Light> order = order(by, titles, rankOfFile);
        List<Integer> pageIds = all.stream().sorted((ascending ? order : order.reversed()).thenComparing(NEWEST))
                .skip(skip).limit(size).map(Light::id).toList();
        Map<Integer, Episode> found = mongo.find(Query.query(Criteria.where("id").in(pageIds)), Episode.class)
                .stream().collect(Collectors.toMap(Episode::id, Function.identity(), (a, b) -> a));
        return pageIds.stream().map(found::get).filter(e -> e != null).toList();
    }

    /** An episode as the sorts here need it. */
    record Light(int id, int seriesId, int season, int number, Instant aired, int fileId) {
        static Light of(Document d) {
            Object aired = d.get("airDateUtc");
            // WantedService.number: inside the record, number() is its own episode number
            return new Light(WantedService.number(d.get("_id")), WantedService.number(d.get("seriesId")),
                    WantedService.number(d.get("seasonNumber")), WantedService.number(d.get("episodeNumber")),
                    aired instanceof java.util.Date date ? date.toInstant() : null,
                    WantedService.number(d.get("episodeFileId")));
        }
    }

    private static final Comparator<Light> NEWEST = Comparator.comparing(Light::aired,
            Comparator.nullsLast(Comparator.<Instant>reverseOrder())).thenComparing(
            Comparator.comparingInt(Light::id).reversed());

    /**
     * The order of the sorts done here.
     *
     * @param by series, episode or quality
     * @param titles the series' sort titles
     * @param rankOfFile each file's place by quality and score
     * @return the order, ascending
     */
    static Comparator<Light> order(SortBy by, Map<Integer, String> titles, Map<Integer, Integer> rankOfFile) {
        Comparator<Light> series = Comparator.comparing(l -> titles.getOrDefault(l.seriesId(), ""));
        return switch (by) {
            case EPISODE -> series.thenComparingInt(Light::season).thenComparingInt(Light::number);
            case QUALITY -> Comparator.comparingInt(l -> rankOfFile.getOrDefault(l.fileId(), -1));
            default -> series;
        };
    }

    /** The files' places by quality, then score, lowest first. */
    static Map<Integer, Integer> fileRanks(List<Document> files) {
        List<Document> sorted = new ArrayList<>(files);
        sorted.sort(Comparator.comparingInt(WantedService::qualityWeight)
                .thenComparingInt(d -> number(d.get("customFormatScore"))));
        Map<Integer, Integer> ranks = new HashMap<>();
        for (int i = 0; i < sorted.size(); i++) {
            ranks.put(number(sorted.get(i).get("_id")), i);
        }
        return ranks;
    }

    private static int qualityWeight(Document file) {
        Document model = file.get("quality", Document.class);
        Document quality = model == null ? null : model.get("quality", Document.class);
        return quality == null ? -1 : Qualities.byId(number(quality.get("_id"))).map(Qualities.Default::weight)
                .orElse(0);
    }

    /** Every series' sort title, lower case: only those two fields are read. */
    private Map<Integer, String> sortTitles() {
        Query q = new Query();
        q.fields().include("sortTitle", "title");
        Map<Integer, String> titles = new HashMap<>();
        for (Document d : mongo.find(q, Document.class, SERIES)) {
            Object t = d.get("sortTitle") != null ? d.get("sortTitle") : d.get("title");
            titles.put(number(d.get("_id")), t == null ? "" : t.toString().toLowerCase(Locale.ROOT));
        }
        return titles;
    }

    /** The page's episodes with their series and files, read whole. */
    private List<Wanted> rows(List<Episode> episodes) {
        Set<Integer> seriesIds = new HashSet<>();
        Set<Integer> fileIds = new HashSet<>();
        episodes.forEach(e -> {
            seriesIds.add(e.seriesId());
            if (e.episodeFileId() != 0) {
                fileIds.add(e.episodeFileId());
            }
        });
        Map<Integer, Series> series = mongo.find(Query.query(Criteria.where("id").in(seriesIds)), Series.class)
                .stream().collect(Collectors.toMap(Series::id, Function.identity(), (a, b) -> a));
        Map<Integer, EpisodeFile> files = fileIds.isEmpty() ? Map.of()
                : mongo.find(Query.query(Criteria.where("id").in(fileIds)), EpisodeFile.class).stream()
                        .collect(Collectors.toMap(EpisodeFile::id, Function.identity(), (a, b) -> a));
        List<Wanted> rows = new ArrayList<>();
        for (Episode e : episodes) {
            Series s = series.get(e.seriesId());
            if (s != null) {
                EpisodeFile f = files.get(e.episodeFileId());
                rows.add(new Wanted(e, s, f, f == null ? 0 : f.customFormatScore()));
            }
        }
        return rows;
    }

    private static List<Integer> ids(List<Document> docs) {
        return docs.stream().map(d -> number(d.get("_id"))).toList();
    }

    private static int number(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }
}
