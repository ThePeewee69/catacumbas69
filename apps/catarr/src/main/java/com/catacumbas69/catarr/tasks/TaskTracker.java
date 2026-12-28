package com.catacumbas69.catarr.tasks;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.model.TaskRun;
import com.catacumbas69.catarr.service.CatarrEvents;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Keeps every run of background work and tells it (orch.md decision 153): {@code task.queued}, {@code task.started},
 * {@code task.completed}, {@code task.failed} and {@code task.cancelled}, every one of them, also the scheduled runs
 * that found nothing to do (Hugo's choice: filtering may come later). What System → Tasks shows: what runs now, what
 * waits, and the history of 7 days.
 */
@Service
public class TaskTracker {

    /** The statuses of what has not ended. */
    public static final List<String> OPEN = List.of("queued", "running");

    private static final Logger LOG = LoggerFactory.getLogger(TaskTracker.class);

    /**
     * How far a run is, as the run itself says (orch.md decision 172): kept in memory while it runs, for the badge and
     * System → Tasks.
     *
     * @param percent 0 to 100
     * @param detail what it does now, e.g. {@code episodes: 12 340 of 20 000 records}
     */
    public record Progress(int percent, String detail) {
    }

    private final Map<String, Progress> progress = new ConcurrentHashMap<>();
    private final MongoTemplate mongo;
    private final CatarrEvents events;
    private final Clock clock;
    private final String runs;
    private final Duration keep;
    private final CatarrApp app;

    /**
     * Creates the tracker.
     *
     * @param mongo MongoDB
     * @param events events
     * @param clock the time
     * @param keep how long the runs are kept: the commands' 7 days
     * @param collections the collections' names (orch.md decision 180)
     * @param app the application, whose name the message of runs it left open says
     */
    public TaskTracker(MongoTemplate mongo, CatarrEvents events, Clock clock,
                       @Value("${catarr.tasks.keep:7d}") Duration keep, CatarrCollections collections, CatarrApp app) {
        this.mongo = mongo;
        this.events = events;
        this.clock = clock;
        this.keep = keep;
        this.runs = collections.name("taskruns");
        this.app = app;
    }

    /**
     * When Catasonarr starts: the indexes, and what the last run of Catasonarr left open is interrupted.
     *
     * @param ready the app is ready
     */
    @EventListener(ApplicationReadyEvent.class)
    public void started(ApplicationReadyEvent ready) {
        try {
            var index = mongo.indexOps(TaskRun.class);
            index.createIndex(new Index("queuedAt", Sort.Direction.ASC).named("taskruns_ttl").expire(keep));
            index.createIndex(new Index("status", Sort.Direction.ASC).named("taskruns_status"));
            index.createIndex(new Index("task", Sort.Direction.ASC).on("queuedAt", Sort.Direction.DESC)
                    .named("taskruns_task"));
            long left = mongo.updateMulti(Query.query(Criteria.where("status").in(OPEN)),
                    Update.update("status", "interrupted").set("endedAt", clock.instant())
                            .set("message", app.name() + " stopped before it ended"), TaskRun.class).getModifiedCount();
            if (left > 0) {
                LOG.info("{} background runs left open by the last start marked interrupted", left);
            }
        } catch (RuntimeException e) {
            LOG.warn("Task runs not prepared: {}", e.getMessage());
        }
    }

    /**
     * Something asked for, waiting its turn.
     *
     * @param task what
     * @param name its name
     * @param kind its kind
     * @param trigger why
     * @param actor who
     * @param commandId the command's id, or {@code null}
     * @return the run's id
     */
    public String queue(String task, String name, String kind, String trigger, String actor, Integer commandId) {
        TaskRun run = new TaskRun(new ObjectId().toHexString(), task, name, kind, trigger, actor, "queued",
                clock.instant(), null, null, null, null, commandId);
        save(run);
        tell("queued", run);
        return run.id();
    }

    /**
     * Something queued starts.
     *
     * @param id the run
     * @return {@code false} when it was cancelled meanwhile: it must not run
     */
    public boolean start(String id) {
        TaskRun run = find(id);
        if (run == null) {
            return true;
        }
        if (!"queued".equals(run.status())) {
            return false;
        }
        TaskRun started = with(run, "running", clock.instant(), null, null);
        save(started);
        tell("started", started);
        return true;
    }

    /**
     * Something starts at once.
     *
     * @param task what
     * @param name its name
     * @param kind its kind
     * @param trigger why
     * @param actor who
     * @return the run's id
     */
    public String begin(String task, String name, String kind, String trigger, String actor) {
        Instant now = clock.instant();
        TaskRun run = new TaskRun(new ObjectId().toHexString(), task, name, kind, trigger, actor, "running", now,
                now, null, null, null, null);
        save(run);
        tell("started", run);
        return run.id();
    }

    /**
     * Says how far a running run is; forgotten when it ends.
     *
     * @param id the run
     * @param percent 0 to 100
     * @param detail what it does now
     */
    public void progress(String id, int percent, String detail) {
        if (id != null) {
            progress.put(id, new Progress(Math.max(0, Math.min(100, percent)), detail));
        }
    }

    /**
     * How far a run is, when it says.
     *
     * @param id the run
     * @return its progress, or {@code null}
     */
    public Progress progressOf(String id) {
        return id == null ? null : progress.get(id);
    }

    /**
     * Something ended well.
     *
     * @param id the run
     * @param message what it did, or {@code null} when nothing
     */
    public void complete(String id, String message) {
        complete(id, message, clock.instant());
    }

    /**
     * Something ended well some time ago, and is only now known to have ended.
     *
     * @param id the run
     * @param message what it did, or {@code null} when nothing
     * @param endedAt when it ended
     */
    public void complete(String id, String message, Instant endedAt) {
        end(id, "completed", message == null || message.isBlank() ? "Nothing to do" : message, endedAt);
    }

    /**
     * Something failed.
     *
     * @param id the run
     * @param error why
     */
    public void fail(String id, String error) {
        end(id, "failed", error == null ? "Failed" : error, clock.instant());
    }

    /**
     * Something queued will not run.
     *
     * @param id the run
     * @param actor who cancelled it
     * @return {@code false} when it had started already
     */
    public boolean cancel(String id, String actor) {
        TaskRun run = find(id);
        if (run == null || !"queued".equals(run.status())) {
            return false;
        }
        TaskRun cancelled = new TaskRun(run.id(), run.task(), run.name(), run.kind(), run.trigger(), run.actor(),
                "cancelled", run.queuedAt(), null, clock.instant(), null, "Cancelled by " + actor, run.commandId());
        save(cancelled);
        tell("cancelled", cancelled);
        return true;
    }

    /**
     * Runs something now and keeps the run: its message, or its failure, which is thrown again.
     *
     * @param task what
     * @param name its name
     * @param kind its kind
     * @param trigger why
     * @param actor who
     * @param work the work; returns what it did, or {@code null} when nothing
     * @return what it did
     */
    public String run(String task, String name, String kind, String trigger, String actor, Supplier<String> work) {
        return finish(begin(task, name, kind, trigger, actor), work);
    }

    /**
     * Runs something queued before: started, then its message or failure kept.
     *
     * @param id the run, from {@link #queue}
     * @param work the work
     * @return what it did; {@code null} when it was cancelled and did not run
     */
    public String runQueued(String id, Supplier<String> work) {
        if (!start(id)) {
            return null;
        }
        return finish(id, work);
    }

    private String finish(String id, Supplier<String> work) {
        try {
            String message = work.get();
            complete(id, message);
            return message;
        } catch (RuntimeException e) {
            fail(id, String.valueOf(e.getMessage()));
            throw e;
        }
    }

    /**
     * What runs now and what waits, oldest first.
     *
     * @return the runs
     */
    public List<TaskRun> open() {
        return mongo.find(Query.query(Criteria.where("status").in(OPEN))
                .with(Sort.by(Sort.Direction.ASC, "queuedAt")), TaskRun.class);
    }

    /**
     * A task's last run that ended.
     *
     * @param task the task
     * @return the run, or {@code null}
     */
    public TaskRun last(String task) {
        return mongo.findOne(Query.query(Criteria.where("task").is(task).and("status").nin(OPEN))
                .with(Sort.by(Sort.Direction.DESC, "queuedAt")).limit(1), TaskRun.class);
    }

    /**
     * A page of the history.
     *
     * @param page the page, from 1
     * @param pageSize its size
     * @param totalRecords how many runs match
     * @param records the runs, newest first
     */
    public record HistoryPage(int page, int pageSize, long totalRecords, List<TaskRun> records) {
    }

    /**
     * The runs that ended, newest first, of the 7 days kept.
     *
     * @param kind only this kind, or {@code null}
     * @param status only this status, or {@code null}
     * @param task only this task, or {@code null}
     * @param page the page, from 1
     * @param pageSize its size, 1 to 200
     * @return the page
     */
    public HistoryPage history(String kind, String status, String task, int page, int pageSize) {
        int size = Math.max(1, Math.min(pageSize, 200));
        int number = Math.max(1, page);
        List<Criteria> all = new ArrayList<>();
        all.add(status != null && !status.isBlank() ? Criteria.where("status").is(status)
                : Criteria.where("status").nin(OPEN));
        if (kind != null && !kind.isBlank()) {
            all.add(Criteria.where("kind").is(kind));
        }
        if (task != null && !task.isBlank()) {
            all.add(Criteria.where("task").is(task));
        }
        Criteria c = new Criteria().andOperator(all.toArray(new Criteria[0]));
        Query q = Query.query(c);
        long total = mongo.count(q, TaskRun.class);
        q.with(Sort.by(Sort.Direction.DESC, "queuedAt")).skip((long) (number - 1) * size).limit(size);
        return new HistoryPage(number, size, total, mongo.find(q, TaskRun.class));
    }

    /**
     * The tasks seen in the 7 days kept, for the history's filter.
     *
     * @return task → name
     */
    public Map<String, String> names() {
        Map<String, String> names = new TreeMap<>();
        for (Document d : mongo.getCollection(runs).aggregate(List.of(new Document("$group",
                new Document("_id", "$task").append("name", new Document("$last", "$name")))))) {
            names.put(String.valueOf(d.get("_id")), String.valueOf(d.get("name")));
        }
        return names;
    }

    /**
     * A run.
     *
     * @param id its id
     * @return the run, or {@code null}
     */
    public TaskRun find(String id) {
        return mongo.findById(id, TaskRun.class);
    }

    private void end(String id, String status, String message, Instant now) {
        progress.remove(id);
        TaskRun run = find(id);
        if (run == null) {
            return;
        }
        Instant from = run.startedAt() != null ? run.startedAt() : run.queuedAt();
        TaskRun ended = with(run, status, run.startedAt(), now, message);
        ended = new TaskRun(ended.id(), ended.task(), ended.name(), ended.kind(), ended.trigger(), ended.actor(),
                ended.status(), ended.queuedAt(), ended.startedAt(), now, Duration.between(from, now).toMillis(),
                message, ended.commandId());
        save(ended);
        tell(status, ended);
        if ("failed".equals(status)) {
            LOG.warn("{} failed: {}", run.name(), message);
        }
    }

    private static TaskRun with(TaskRun r, String status, Instant startedAt, Instant endedAt, String message) {
        return new TaskRun(r.id(), r.task(), r.name(), r.kind(), r.trigger(), r.actor(), status, r.queuedAt(),
                startedAt, endedAt, r.durationMs(), message != null ? message : r.message(), r.commandId());
    }

    /** Keeping a run must never stop the work: a failure is only logged. */
    private void save(TaskRun run) {
        try {
            mongo.save(run);
        } catch (RuntimeException e) {
            LOG.warn("Task run of {} not kept: {}", run.name(), e.getMessage());
        }
    }

    private void tell(String action, TaskRun run) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("runId", run.id());
        details.put("task", run.task());
        details.put("kind", run.kind());
        details.put("trigger", run.trigger());
        details.put("status", run.status());
        if (run.durationMs() != null) {
            details.put("durationMs", run.durationMs());
        }
        if (run.message() != null) {
            details.put("message", run.message());
        }
        if (run.commandId() != null) {
            details.put("commandId", run.commandId());
        }
        try {
            events.action("task", action, run.name(), run.actor(), details);
        } catch (RuntimeException e) {
            LOG.warn("Task event of {} not sent: {}", run.name(), e.getMessage());
        }
    }
}
