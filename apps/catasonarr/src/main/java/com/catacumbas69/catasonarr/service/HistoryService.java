package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.model.Language;
import com.catacumbas69.catarr.quality.QualityModel;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catarr.service.Sequences;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.History;
import com.catacumbas69.catasonarr.model.Series;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * Sonarr's episode history (orch.md decision 122): one record per episode for every grab, import, failure,
 * deletion, rename and ignored download. It ties a download (its hash) to the series and episodes it was grabbed
 * for, so a restart loses nothing.
 */
@Service
public class HistoryService {

    /** Sequence name. */
    public static final String SEQUENCE = "history";

    /** Its MongoDB collection. */
    private static final String COLLECTION = "catasonarr_history";

    /** The series' collection, for their titles. */
    private static final String SERIES = "catasonarr_series";

    /** Grabbed by Catasonarr. */
    public static final String GRABBED = "grabbed";
    /** Imported from a download. */
    public static final String DOWNLOAD_FOLDER_IMPORTED = "downloadFolderImported";
    /** Found in the series' folder (rescan). */
    public static final String SERIES_FOLDER_IMPORTED = "seriesFolderImported";
    /** The download failed. */
    public static final String DOWNLOAD_FAILED = "downloadFailed";
    /** The file was deleted. */
    public static final String EPISODE_FILE_DELETED = "episodeFileDeleted";
    /** The file was renamed. */
    public static final String EPISODE_FILE_RENAMED = "episodeFileRenamed";
    /** The download was ignored (removed from the queue without blocklisting). */
    public static final String DOWNLOAD_IGNORED = "downloadIgnored";

    private final MongoTemplate mongo;
    private final Sequences sequences;
    private final Library library;
    private final Clock clock;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param sequences ids
     * @param library the series and episodes, to sort the history by them
     * @param clock the time
     */
    public HistoryService(MongoTemplate mongo, Sequences sequences, Library library, Clock clock) {
        this.mongo = mongo;
        this.sequences = sequences;
        this.library = library;
        this.clock = clock;
    }

    /**
     * Records an event for each episode.
     *
     * @param eventType e.g. {@link #GRABBED}
     * @param seriesId the series
     * @param episodeIds the episodes
     * @param sourceTitle the release's or file's name
     * @param quality the quality
     * @param languages the languages
     * @param downloadId the download's id, or {@code null}
     * @param data more
     * @return the records
     */
    public List<History> record(String eventType, int seriesId, Collection<Integer> episodeIds, String sourceTitle,
                                QualityModel quality, List<Language> languages, String downloadId,
                                Map<String, String> data) {
        Instant now = clock.instant();
        List<History> all = new ArrayList<>();
        for (int episodeId : episodeIds) {
            History h = new History(sequences.next(SEQUENCE), episodeId, seriesId, sourceTitle, quality,
                    languages == null ? List.of() : languages, now, eventType, downloadId, data);
            mongo.insert(h);
            all.add(h);
        }
        return all;
    }

    /**
     * One page of the history, newest first.
     *
     * @param page from 1
     * @param pageSize records per page
     * @param eventType only this event, or {@code null}
     * @param episodeId only this episode, or {@code null}
     * @param downloadId only this download, or {@code null}
     * @param seriesIds only these series, or {@code null}
     * @return the records
     */
    public List<History> page(int page, int pageSize, String eventType, Integer episodeId, String downloadId,
                              Collection<Integer> seriesIds) {
        return page(page, pageSize, eventType, episodeId, downloadId, seriesIds, "date", false);
    }

