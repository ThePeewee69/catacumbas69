package com.catacumbas69.catasonarr.statistics;

import com.catacumbas69.catarr.model.Viewing;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.CatasonarrActor;
import com.catacumbas69.catasonarr.service.HistoryService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * The Statistics pages' figures (orch.md decision 217), each worked out when asked for, from what MongoDB keeps: the
 * episode files, Tautulli's viewings and the history. The library's size is also kept once a day, since a deleted
 * file leaves no trace of what it took.
 */
@Service
public class LibraryStatistics {

    /** Where the library's size is kept, a document a day. */
    static final String SPACE = "catasonarr_space";

    private static final String FILES = "catasonarr_episodefiles";
    private static final String HISTORY = "catasonarr_history";
    private static final String STARTED = "startedAt";
    private static final String TITLE = "title";
    /** How many series, of those that take the most, and viewings in one list, are told. */
    private static final int MOST = 25;
    private static final int VIEWINGS = 500;

    private final MongoTemplate mongo;
    private final Library library;
    private final CatarrEvents events;
    private final Clock clock;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param library the series
     * @param events events
     * @param clock the time
     */
    public LibraryStatistics(MongoTemplate mongo, Library library, CatarrEvents events, Clock clock) {
        this.mongo = mongo;
        this.library = library;
        this.events = events;
        this.clock = clock;
    }

    /**
     * The space the series take.
     *
     * @param period {@code 30d}, {@code 12m} or {@code all}, for how it grew
     * @param zone whose days
     * @return {@code bytes}, {@code files}, {@code series}, {@code largest}, {@code qualities}, {@code codecs},
     *         {@code bucket}, {@code growth} and {@code recordedSince}
     */
    public Map<String, Object> space(String period, ZoneId zone) {
        List<SpaceUse.FileUse> files = files();
        Map<Integer, String> titles = titles();
        List<SpaceUse.Use> bySeries = SpaceUse.by(files, f -> String.valueOf(f.seriesId()));
        NavigableMap<LocalDate, Long> recorded = recorded();
        Instant oldest = files.stream().map(SpaceUse.FileUse::added).filter(Objects::nonNull)
                .min(Instant::compareTo).orElse(null);
        Period shown = Period.named(period, false, oldest, clock.instant(), zone);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("bytes", files.stream().mapToLong(SpaceUse.FileUse::size).sum());
        v.put("files", files.size());
        v.put("series", bySeries.size());
        v.put("largest", bySeries.stream().limit(MOST).map(u -> named(u, titles)).toList());
        v.put("qualities", SpaceUse.by(files, f -> f.quality() == null ? "Unknown" : f.quality()));
        v.put("codecs", SpaceUse.by(files, f -> SpaceUse.codecName(f.codec())));
        v.put("bucket", shown.bucket());
        v.put("growth", SpaceUse.growth(files, recorded, shown));
        v.put("recordedSince", recorded.isEmpty() ? null : recorded.firstKey());
        return v;
    }

    /**
     * What was watched.
     *
     * @param period {@code 30d}, {@code 12m} or {@code all}; not used with {@code from}
     * @param from the first instant, or {@code null}
     * @param to the end, not included, or {@code null} for now
     * @param zone whose days
     * @return {@code bucket}, {@code from}, {@code to}, {@code watched} and {@code since}, the oldest viewing
     */
    public Map<String, Object> watched(String period, Instant from, Instant to, ZoneId zone) {
        Instant oldest = oldestViewing();
        Instant now = clock.instant();
        Period shown = from == null
                ? Period.named(period, false, oldest, now, zone)
                : Period.between(from, to == null ? now : to, zone);
        List<Viewing> viewings = mongo.find(Query.query(Criteria.where(STARTED).gte(shown.from()).lt(shown.to())),
                Viewing.class);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("bucket", shown.bucket());
        v.put("from", shown.from());
        v.put("to", shown.to());
        v.put("since", oldest);
        v.put("watched", WatchedUse.watched(viewings, shown, new SeriesFinder(library.allSeries())::find));
        return v;
    }

