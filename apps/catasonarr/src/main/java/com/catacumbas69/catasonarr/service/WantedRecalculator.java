package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catarr.tasks.TaskTracker;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Series;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Keeps the Wanted's stored fields right (orch.md decision 149), one series at a time on its own thread:
 * <ul>
 *   <li>at start, when episodes or files lack them (the first start after the change), it fills them in for every
 *       series, between a {@code wanted.backfillStarted} and a {@code wanted.backfillFinished} (or
 *       {@code wanted.backfillFailed}); the Wanted says it is still calculating meanwhile;</li>
 *   <li>when a profile, a custom format a profile scores, a series' profile or an import of profiles changes, it
 *       grades again the files of the series touched and sends one {@code wanted.recalculated} with the counts of
 *       each series.</li>
 * </ul>
 * The files' writes keep the fields themselves ({@link EpisodeFileService}); this is only for what changes under them.
 */
@Service
public class WantedRecalculator {

    /**
     * What a series' recalculation found.
     *
     * @param seriesId the series
     * @param title its title
     * @param files its files
     * @param cutoffUnmet its files below the cutoff, after
     * @param changed its files that went above or below the cutoff
     * @param episodesLinked its episodes whose file id was set (the backfill only)
     */
    public record SeriesCount(int seriesId, String title, int files, int cutoffUnmet, int changed,
                              int episodesLinked) {
    }

    /**
     * Whether the backfill is running, for the page.
     *
     * @param calculating it is
     * @param done series done
     * @param total series in all
     */
    public record Status(boolean calculating, int done, int total) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(WantedRecalculator.class);
    private static final String EPISODES = "catasonarr_episodes";
    private static final String FILES = "catasonarr_episodefiles";

    private final MongoTemplate mongo;
    private final TaskTracker tracker;
    private final FileGrades grades;
    private final CatarrEvents events;
    private final CatasonarrSetup setup;
    private final Clock clock;
    private final ExecutorService worker;
    private final AtomicInteger done = new AtomicInteger();
    private final AtomicInteger total = new AtomicInteger();
    private volatile boolean calculating = true;