    /**
     * One page of the history, sorted by one of its columns over the whole history (orch.md decision 139).
     *
     * @param page from 1
     * @param pageSize records per page
     * @param eventType only this event, or {@code null}
     * @param episodeId only this episode, or {@code null}
     * @param downloadId only this download, or {@code null}
     * @param seriesIds only these series, or {@code null}
     * @param sortKey the column ({@link HistoryOrder#key})
     * @param ascending A to Z, oldest or lowest first
     * @return the records
     */
    @SuppressWarnings("checkstyle:parameternumber")
    public List<History> page(int page, int pageSize, String eventType, Integer episodeId, String downloadId,
                              Collection<Integer> seriesIds, String sortKey, boolean ascending) {
        String key = HistoryOrder.key(sortKey);
        long skip = (long) Math.max(0, page - 1) * pageSize;
        if (HistoryOrder.STORED.contains(key)) {
            Sort.Direction direction = ascending ? Sort.Direction.ASC : Sort.Direction.DESC;
            Sort sort = Sort.by(direction, key);
            if (!"date".equals(key)) {
                sort = sort.and(Sort.by(Sort.Direction.DESC, "date"));
            }
            Query q = filter(eventType, episodeId, downloadId, seriesIds)
                    .with(sort.and(Sort.by(Sort.Direction.DESC, "id"))).skip(skip).limit(pageSize);
            return mongo.find(q, History.class);
        }
        // The series, the episode and the quality are sorted here: only what they are sorted by is read
        Query keysQuery = filter(eventType, episodeId, downloadId, seriesIds);
        keysQuery.fields().include("seriesId", "episodeId", "date", "quality");
        List<HistoryOrder.Keys> keys = mongo.find(keysQuery, Document.class, COLLECTION).stream()
                .map(HistoryService::keys).toList();
        // Only each series' titles are read (orch.md decision 142)
        Query titlesQuery = new Query();
        titlesQuery.fields().include("title", "sortTitle");
        Map<Integer, String> titles = mongo.find(titlesQuery, Document.class, SERIES).stream().collect(Collectors.toMap(
                d -> number(d.get("_id")),
                d -> Objects.toString(d.get("sortTitle") != null ? d.get("sortTitle") : d.get("title"), "")
                        .toLowerCase(Locale.ROOT),
                (a, b) -> a));
        Map<Integer, Episode> episodes = "episode".equals(key)
                ? library.episodes(keys.stream().map(HistoryOrder.Keys::episodeId).distinct().toList()).stream()
                        .collect(Collectors.toMap(Episode::id, Function.identity(), (a, b) -> a))
                : Map.of();
        List<Integer> ids = keys.stream().sorted(HistoryOrder.comparator(key, titles, episodes, ascending))
                .skip(skip).limit(pageSize).map(HistoryOrder.Keys::id).toList();
        Map<Integer, History> found = mongo.find(Query.query(Criteria.where("id").in(ids)), History.class).stream()
                .collect(Collectors.toMap(History::id, Function.identity()));
        return ids.stream().map(found::get).filter(Objects::nonNull).toList();
    }

    static HistoryOrder.Keys keys(Document d) {
        Document quality = d.get("quality", Document.class);
        Document q = quality == null ? null : quality.get("quality", Document.class);
        Document revision = quality == null ? null : quality.get("revision", Document.class);
        Date date = d.getDate("date");
        // Spring Data keeps a nested record's id as _id, so the quality's id is there (orch.md decision 144)
        int qualityId = q == null ? 0 : number(q.containsKey("_id") ? q.get("_id") : q.get("id"));
        return new HistoryOrder.Keys(number(d.get("_id")), number(d.get("seriesId")), number(d.get("episodeId")),
                date == null ? null : date.toInstant(), qualityId,
                revision == null ? 0 : number(revision.get("version")), revision == null ? 0
                : number(revision.get("real")));
    }

    private static int number(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }

    /**
     * How many records a filter has.
     *
     * @param eventType only this event, or {@code null}
     * @param episodeId only this episode, or {@code null}
     * @param downloadId only this download, or {@code null}
     * @param seriesIds only these series, or {@code null}
     * @return the count
     */
    public long count(String eventType, Integer episodeId, String downloadId, Collection<Integer> seriesIds) {
        return mongo.count(filter(eventType, episodeId, downloadId, seriesIds), History.class);
    }

    /**
     * A series' history, newest first.
     *
     * @param seriesId the series
     * @param seasonNumber only this season's episodes, or {@code null}
     * @param episodeIds the season's episodes when a season is given
     * @return the records
     */
    public List<History> bySeries(int seriesId, Integer seasonNumber, Collection<Integer> episodeIds) {
        Criteria c = Criteria.where("seriesId").is(seriesId);
        if (seasonNumber != null) {
            c = c.and("episodeId").in(episodeIds);
        }
        return mongo.find(Query.query(c).with(Sort.by(Sort.Direction.DESC, "date")), History.class);
    }

