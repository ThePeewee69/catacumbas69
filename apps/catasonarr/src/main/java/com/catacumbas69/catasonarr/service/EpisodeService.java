package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Episodes and the statistics Sonarr shows of them (orch.md decision 112).
 */
@Service
public class EpisodeService {

    /** The collection of episodes. */
    public static final String COLLECTION = "catasonarr_episodes";
    /** Sequence name. */
    public static final String SEQUENCE = "episode";

    private final MongoTemplate mongo;
    private final CatarrEvents events;
    private final Clock clock;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param events events
     * @param clock the time
     */
    public EpisodeService(MongoTemplate mongo, CatarrEvents events, Clock clock) {
        this.mongo = mongo;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Returns a series' episodes, by season and number.
     *
     * @param seriesId the series
     * @param seasonNumber only this season, or {@code null} for all
     * @return the episodes
     */
    public List<Episode> bySeries(int seriesId, Integer seasonNumber) {
        Criteria c = Criteria.where("seriesId").is(seriesId);
        if (seasonNumber != null) {
            c = c.and("seasonNumber").is(seasonNumber);
        }
        return mongo.find(Query.query(c).with(Sort.by("seasonNumber", "episodeNumber")), Episode.class);
    }

    /**
     * Returns episodes by id.
     *
     * @param ids the ids
     * @return the episodes found, by series, season and number
     */
    public List<Episode> byIds(Collection<Integer> ids) {
        return mongo.find(Query.query(Criteria.where("id").in(ids))
                .with(Sort.by("seriesId", "seasonNumber", "episodeNumber")), Episode.class);
    }

    /**
     * Returns an episode.
     *
     * @param id the id
     * @return the episode
     */
    public Episode get(int id) {
        Episode e = mongo.findById(id, Episode.class);
        if (e == null) {
            throw new NotFoundException("Episode " + id);
        }
        return e;
    }

    /**
     * Sets whether episodes are monitored.
     *
     * @param ids the episodes
     * @param monitored the flag
     * @param actor who did it
     * @return the episodes as saved
     */
    public List<Episode> setMonitored(Collection<Integer> ids, boolean monitored, String actor) {
        if (ids.isEmpty()) {
            return List.of();
        }
        mongo.updateMulti(Query.query(Criteria.where("id").in(ids)), Update.update("monitored", monitored),
                Episode.class);
        List<Episode> episodes = byIds(ids);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("episodeIds", ids);
        details.put("monitored", monitored);
        events.action("episode", monitored ? "monitored" : "unmonitored", "episodes " + ids, actor, details);
        return episodes;
    }

    /**
     * Statistics of the given series' seasons (orch.md decision 128): one pass over the episode files and one over
     * the episodes, reading only the fields counted, with the episodes that have a file in a hash set, so the cost
     * grows with the library and not with its square.
     *
     * @param seriesIds the series, or {@code null} for all
     * @return series id to season number to statistics
     */
    public Map<Integer, Map<Integer, Statistics>> statistics(Collection<Integer> seriesIds) {
        Date now = Date.from(clock.instant());
        Bson ofSeries = seriesIds == null ? new Document() : Filters.in("seriesId", seriesIds);
        Set<Integer> withFiles = new HashSet<>();
        Map<Integer, Map<Integer, Long>> sizes = new HashMap<>();
        Map<Integer, Map<Integer, Date>> added = new HashMap<>();
        for (Document f : mongo.getCollection(mongo.getCollectionName(EpisodeFile.class)).find(ofSeries)
                .projection(Projections.include("seriesId", "seasonNumber", "size", "episodeIds", "dateAdded"))) {
            sizes.computeIfAbsent(f.getInteger("seriesId"), k -> new HashMap<>())
                    .merge(f.getInteger("seasonNumber"), number(f.get("size")), Long::sum);
            if (f.get("dateAdded") instanceof Date when) {
                added.computeIfAbsent(f.getInteger("seriesId"), k -> new HashMap<>())
                        .merge(f.getInteger("seasonNumber"), when, (a, b) -> a.after(b) ? a : b);
            }
            List<?> ids = f.get("episodeIds", List.class);
            if (ids != null) {
                ids.forEach(id -> withFiles.add(((Number) id).intValue()));
            }
        }
        Map<Integer, Map<Integer, Counts>> counts = new HashMap<>();
        for (Document e : mongo.getCollection(COLLECTION).find(ofSeries)
                .projection(Projections.include("_id", "seriesId", "seasonNumber", "monitored", "airDateUtc"))) {
            Counts c = counts.computeIfAbsent(e.getInteger("seriesId"), k -> new HashMap<>())
                    .computeIfAbsent(e.getInteger("seasonNumber"), k -> new Counts());
            boolean hasFile = withFiles.contains(e.getInteger("_id"));
            boolean monitored = Boolean.TRUE.equals(e.getBoolean("monitored"));
            Date air = e.getDate("airDateUtc");
            boolean aired = monitored && air != null && !air.after(now);
            c.total++;
            if (aired || hasFile) {
                c.aired++;
            }
            if (hasFile) {
                c.files++;
            }
            if (monitored && air != null && air.after(now) && (c.next == null || air.before(c.next))) {
                c.next = air;
            }
            if (aired && (c.previous == null || air.after(c.previous))) {
                c.previous = air;
            }
        }
        Map<Integer, Map<Integer, Statistics>> result = new HashMap<>();
        counts.forEach((series, seasons) -> seasons.forEach((season, c) -> result
                .computeIfAbsent(series, k -> new HashMap<>()).put(season, new Statistics(season, c.total, c.aired,
                        c.files, sizes.getOrDefault(series, Map.of()).getOrDefault(season, 0L), instant(c.next),
                        instant(c.previous), instant(added.getOrDefault(series, Map.of()).get(season))))));
        return result;
    }

    /** A season's counts while the episodes are read. */
    private static final class Counts {
        private int total;
        private int aired;
        private int files;
        private Date next;
        private Date previous;
    }

    private static long number(Object o) {
        return o instanceof Number n ? n.longValue() : 0L;
    }

    private static Instant instant(Date date) {
        return date == null ? null : date.toInstant();
    }
}
