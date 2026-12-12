package com.catacumbas69.catarr.tasks;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.model.TaskRun;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.NotFoundException;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * Runs Catasonarr's scheduled tasks (orch.md decision 153), as Spring's {@code @Scheduled} did: one at a time, on one
 * thread, each again {@code every} after its run ends. Each run is kept by {@link TaskTracker}. A task can be switched
 * off (kept in {@code catasonarr_config}, document {@code scheduledTasks}: it is skipped, its time still counted) and
 * run now: queued behind the one running, and its next run counted from its end.
 */
@Service
public class ScheduledTasks {

    private static final Logger LOG = LoggerFactory.getLogger(ScheduledTasks.class);
    private static final String DOCUMENT = "scheduledTasks";
    private static final String RECYCLARR = "recyclarr-sync";

    /**
     * A scheduled task, as System → Tasks shows it.
     *
     * @param key its key
     * @param name its name
     * @param description what it does
     * @param everySeconds the time between runs, or 0 for one outside Catasonarr
     * @param schedule its schedule in words, e.g. {@code every minute}
     * @param enabled whether it runs on its own
     * @param running whether it runs now
     * @param next its next run, or {@code null}
     * @param last its last run that ended, or {@code null}
     * @param external whether it runs outside Catasonarr (Recyclarr)
     * @param canSwitch whether it can be switched off here
     */
    public record Scheduled(String key, String name, String description, long everySeconds, String schedule,
                            boolean enabled, boolean running, Instant next, TaskRun last, boolean external,
                            boolean canSwitch) {
    }

    /** A task with its state. */
    private static final class Entry {
        private final ScheduledJob job;
        private volatile boolean running;
        private volatile Instant next;
        private ScheduledFuture<?> future;

        Entry(ScheduledJob job) {
            this.job = job;
        }
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final TaskTracker tracker;
    private final RecyclarrClient recyclarr;
    private final MongoTemplate mongo;
    private final CatarrEvents events;
    private final Clock clock;
    private final String config;
    private final ScheduledExecutorService scheduler;
    private final CatarrApp app;

    /**
     * Creates the scheduler.
     *
     * @param jobs the tasks
     * @param tracker the runs
     * @param recyclarr Recyclarr's schedule, shown with them
     * @param mongo MongoDB, for the tasks switched off
     * @param events events
     * @param clock the time
     * @param collections the collections' names (orch.md decision 180)
     * @param app the application, whose id names the scheduler's thread
     */
    public ScheduledTasks(Jobs jobs, TaskTracker tracker, RecyclarrClient recyclarr,
                          MongoTemplate mongo, CatarrEvents events, Clock clock, CatarrCollections collections,
                          CatarrApp app) {
        jobs.all().forEach(j -> entries.put(j.key(), new Entry(j)));
        this.tracker = tracker;
        this.recyclarr = recyclarr;
        this.mongo = mongo;
        this.events = events;
        this.clock = clock;
        this.config = collections.name("config");
        this.app = app;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, app.id() + "-scheduled");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * When Catasonarr is ready: each task's first run.
     *
     * @param ready the app is ready
     */
    @EventListener(ApplicationReadyEvent.class)
    public void started(ApplicationReadyEvent ready) {
        entries.values().forEach(e -> schedule(e, e.job.firstAfter()));
    }

    /** Stops the thread. */
    @PreDestroy
    public void stop() {
        scheduler.shutdownNow();
    }

    private synchronized void schedule(Entry e, Duration in) {
        if (e.future != null) {
            e.future.cancel(false);
        }
        e.next = clock.instant().plus(in);
        e.future = scheduler.schedule(() -> fire(e, null, "schedule", app.id()), in.toMillis(),
                TimeUnit.MILLISECONDS);
    }