    /**
     * Who watched what and when, newest first.
     *
     * @param title a title the series has in Plex, or {@code null} for every series
     * @param person only this person's, as {@link WatchedUse.Person#key()}, or {@code null} for everyone's
     * @param from the first instant, or {@code null}
     * @param to the end, not included, or {@code null}
     * @return the viewings, {@value #VIEWINGS} at most
     */
    public List<Viewing> viewingsOf(String title, String person, Instant from, Instant to) {
        Criteria asked = within(from, to);
        if (person != null) {
            asked = by(asked, person);
        }
        return mongo.find(Query.query(title == null ? asked : asked.and(TITLE).in(sameSeries(title)))
                .with(Sort.by(Sort.Direction.DESC, STARTED)).limit(VIEWINGS), Viewing.class);
    }

    /**
     * How many viewings there were.
     *
     * @param from the first instant, or {@code null}
     * @param to the end, not included, or {@code null}
     * @param seriesId only of this series, or {@code null}
     * @return the count
     */
    public long count(Instant from, Instant to, Integer seriesId) {
        Criteria c = within(from, to);
        if (seriesId != null) {
            SeriesFinder finder = new SeriesFinder(library.allSeries());
            c = c.and(TITLE).in(titlesWatched().stream().filter(t -> finder.find(t).contains(seriesId)).toList());
        }
        return mongo.count(Query.query(c), Viewing.class);
    }

