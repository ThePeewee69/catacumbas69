package com.catacumbas69.catarr.tasks;

import com.catacumbas69.catarr.config.CatarrCollections;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * System → Tasks' Dashboard (orch.md decision 153): the runs by hour of the last 24 hours and by day of the 7 days
 * kept, by kind, with the failures; the same without the frequent scheduled tasks (every 10 minutes or more often),
 * which would hide the rest; and each task's runs, failures, mean and longest time. Worked out by MongoDB, in UTC hours
 * and days.
 */
@Service
public class TaskStats {

    /**
     * Runs in a bucket.
     *
     * @param at the hour or day, in UTC: {@code 2026-12-06T11} or {@code 2026-12-06}
     * @param kind the kind
     * @param runs how many
     * @param failed how many failed
     */
    public record Bucket(String at, String kind, long runs, long failed) {
    }

    /**
     * A task's runs in the 7 days kept.
     *
     * @param task the task
     * @param name its name
     * @param kind its kind
     * @param runs how many ended
     * @param failed how many failed
     * @param meanMs their mean time
     * @param maxMs the longest
     */
    public record PerTask(String task, String name, String kind, long runs, long failed, long meanMs, long maxMs) {
    }

    /**
     * The dashboard.
     *
     * @param since24h the start of the hours
     * @param since7d the start of the days
     * @param byHour runs by hour and kind
     * @param byDay runs by day and kind
     * @param byTask each task, most runs first
     * @param frequent the names of the frequent scheduled tasks, left out of the next two
     * @param byHourLessFrequent runs by hour and kind, without the frequent scheduled tasks
     * @param byDayLessFrequent runs by day and kind, without them
     */
    public record Stats(Instant since24h, Instant since7d, List<Bucket> byHour, List<Bucket> byDay,
                        List<PerTask> byTask, List<String> frequent, List<Bucket> byHourLessFrequent,
                        List<Bucket> byDayLessFrequent) {
    }

    /** A scheduled task this often or more is frequent: on the dashboard, it would hide the rest. */
    static final Duration FREQUENT = Duration.ofMinutes(10);

    private final MongoTemplate mongo;
    private final Clock clock;
    private final List<ScheduledJob> frequent;
    private final String runs;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param clock the time
     * @param jobs the scheduled tasks, to know the frequent ones
     * @param collections the collections' names (orch.md decision 180)
     */
    public TaskStats(MongoTemplate mongo, Clock clock, Jobs jobs, CatarrCollections collections) {
        this.mongo = mongo;
        this.clock = clock;
        this.frequent = jobs.all().stream().filter(j -> j.every().compareTo(FREQUENT) <= 0).toList();
        this.runs = collections.name("taskruns");
    }

    /**
     * The dashboard now.
     *
     * @return the figures
     */
    public Stats stats() {
        Instant now = clock.instant();
        Instant day = now.minus(Duration.ofHours(24));
        Instant week = now.minus(Duration.ofDays(7));
        List<String> keys = frequent.stream().map(ScheduledJob::key).toList();
        return new Stats(day, week, buckets(day, "%Y-%m-%dT%H", List.of()), buckets(week, "%Y-%m-%d", List.of()),
                perTask(week), frequent.stream().map(ScheduledJob::name).toList(),
                buckets(day, "%Y-%m-%dT%H", keys), buckets(week, "%Y-%m-%d", keys));
    }

    private static Document failedSum() {
        return new Document("$sum", new Document("$cond", List.of(new Document("$eq", List.of("$status", "failed")),
                1, 0)));
    }

    private List<Bucket> buckets(Instant since, String format, List<String> without) {
        Document match = new Document("queuedAt", new Document("$gte", Date.from(since)));
        if (!without.isEmpty()) {
            match.append("task", new Document("$nin", without));
        }
        List<Document> pipeline = List.of(
                new Document("$match", match),
                new Document("$group", new Document("_id", new Document("at",
                        new Document("$dateToString", new Document("format", format).append("date", "$queuedAt")))
                        .append("kind", "$kind"))
                        .append("runs", new Document("$sum", 1)).append("failed", failedSum())),
                new Document("$sort", new Document("_id.at", 1)));
        List<Bucket> out = new ArrayList<>();
        for (Document d : mongo.getCollection(runs).aggregate(pipeline)) {
            Document id = d.get("_id", Document.class);
            out.add(new Bucket(id.getString("at"), id.getString("kind"), number(d.get("runs")),
                    number(d.get("failed"))));
        }
        return out;
    }

    private List<PerTask> perTask(Instant since) {
        List<Document> pipeline = List.of(
                new Document("$match", new Document("queuedAt", new Document("$gte", Date.from(since)))
                        .append("status", new Document("$nin", TaskTracker.OPEN))),
                new Document("$group", new Document("_id", "$task").append("name", new Document("$last", "$name"))
                        .append("kind", new Document("$last", "$kind")).append("runs", new Document("$sum", 1))
                        .append("failed", failedSum()).append("mean", new Document("$avg", "$durationMs"))
                        .append("max", new Document("$max", "$durationMs"))),
                new Document("$sort", new Document("runs", -1)));
        List<PerTask> out = new ArrayList<>();
        for (Document d : mongo.getCollection(runs).aggregate(pipeline)) {
            out.add(new PerTask(d.getString("_id"), d.getString("name"), d.getString("kind"),
                    number(d.get("runs")), number(d.get("failed")), number(d.get("mean")), number(d.get("max"))));
        }
        return out;
    }

    private static long number(Object o) {
        return o instanceof Number n ? Math.round(n.doubleValue()) : 0;
    }
}