    /** A run: skipped when switched off (unless asked for), kept by the tracker; the next one counted from its end. */
    private void fire(Entry e, String queuedRun, String trigger, String actor) {
        try {
            if (queuedRun == null && !enabled(e.job.key())) {
                return;
            }
            e.running = true;
            if (queuedRun != null) {
                tracker.runQueued(queuedRun, e.job.work());
            } else {
                tracker.run(e.job.key(), e.job.name(), "scheduled", trigger, actor, e.job.work());
            }
        } catch (RuntimeException ex) {
            // Kept as failed by the tracker; tried again at its next time
            LOG.debug("{} failed", e.job.name(), ex);
        } finally {
            e.running = false;
            schedule(e, e.job.every());
        }
    }

    /**
     * Runs a task now: queued behind the one running, if any.
     *
     * @param key the task
     * @param actor who asked
     * @return the run's id
     */
    public String runNow(String key, String actor) {
        if (RECYCLARR.equals(key)) {
            String job = recyclarr.syncNow();
            events.action("task", "runNow", "Recyclarr sync", actor, Map.of("task", key,
                    "recyclarrJob", String.valueOf(job)));
            return job;
        }
        Entry e = entry(key);
        String run = tracker.queue(e.job.key(), e.job.name(), "scheduled", "manual", actor, null);
        synchronized (this) {
            if (e.future != null) {
                e.future.cancel(false);
            }
        }
        scheduler.execute(() -> fire(e, run, "manual", actor));
        return run;
    }

    /**
     * Switches a task on or off.
     *
     * @param key the task
     * @param enabled on or off
     * @param actor who
     */
    public synchronized void enable(String key, boolean enabled, String actor) {
        Entry e = entry(key);
        Set<String> off = disabled();
        if (enabled ? !off.remove(key) : !off.add(key)) {
            return;
        }
        mongo.save(new Document("_id", DOCUMENT).append("disabled", new ArrayList<>(off)), config);
        events.action("task", enabled ? "enabled" : "disabled", e.job.name(), actor, Map.of("task", key));
    }

    /**
     * The tasks, with Recyclarr's sync when it is set.
     *
     * @return the tasks
     */
    public List<Scheduled> list() {
        Set<String> off = disabled();
        List<Scheduled> all = new ArrayList<>();
        for (Entry e : entries.values()) {
            ScheduledJob j = e.job;
            all.add(new Scheduled(j.key(), j.name(), j.description(), j.every().toSeconds(),
                    words(j.every()), !off.contains(j.key()), e.running, e.next, tracker.last(j.key()),
                    false, true));
        }
        if (recyclarr.configured()) {
            RecyclarrClient.Schedule s = recyclarr.schedule();
            all.add(new Scheduled(RECYCLARR, "Recyclarr sync", "Recyclarr (media) syncs recyclarr.yml into "
                    + app.name() + " through /recyclarr; its schedule is in its settings.yml", 0,
                    s == null ? "Recyclarr does not answer" : s.cron() + " (" + s.timeZone() + ")",
                    s != null && s.enabled(), false, s == null ? null : s.next(), tracker.last(RECYCLARR), true,
                    false));
        }
        return all;
    }

    private Entry entry(String key) {
        Entry e = entries.get(key);
        if (e == null) {
            throw new NotFoundException("Scheduled task " + key);
        }
        return e;
    }

    private boolean enabled(String key) {
        return !disabled().contains(key);
    }

    private Set<String> disabled() {
        Document d = mongo.findById(DOCUMENT, Document.class, config);
        Set<String> off = new TreeSet<>();
        if (d != null && d.get("disabled") instanceof List<?> l) {
            l.forEach(k -> off.add(String.valueOf(k)));
        }
        return off;
    }

    /** A schedule in words: {@code every minute}, {@code every 12 hours}, {@code every day}, {@code every 30 s}. */
    static String words(Duration d) {
        long s = d.toSeconds();
        for (Object[] unit : new Object[][] {{86_400L, "day"}, {3_600L, "hour"}, {60L, "minute"}}) {
            long size = (Long) unit[0];
            if (s >= size && s % size == 0) {
                long n = s / size;
                return n == 1 ? "every " + unit[1] : "every " + n + " " + unit[1] + "s";
            }
        }
        return "every " + s + " s";
    }
}