    /**
     * The series on the disk that nobody watched for some months, those that take the most first.
     *
     * @param months the months
     * @return {@code bytes}, {@code series}, {@code since}, the oldest viewing, and {@code unknown}, the titles
     *         watched in Plex that are no series of the library
     */
    public Map<String, Object> unwatched(int months) {
        List<Viewing> viewings = mongo.findAll(Viewing.class);
        SeriesFinder finder = new SeriesFinder(library.allSeries());
        Instant before = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).minusMonths(months)
                .atStartOfDay(ZoneOffset.UTC).toInstant();
        Map<Integer, String> titles = titles();
        List<WatchedUse.Waiting> waiting = WatchedUse.waiting(files(), WatchedUse.last(viewings, finder::find), before);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("bytes", waiting.stream().mapToLong(WatchedUse.Waiting::bytes).sum());
        v.put("series", waiting.stream().map(w -> waitingView(w, titles)).toList());
        v.put("since", viewings.stream().map(Viewing::startedAt).min(Instant::compareTo).orElse(null));
        v.put("unknown", viewings.stream().map(Viewing::title).distinct().filter(t -> finder.find(t).isEmpty())
                .sorted(String.CASE_INSENSITIVE_ORDER).toList());
        return v;
    }

    /**
     * The downloads grabbed and failed.
     *
     * @param period {@code 30d}, {@code 12m} or {@code all}
     * @param zone whose days
     * @return {@code bucket} and {@code downloads}
     */
    public Map<String, Object> downloads(String period, ZoneId zone) {
        Query q = Query.query(Criteria.where("eventType").in(HistoryService.GRABBED, HistoryService.DOWNLOAD_FAILED));
        q.fields().include("eventType", "downloadId", "date", "data.indexer");
        List<DownloadUse.Entry> entries = mongo.find(q, Document.class, HISTORY).stream()
                .filter(d -> d.getDate("date") != null).map(LibraryStatistics::entry).toList();
        Instant oldest = entries.stream().map(DownloadUse.Entry::at).min(Instant::compareTo).orElse(null);
        Period shown = Period.named(period, true, oldest, clock.instant(), zone);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("bucket", shown.bucket());
        v.put("downloads", DownloadUse.downloads(entries, shown));
        return v;
    }

    /**
     * Keeps the library's size, once a day (UTC). Audited ({@code statistics.recorded}).
     *
     * @return what it kept, or {@code null} when today's is kept already
     */
    public String record() {
        Instant now = clock.instant();
        String day = LocalDate.ofInstant(now, ZoneOffset.UTC).toString();
        if (mongo.exists(Query.query(Criteria.where("_id").is(day)), SPACE)) {
            return null;
        }
        List<SpaceUse.FileUse> files = files();
        long bytes = files.stream().mapToLong(SpaceUse.FileUse::size).sum();
        long series = files.stream().map(SpaceUse.FileUse::seriesId).distinct().count();
        mongo.insert(new Document("_id", day).append("bytes", bytes).append("files", files.size())
                .append("series", series).append("at", Date.from(now)), SPACE);
        events.action("statistics", "recorded", day, CatasonarrActor.SELF,
                Map.of("bytes", bytes, "files", files.size(), "series", series));
        return "Kept the library's size: " + files.size() + " files of " + series + " series";
    }

    private List<SpaceUse.FileUse> files() {
        Query q = new Query();
        q.fields().include("seriesId", "size", "dateAdded", "quality.quality.name", "mediaInfo.videoFormat");
        return mongo.find(q, Document.class, FILES).stream().map(d -> {
            Date added = d.getDate("dateAdded");
            return new SpaceUse.FileUse(number(d.get("seriesId")).intValue(), number(d.get("size")).longValue(),
                    d.getEmbedded(List.of("quality", "quality", "name"), String.class),
                    d.getEmbedded(List.of("mediaInfo", "videoFormat"), String.class),
                    added == null ? null : added.toInstant());
        }).toList();
    }

    private NavigableMap<LocalDate, Long> recorded() {
        NavigableMap<LocalDate, Long> all = new TreeMap<>();
        for (Document d : mongo.findAll(Document.class, SPACE)) {
            all.put(LocalDate.parse(d.getString("_id")), number(d.get("bytes")).longValue());
        }
        return all;
    }

    private Map<Integer, String> titles() {
        return library.allSeries().stream().collect(Collectors.toMap(Series::id, Series::title, (a, b) -> a));
    }

    private Instant oldestViewing() {
        Viewing v = mongo.findOne(new Query().with(Sort.by(STARTED)).limit(1), Viewing.class);
        return v == null ? null : v.startedAt();
    }

    private List<String> titlesWatched() {
        return mongo.findDistinct(new Query(), TITLE, Viewing.class, String.class);
    }

    /** Every title watched that is the same series of the library; the title itself when it is none. */
    private List<String> sameSeries(String title) {
        SeriesFinder finder = new SeriesFinder(library.allSeries());
        Integer id = WatchedUse.only(finder.find(title));
        return id == null ? List.of(title)
                : titlesWatched().stream().filter(t -> Objects.equals(id, WatchedUse.only(finder.find(t)))).toList();
    }

    /**
     * Only a person's viewings.
     *
     * @param c the viewings so far
     * @param person who, as {@link WatchedUse#person} says
     * @return with the person's name, or Tautulli's id
     */
    static Criteria by(Criteria c, String person) {
        if (person.startsWith(WatchedUse.NAME)) {
            return c.and("person").is(person.substring(WatchedUse.NAME.length())).and("userId").in(null, 0L);
        }
        if (!person.matches(WatchedUse.ID + "\\d{1,18}")) {
            throw new BadRequestException("person", "Not a person's key: id:3 or name:Ana");
        }
        return c.and("userId").is(Long.valueOf(person.substring(WatchedUse.ID.length())));
    }

    private static Criteria within(Instant from, Instant to) {
        Criteria c = Criteria.where(STARTED).gte(from == null ? Instant.EPOCH : from);
        return to == null ? c : c.lt(to);
    }

    private static DownloadUse.Entry entry(Document d) {
        return new DownloadUse.Entry(number(d.get("_id")).intValue(), d.getString("downloadId"),
                HistoryService.DOWNLOAD_FAILED.equals(d.getString("eventType")),
                d.getEmbedded(List.of("data", "indexer"), String.class), d.getDate("date").toInstant());
    }

    private static Map<String, Object> named(SpaceUse.Use use, Map<Integer, String> titles) {
        int id = Integer.parseInt(use.key());
        return Map.of("seriesId", id, TITLE, titles.getOrDefault(id, "Series " + id), "bytes", use.bytes(),
                "files", use.files());
    }

    private static Map<String, Object> waitingView(WatchedUse.Waiting w, Map<Integer, String> titles) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("seriesId", w.seriesId());
        v.put(TITLE, titles.getOrDefault(w.seriesId(), "Series " + w.seriesId()));
        v.put("bytes", w.bytes());
        v.put("files", w.files());
        v.put("lastWatched", w.lastWatched());
        v.put("lastPerson", w.lastPerson());
        v.put("since", w.since());
        return v;
    }

    private static Number number(Object o) {
        return o instanceof Number n ? n : 0;
    }
}