    /**
     * The records since a time, oldest first.
     *
     * @param since the time
     * @param eventType only this event, or {@code null}
     * @return the records
     */
    public List<History> since(Instant since, String eventType) {
        Criteria c = Criteria.where("date").gte(since);
        if (eventType != null) {
            c = c.and("eventType").is(eventType);
        }
        return mongo.find(Query.query(c).with(Sort.by("date")), History.class);
    }

    /**
     * An episode's history, newest first.
     *
     * @param episodeId the episode
     * @return the records
     */
    public List<History> byEpisode(int episodeId) {
        return mongo.find(Query.query(Criteria.where("episodeId").is(episodeId))
                .with(Sort.by(Sort.Direction.DESC, "date")), History.class);
    }

    /**
     * An episode's newest record.
     *
     * @param episodeId the episode
     * @return the record, if any
     */
    public Optional<History> mostRecentForEpisode(int episodeId) {
        return byEpisode(episodeId).stream().findFirst();
    }

    /**
     * A download's records, newest first.
     *
     * @param downloadId the download's id
     * @return the records
     */
    public List<History> byDownloadId(String downloadId) {
        return mongo.find(Query.query(Criteria.where("downloadId").is(downloadId))
                .with(Sort.by(Sort.Direction.DESC, "date")), History.class);
    }

    /**
     * The import that made an episode file (orch.md decision 157): its download's id is the torrent it came from.
     *
     * @param episodeFileId the file
     * @return the newest import record that names it, if any
     */
    public Optional<History> importOf(int episodeFileId) {
        return Optional.ofNullable(mongo.findOne(Query.query(Criteria.where("eventType").is(DOWNLOAD_FOLDER_IMPORTED)
                .and("data.fileId").is(String.valueOf(episodeFileId))).with(Sort.by(Sort.Direction.DESC, "date")),
                History.class));
    }

    /**
     * The files found on disk since a time, by series (orch.md decision 160): those a rescan found in a series' folder
     * that Catasonarr did not import, for the metric behind the alert {@code CatasonarrFilesFoundOnDisk}.
     *
     * @param since from when
     * @return how many files, by the series' title
     */
    public Map<String, Integer> foundOnDiskSince(Instant since) {
        Query q = Query.query(Criteria.where("eventType").is(SERIES_FOLDER_IMPORTED).and("date").gte(since));
        q.fields().include("seriesId", "data");
        Map<Integer, Set<Object>> files = new HashMap<>();
        for (Document d : mongo.find(q, Document.class, COLLECTION)) {
            Object data = d.get("data");
            Object fileId = data instanceof Document m ? m.get("fileId") : null;
            files.computeIfAbsent(number(d.get("seriesId")), k -> new HashSet<>())
                    .add(fileId != null ? fileId : d.get("_id"));
        }
        Map<String, Integer> bySeries = new TreeMap<>();
        files.forEach((seriesId, ids) -> bySeries.merge(library.series(seriesId).map(Series::title)
                .orElse("series " + seriesId), ids.size(), Integer::sum));
        return bySeries;
    }

    /**
     * A download's grab records.
     *
     * @param downloadId the download's id
     * @return the grabs
     */
    public List<History> grabbed(String downloadId) {
        return byDownloadId(downloadId).stream().filter(h -> GRABBED.equals(h.eventType())).toList();
    }

    /**
     * A record.
     *
     * @param id the id
     * @return the record
     */
    public History get(int id) {
        History h = mongo.findById(id, History.class);
        if (h == null) {
            throw new NotFoundException("History " + id);
        }
        return h;
    }

    /**
     * Forgets a series' history.
     *
     * @param seriesId the series
     */
    public void deleteBySeries(int seriesId) {
        mongo.remove(Query.query(Criteria.where("seriesId").is(seriesId)), History.class);
    }

    private static Query filter(String eventType, Integer episodeId, String downloadId,
                                Collection<Integer> seriesIds) {
        Criteria c = new Criteria();
        List<Criteria> all = new ArrayList<>();
        if (eventType != null) {
            all.add(Criteria.where("eventType").is(eventType));
        }
        if (episodeId != null) {
            all.add(Criteria.where("episodeId").is(episodeId));
        }
        if (downloadId != null) {
            all.add(Criteria.where("downloadId").is(downloadId));
        }
        if (seriesIds != null) {
            all.add(Criteria.where("seriesId").in(seriesIds));
        }
        return all.isEmpty() ? new Query() : Query.query(c.andOperator(all.toArray(Criteria[]::new)));
    }
}
