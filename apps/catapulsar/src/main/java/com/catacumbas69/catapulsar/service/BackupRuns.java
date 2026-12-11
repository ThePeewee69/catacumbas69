package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catapulsar.config.BackupProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * The backups of meloes (orch.md decision 170), as Catapulsar sees them: every minute it reads the NAS folder the
 * backup writes ({@code runs/<id>/run.json}, mounted read-only), keeps each run in {@code catapulsar_backups} and
 * records for the audit each one that ends ({@code backup.completed}, {@code backup.failed}) and each one the
 * retention removes ({@code backup.pruned}), whoever asked for it. A run that says it is running for longer than
 * {@code staleAfter} never ended (its Job stopped) and counts as failed. Backup now makes a Job from the CronJob
 * ({@link BackupJobs}). The newest run's outcome and the last success are metrics, for the alert BackupFailed.
 */
@Service
public class BackupRuns {

    /** Who acts when no one asked: the backup itself. */
    public static final String SELF = "backup";

    static final String COLLECTION = "catapulsar_backups";

    private static final Logger LOG = LoggerFactory.getLogger(BackupRuns.class);
    private static final int LISTED = 60;
    private static final String RUNNING = "running";
    private static final String COMPLETED = "completed";
    private static final String FAILED = "failed";

    /**
     * One step of a run.
     *
     * @param name e.g. {@code mongodb}, {@code pvc:media/seerr-config}
     * @param status {@code ok} or {@code failed}
     * @param file what it wrote in the run's folder, or empty
     * @param bytes its size
     * @param message what it says
     */
    public record Step(String name, String status, String file, long bytes, String message) {
    }

    /**
     * One run of the backup.
     *
     * @param id its folder, its start in UTC ({@code 2026-12-11T04-00-03Z})
     * @param job the Job that made it
     * @param trigger {@code schedule} or {@code manual}
     * @param requestedBy who asked: {@code schedule}, a user, {@code argocd} or {@code script:…}
     * @param started when it began
     * @param ended when it ended, or {@code null}
     * @param status {@code running}, {@code completed} or {@code failed}
     * @param bytes its size on the NAS
     * @param steps each step
     * @param onDisk whether it is still on the NAS (the retention removes it)
     */
    public record Run(String id, String job, String trigger, String requestedBy, Instant started, Instant ended,
                      String status, long bytes, List<Step> steps, boolean onDisk) {
    }

    /**
     * What the view shows.
     *
     * @param available whether the NAS folder is here
     * @param runs the newest runs first
     */
    public record Listing(boolean available, List<Run> runs) {
    }

    private final BackupProperties properties;
    private final BackupJobs jobs;
    private final AuditService audit;
    private final MongoTemplate mongo;
    private final ObjectMapper json;
    private final Clock clock;
    private final AtomicLong lastSuccess = new AtomicLong();
    private final AtomicLong lastFailed = new AtomicLong();

    /**
     * Creates the service.
     *
     * @param properties where the backups are
     * @param jobs makes a Job from the CronJob
     * @param audit the audit
     * @param mongo where the runs are kept
     * @param json JSON
     * @param clock the time
     * @param registry the metrics
     */
    public BackupRuns(BackupProperties properties, BackupJobs jobs, AuditService audit, MongoTemplate mongo,
                      ObjectMapper json, Clock clock, MeterRegistry registry) {
        this.properties = properties;
        this.jobs = jobs;
        this.audit = audit;
        this.mongo = mongo;
        this.json = json;
        this.clock = clock;
        Gauge.builder("catapulsar.backup.last.success", lastSuccess, AtomicLong::get)
                .description("When the newest completed backup of meloes ended, in seconds since 1970; 0 when none")
                .baseUnit("seconds").register(registry);
        Gauge.builder("catapulsar.backup.last.failed", lastFailed, AtomicLong::get)
                .description("1 when the newest backup of meloes that ended failed").register(registry);
    }