    /**
     * Creates the recalculator.
     *
     * @param mongo MongoDB
     * @param grades a file's cutoff and score
     * @param events events
     * @param setup the indexes, made before the backfill
     * @param clock the time
     * @param tracker the runs System → Tasks shows (orch.md decision 153)
     */
    public WantedRecalculator(MongoTemplate mongo, FileGrades grades, CatarrEvents events, CatasonarrSetup setup,
                              Clock clock, TaskTracker tracker) {
        this.tracker = tracker;
        this.mongo = mongo;
        this.grades = grades;
        this.events = events;
        this.setup = setup;
        this.clock = clock;
        this.worker = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("wanted-recalculator").factory());
    }

    /**
     * Fills the fields in, in the background, when they are missing.
     *
     * @param ready the app is ready
     */
    @EventListener(ApplicationReadyEvent.class)
    public void started(ApplicationReadyEvent ready) {
        worker.submit(() -> Flow.run(Flow.newId(), () -> {
            if (needsBackfill()) {
                tracker.run("wanted-backfill", "Wanted: first grading", "internal", "start", CatasonarrActor.SELF,
                        () -> {
                            backfillIfNeeded();
                            return "Every file graded, every episode linked to its file";
                        });
            } else {
                backfillIfNeeded();
            }
        }));
    }

    /**
     * Grades again the files of the series a change touches, in the background.
     *
     * @param stale what changed
     */
    @EventListener
    public void stale(WantedStale stale) {
        String flow = stale.flow() != null ? stale.flow() : Flow.newId();
        // Queued at once, so System → Tasks shows it waiting behind the one running (orch.md decision 153)
        String run = tracker.queue("wanted-recalculation", "Wanted: grade again", "internal", "event", stale.actor(),
                null);
        worker.submit(() -> Flow.run(flow, () -> {
            try {
                tracker.runQueued(run, () -> {
                    recalculate(stale);
                    return "After " + stale.reason() + " " + stale.subject();
                });
            } catch (RuntimeException e) {
                LOG.warn("Wanted not recalculated after {} {}: {}", stale.reason(), stale.subject(), e.getMessage());
            }
        }));
    }

    /**
     * Whether the backfill is running.
     *
     * @return its state
     */
    public Status status() {
        return new Status(calculating, done.get(), total.get());
    }

    /** Stops the thread. */
    @PreDestroy
    public void stop() {
        worker.shutdownNow();
    }

    /** At start: the backfill when episodes or files lack the fields. */
    void backfillIfNeeded() {
        try {
            setup.ensure();
            if (needsBackfill()) {
                backfill();
            }
        } catch (RuntimeException e) {
            LOG.warn("Wanted backfill failed ({}); tried again at the next start", e.getMessage());
            events.action("wanted", "backfillFailed", "wanted", CatasonarrActor.SELF,
                    Map.of("error", String.valueOf(e.getMessage()), "seriesDone", done.get()));
        } finally {
            calculating = false;
        }
    }

    /**
     * Whether an episode lacks its file id or a file its grade.
     *
     * @return one does
     */
    boolean needsBackfill() {
        return mongo.exists(Query.query(Criteria.where("episodeFileId").exists(false)), EPISODES)
                || mongo.exists(Query.query(Criteria.where("cutoffNotMet").exists(false)), FILES);
    }

    /** Every series' files graded and episodes linked, then whatever is left (of no series) set to none. */
    void backfill() {
        long started = clock.millis();
        List<Series> all = mongo.find(new Query().with(Sort.by("id")), Series.class);
        calculating = true;
        total.set(all.size());
        done.set(0);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("series", all.size());
        before.put("episodes", mongo.count(new Query(), EPISODES));
        before.put("files", mongo.count(new Query(), FILES));
        events.action("wanted", "backfillStarted", "wanted", CatasonarrActor.SELF, before);
        LOG.info("Wanted backfill started: {} series", all.size());
        Map<Integer, QualityProfile> profiles = new HashMap<>();
        int files = 0;
        int unmet = 0;
        int linked = 0;
        for (Series s : all) {
            SeriesCount c = recalculate(s, profile(s, profiles), true);
            files += c.files();
            unmet += c.cutoffUnmet();
            linked += c.episodesLinked();
            done.incrementAndGet();
        }
        mongo.updateMulti(Query.query(Criteria.where("episodeFileId").exists(false)),
                Update.update("episodeFileId", 0), EPISODES);
        mongo.updateMulti(Query.query(Criteria.where("cutoffNotMet").exists(false)),
                Update.update("cutoffNotMet", false).set("customFormatScore", 0), FILES);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("series", all.size());
        after.put("files", files);
        after.put("cutoffUnmet", unmet);
        after.put("episodesLinked", linked);
        after.put("seconds", (clock.millis() - started) / 1000);
        events.action("wanted", "backfillFinished", "wanted", CatasonarrActor.SELF, after);
        LOG.info("Wanted backfill finished: {} series, {} files ({} below the cutoff), {} episodes linked",
                all.size(), files, unmet, linked);
    }

    /**
     * The series a change touches, their files graded again, and one event with the counts.
     *
     * @param stale what changed
     * @return the counts, by series
     */
    List<SeriesCount> recalculate(WantedStale stale) {
        Query which = new Query().with(Sort.by("id"));
        if (!stale.all()) {
            List<Criteria> any = new ArrayList<>();
            if (!stale.seriesIds().isEmpty()) {
                any.add(Criteria.where("id").in(stale.seriesIds()));
            }
            if (!stale.profileIds().isEmpty()) {
                any.add(Criteria.where("qualityProfileId").in(stale.profileIds()));
            }
            if (any.isEmpty()) {
                return List.of();
            }
            which.addCriteria(new Criteria().orOperator(any));
        }
        Map<Integer, QualityProfile> profiles = new HashMap<>();
        List<SeriesCount> counts = new ArrayList<>();
        for (Series s : mongo.find(which, Series.class)) {
            counts.add(recalculate(s, profile(s, profiles), false));
        }
        List<Map<String, Object>> bySeries = counts.stream().map(c -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("seriesId", c.seriesId());
            m.put("title", c.title());
            m.put("files", c.files());
            m.put("cutoffUnmet", c.cutoffUnmet());
            m.put("changed", c.changed());
            return m;
        }).toList();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", stale.reason());
        details.put("series", counts.size());
        details.put("files", counts.stream().mapToInt(SeriesCount::files).sum());
        details.put("cutoffUnmet", counts.stream().mapToInt(SeriesCount::cutoffUnmet).sum());
        details.put("changed", counts.stream().mapToInt(SeriesCount::changed).sum());
        details.put("bySeries", bySeries);
        events.action("wanted", "recalculated", stale.reason() + " " + stale.subject(), stale.actor(), details);
        return counts;
    }

    /**
     * One series: its files graded again (only those whose grade changed are written, or all for the backfill), and
     * for the backfill its episodes pointed at their files.
     *
     * @param s the series
     * @param profile its profile, or {@code null}
     * @param backfill write every file's grade and link the episodes
     * @return the counts
     */
    SeriesCount recalculate(Series s, QualityProfile profile, boolean backfill) {
        List<EpisodeFile> files = mongo.find(Query.query(Criteria.where("seriesId").is(s.id())), EpisodeFile.class);
        BulkOperations writes = mongo.bulkOps(BulkOperations.BulkMode.UNORDERED, EpisodeFile.class);
        int written = 0;
        int changed = 0;
        int unmet = 0;
        Map<Integer, Integer> fileOfEpisode = new HashMap<>();
        for (EpisodeFile f : files) {
            FileGrades.Grade g = grades.grade(f, s, profile);
            unmet += g.cutoffNotMet() ? 1 : 0;
            boolean flipped = f.cutoffNotMet() != g.cutoffNotMet();
            changed += flipped ? 1 : 0;
            if (backfill || flipped || f.customFormatScore() != g.score()) {
                writes.updateOne(Query.query(Criteria.where("id").is(f.id())),
                        Update.update("cutoffNotMet", g.cutoffNotMet()).set("customFormatScore", g.score()));
                written++;
            }
            if (f.episodeIds() != null) {
                f.episodeIds().forEach(e -> fileOfEpisode.put(e, f.id()));
            }
        }
        if (written > 0) {
            writes.execute();
        }
        int linked = backfill ? link(s.id(), fileOfEpisode) : 0;
        return new SeriesCount(s.id(), s.title(), files.size(), unmet, backfill ? 0 : changed, linked);
    }

    /** A series' episodes pointed at their files: only the ids are read. */
    private int link(int seriesId, Map<Integer, Integer> fileOfEpisode) {
        Query ids = Query.query(Criteria.where("seriesId").is(seriesId));
        ids.fields().include("episodeFileId");
        BulkOperations writes = mongo.bulkOps(BulkOperations.BulkMode.UNORDERED, Episode.class);
        int linked = 0;
        for (Document d : mongo.find(ids, Document.class, EPISODES)) {
            int id = number(d.get("_id"));
            int fileId = fileOfEpisode.getOrDefault(id, 0);
            Object current = d.get("episodeFileId");
            if (current == null || number(current) != fileId) {
                writes.updateOne(Query.query(Criteria.where("id").is(id)), Update.update("episodeFileId", fileId));
                linked++;
            }
        }
        if (linked > 0) {
            writes.execute();
        }
        return linked;
    }

    private QualityProfile profile(Series s, Map<Integer, QualityProfile> profiles) {
        return profiles.computeIfAbsent(s.qualityProfileId(), id -> mongo.findById(id, QualityProfile.class));
    }

    private static int number(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }
}