    /** Every minute, half a minute after the start: {@link #scan()}. */
    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "PT1M")
    public void everyMinute() {
        try {
            scan();
        } catch (RuntimeException e) {
            LOG.warn("Backups not read: {}", e.getMessage());
        }
    }

    /**
     * Reads the NAS folder: keeps every run, records for the audit those that ended or went, and updates the
     * metrics. Without the folder, nothing. One at a time: every minute, and when the progress sees a run end
     * ({@link BackupProgress}), so an end is never recorded twice.
     */
    public synchronized void scan() {
        Path runs = runsDir();
        if (!Files.isDirectory(runs)) {
            return;
        }
        List<Run> onDisk = readAll(runs);
        Map<String, Document> kept = new LinkedHashMap<>();
        for (Document d : mongo.findAll(Document.class, COLLECTION)) {
            kept.put(d.getString("_id"), d);
        }
        Set<String> seen = new HashSet<>();
        for (Run run : onDisk) {
            seen.add(run.id());
            Run now = stale(run);
            Document before = kept.get(run.id());
            String audited = before == null ? null : before.getString("audited");
            boolean ended = COMPLETED.equals(now.status()) || FAILED.equals(now.status());
            if (ended && !now.status().equals(audited)) {
                recordEnd(now);
                audited = now.status();
            }
            mongo.save(document(now, audited), COLLECTION);
        }
        for (Document d : kept.values()) {
            if (!seen.contains(d.getString("_id")) && !Boolean.FALSE.equals(d.getBoolean("onDisk"))) {
                d.put("onDisk", false);
                mongo.save(d, COLLECTION);
                audit.record(SELF, AuditAction.BACKUP_PRUNED, d.getString("_id"), Map.of("reason", "retention"));
            }
        }
        metrics(onDisk.stream().map(this::stale).toList());
    }

    /**
     * The runs, newest first: those kept in MongoDB, or, without MongoDB, those on the NAS.
     *
     * @return whether the NAS folder is here, and the runs
     */
    public Listing list() {
        boolean available = Files.isDirectory(runsDir());
        try {
            Query q = new Query().with(Sort.by(Sort.Direction.DESC, "_id")).limit(LISTED);
            return new Listing(available, mongo.find(q, Document.class, COLLECTION).stream().map(BackupRuns::run)
                    .toList());
        } catch (RuntimeException e) {
            LOG.warn("Backups not read from MongoDB, from the NAS instead: {}", e.getMessage());
            return new Listing(available, available ? readAll(runsDir()).stream().map(this::stale).limit(LISTED)
                    .toList() : List.of());
        }
    }

    /**
     * Backup now: a Job made from the CronJob, recorded for the audit ({@code backup.requested}).
     *
     * @param user who asked
     * @return the Job's name
     */
    public String requestNow(String user) {
        String job = jobs.create(user);
        audit.record(user, AuditAction.REQUEST_BACKUP, job, Map.of("job", job));
        LOG.info("Backup {} asked for by {}", job, user);
        return job;
    }

    private Path runsDir() {
        return Path.of(properties.dir()).resolve("runs");
    }

    private List<Run> readAll(Path runs) {
        List<Run> out = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(runs)) {
            dirs.filter(Files::isDirectory).forEach(dir -> {
                Path file = dir.resolve("run.json");
                if (Files.isRegularFile(file)) {
                    try {
                        out.add(parse(json.readTree(file.toFile()), dir.getFileName().toString()));
                    } catch (IOException | RuntimeException e) {
                        LOG.debug("{} not read: {}", file, e.getMessage());
                    }
                }
            });
        } catch (IOException e) {
            LOG.warn("{} not read: {}", runs, e.getMessage());
        }
        out.sort(Comparator.comparing(Run::id).reversed());
        return out;
    }

    /** A run from its run.json. */
    static Run parse(JsonNode n, String folder) {
        List<Step> steps = new ArrayList<>();
        for (JsonNode s : n.path("steps")) {
            steps.add(new Step(s.path("name").asText(), s.path("status").asText(), s.path("file").asText(""),
                    s.path("bytes").asLong(0), s.path("message").asText("")));
        }
        return new Run(n.path("id").asText(folder), n.path("job").asText(""), n.path("trigger").asText("schedule"),
                n.path("requestedBy").asText(SELF), instant(n.path("started").asText(null)),
                instant(n.path("ended").asText(null)), n.path("status").asText(RUNNING), n.path("bytes").asLong(0),
                steps, true);
    }

    /** A run running for too long never ended: its Job stopped before writing the end. */
    Run stale(Run r) {
        Duration limit = properties.staleAfter() == null ? Duration.ofHours(3) : properties.staleAfter();
        if (RUNNING.equals(r.status()) && r.started() != null && r.started().plus(limit).isBefore(clock.instant())) {
            List<Step> steps = new ArrayList<>(r.steps());
            steps.add(new Step("end", FAILED, "", 0, "No end: the backup's Job stopped before it ended"));
            return new Run(r.id(), r.job(), r.trigger(), r.requestedBy(), r.started(), null, FAILED, r.bytes(),
                    steps, r.onDisk());
        }
        return r;
    }

    private void recordEnd(Run r) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("trigger", r.trigger());
        details.put("requestedBy", r.requestedBy());
        details.put("job", r.job());
        details.put("bytes", r.bytes());
        if (r.started() != null && r.ended() != null) {
            details.put("seconds", Duration.between(r.started(), r.ended()).toSeconds());
        }
        List<String> failed = r.steps().stream().filter(s -> !"ok".equals(s.status()))
                .map(s -> s.name() + (s.message().isBlank() ? "" : ": " + s.message())).toList();
        if (!failed.isEmpty()) {
            details.put("failedSteps", failed);
        }
        String actor = "manual".equals(r.trigger()) ? r.requestedBy() : SELF;
        audit.record(actor, COMPLETED.equals(r.status()) ? AuditAction.BACKUP_COMPLETED : AuditAction.BACKUP_FAILED,
                r.id(), details);
        if (FAILED.equals(r.status())) {
            LOG.warn("Backup {} failed: {}", r.id(), failed);
        } else {
            LOG.info("Backup {} completed ({} bytes)", r.id(), r.bytes());
        }
    }

    /** The newest run that ended: failed or not; and when the newest completed one ended. */
    private void metrics(List<Run> runs) {
        runs.stream().filter(r -> !RUNNING.equals(r.status())).findFirst()
                .ifPresent(r -> lastFailed.set(FAILED.equals(r.status()) ? 1 : 0));
        runs.stream().filter(r -> COMPLETED.equals(r.status()) && r.ended() != null).findFirst()
                .ifPresent(r -> lastSuccess.set(r.ended().getEpochSecond()));
    }

    private static Document document(Run r, String audited) {
        Document d = new Document("_id", r.id());
        d.put("job", r.job());
        d.put("trigger", r.trigger());
        d.put("requestedBy", r.requestedBy());
        d.put("started", r.started() == null ? null : Date.from(r.started()));
        d.put("ended", r.ended() == null ? null : Date.from(r.ended()));
        d.put("status", r.status());
        d.put("bytes", r.bytes());
        d.put("steps", r.steps().stream().map(s -> new Document("name", s.name()).append("status", s.status())
                .append("file", s.file()).append("bytes", s.bytes()).append("message", s.message())).toList());
        d.put("onDisk", r.onDisk());
        d.put("audited", audited);
        return d;
    }

    private static Run run(Document d) {
        List<Step> steps = new ArrayList<>();
        Object raw = d.get("steps");
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Document s) {
                    steps.add(new Step(s.getString("name"), s.getString("status"), s.getString("file"),
                            s.get("bytes") instanceof Number n ? n.longValue() : 0, s.getString("message")));
                }
            }
        }
        return new Run(d.getString("_id"), d.getString("job"), d.getString("trigger"), d.getString("requestedBy"),
                d.getDate("started") == null ? null : d.getDate("started").toInstant(),
                d.getDate("ended") == null ? null : d.getDate("ended").toInstant(), d.getString("status"),
                d.get("bytes") instanceof Number n ? n.longValue() : 0, steps,
                !Boolean.FALSE.equals(d.getBoolean("onDisk")));
    }

    private static Instant instant(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
