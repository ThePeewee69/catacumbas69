package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catapulsar.config.BackupProperties;
import com.catacumbas69.catapulsar.service.BackupRuns.Run;
import com.catacumbas69.catapulsar.service.BackupRuns.Step;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * What the backup of meloes is doing now, with a percentage (orch.md decision 172): read from the run's
 * {@code progress.json}, which each step of the backup writes (microshift/apps/backup/steps/common.sh): the part
 * running now, the file it writes and its size so far, and the parts already done. Each part weighs as much as it
 * did in the last completed run, with a little for every part, and moves inside by its size against that run's; the
 * first run, with none before, moves part by part. Between Backup now and the first step, the Job starting.
 */
@Service
public class BackupProgress {

    /** The parts that write next to nothing: each weighs {@link #FIXED_WEIGHT}. */
    static final Set<String> FIXED = Set.of("start", "finish");

    private static final Logger LOG = LoggerFactory.getLogger(BackupProgress.class);
    private static final double FIXED_WEIGHT = 0.01;
    private static final double MIN_WEIGHT = 0.01;
    private static final double MOST_OF_A_PART = 0.99;
    private static final int RECENT_RUNS = 3;
    private static final String RUNNING = "running";
    private static final String DONE = "done";

    /**
     * One part of a run.
     *
     * @param name as the results name it, e.g. {@code mongodb}, {@code pvc:media/seerr-config}
     * @param label what the page says
     * @param state {@code done}, {@code running} or {@code waiting}
     * @param status {@code ok} or {@code failed} when its result is known, else empty
     * @param bytes what it wrote, or has written so far
     * @param expected what it wrote in the last completed run; 0 when unknown
     * @param message what its result says
     */
    public record Part(String name, String label, String state, String status, long bytes, long expected,
                       String message) {
    }

    /**
     * What the backup is doing now.
     *
     * @param state {@code idle}, {@code starting} (a Job, no run yet) or {@code running}
     * @param run the run's id, when running
     * @param job the Job
     * @param requestedBy who asked, when running
     * @param started when the run began
     * @param percent how far, 0 to 99 while it runs
     * @param part the part running now
     * @param label what the page says of it
     * @param bytes what it has written so far
     * @param expected what it wrote in the last completed run; 0 when unknown
     * @param since when the part began
     * @param updated when the backup last wrote its progress
     * @param parts every part, in order
     * @param last the newest run when none runs, as its run.json says now
     */
    public record Progress(String state, String run, String job, String requestedBy, Instant started, int percent,
                           String part, String label, long bytes, long expected, Instant since, Instant updated,
                           List<Part> parts, Run last) {
    }

    private final BackupProperties properties;
    private final BackupRuns runs;
    private final BackupJobs jobs;
    private final ObjectMapper json;

    /**
     * Creates the progress.
     *
     * @param properties where the backups are
     * @param runs the runs, for the last completed one
     * @param jobs Kubernetes' Jobs, for a backup that starts
     * @param json JSON
     */
    public BackupProgress(BackupProperties properties, BackupRuns runs, BackupJobs jobs, ObjectMapper json) {
        this.properties = properties;
        this.runs = runs;
        this.jobs = jobs;
        this.json = json;
    }

    /**
     * What the backup is doing now: a run, a Job that starts, or nothing (with the newest run, as it ended).
     *
     * @return the progress
     */
    public Progress now() {
        Path dir = Path.of(properties.dir()).resolve("runs");
        List<Run> recent = recent(dir);
        List<Run> kept = runs.list().runs();
        Run running = recent.stream().map(runs::stale).filter(r -> RUNNING.equals(r.status())).findFirst()
                .orElse(null);
        if (running != null) {
            String id = running.id();
            if (kept.stream().noneMatch(k -> k.id().equals(id))) {
                runs.scan(); // it has just begun: listed now, not at the next minute
            }
            JsonNode progress = read(dir.resolve(running.id()).resolve("progress.json"));
            return running(running, progress, previous(kept, running.id()), running.job());
        }
        Run newest = recent.isEmpty() ? null : runs.stale(recent.get(0));
        if (newest != null && kept.stream().anyMatch(k -> k.id().equals(newest.id())
                && RUNNING.equals(k.status()))) {
            runs.scan(); // it has just ended: listed and audited now, not at the next minute
        }
        String job = activeJob();
        if (job != null && (newest == null || !job.equals(newest.job()))) {
            return new Progress("starting", null, job, null, null, 0, "start", "Waiting for the backup's pod", 0, 0,
                    null, null, List.of(), newest);
        }
        return new Progress("idle", null, null, null, null, 0, null, null, 0, 0, null, null, List.of(), newest);
    }

    /** A run's progress, from its progress.json and the sizes of the last completed run. */
    static Progress running(Run run, JsonNode progress, Map<String, Long> previous, String job) {
        List<String[]> plan = new ArrayList<>();
        for (JsonNode p : progress.path("plan")) {
            plan.add(new String[] {p.path("name").asText(), p.path("label").asText()});
        }
        Map<String, JsonNode> done = new HashMap<>();
        for (JsonNode d : progress.path("done")) {
            done.put(d.path("name").asText(), d);
        }
        String item = progress.path("item").asText("start");
        long bytes = progress.path("bytes").asLong(0);
        List<String> names = plan.stream().map(p -> p[0]).toList();
        int current = names.indexOf(item);
        double[] weights = weights(names, previous);
        List<Part> parts = new ArrayList<>();
        double share = 0;
        for (int i = 0; i < plan.size(); i++) {
            String name = plan.get(i)[0];
            long expected = previous.getOrDefault(name, 0L);
            JsonNode result = done.getOrDefault(name, MissingNode.getInstance());
            String state = current < 0 || i > current ? "waiting" : i == current ? RUNNING : DONE;
            long size = i == current ? bytes : result.path("bytes").asLong(0);
            parts.add(new Part(name, plan.get(i)[1], state, result.path("status").asText(""), size, expected,
                    result.path("message").asText("")));
            if (DONE.equals(state)) {
                share += weights[i];
            } else if (RUNNING.equals(state) && expected > 0) {
                share += weights[i] * Math.min(MOST_OF_A_PART, (double) bytes / expected);
            }
        }
        int percent = (int) Math.max(0, Math.min(99, Math.floor(share * 100)));
        String label = current < 0 ? "Preparing the run" : plan.get(current)[1];
        return new Progress(RUNNING, run.id(), job, run.requestedBy(), run.started(), percent, item, label, bytes,
                previous.getOrDefault(item, 0L), instant(progress.path("since").asText(null)),
                instant(progress.path("updated").asText(null)), parts, null);
    }

    /**
     * Each part's share of the whole: start and finish 1 % each; the others by their size in the last completed run,
     * none below 1 %; equal when no run completed before.
     */
    static double[] weights(List<String> names, Map<String, Long> previous) {
        double[] w = new double[names.size()];
        long total = 0;
        int sized = 0;
        int fixed = 0;
        for (String n : names) {
            if (FIXED.contains(n)) {
                fixed++;
            } else {
                sized++;
                total += previous.getOrDefault(n, 0L);
            }
        }
        double sum = 0;
        for (int i = 0; i < names.size(); i++) {
            String n = names.get(i);
            if (FIXED.contains(n)) {
                w[i] = FIXED_WEIGHT;
            } else {
                w[i] = total > 0 ? Math.max(MIN_WEIGHT, (double) previous.getOrDefault(n, 0L) / total)
                        : 1.0 / sized;
                sum += w[i];
            }
        }
        double rest = sized == 0 ? 0 : 1 - fixed * FIXED_WEIGHT;
        for (int i = 0; i < names.size(); i++) {
            if (!FIXED.contains(names.get(i)) && sum > 0) {
                w[i] = w[i] * rest / sum;
            }
        }
        return w;
    }

    /** What each part wrote in the newest completed run but this one. */
    static Map<String, Long> previous(List<Run> kept, String now) {
        Map<String, Long> sizes = new HashMap<>();
        kept.stream().filter(r -> "completed".equals(r.status()) && !r.id().equals(now)).findFirst()
                .ifPresent(r -> {
                    for (Step s : r.steps()) {
                        sizes.put(s.name(), s.bytes());
                    }
                });
        return sizes;
    }

    /** The newest runs on the NAS, as their run.json says now. */
    private List<Run> recent(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<Run> out = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(dir)) {
            dirs.filter(Files::isDirectory).sorted(Comparator.comparing(Path::getFileName).reversed())
                    .limit(RECENT_RUNS).forEach(d -> {
                        JsonNode n = read(d.resolve("run.json"));
                        if (!n.isMissingNode()) {
                            out.add(BackupRuns.parse(n, d.getFileName().toString()));
                        }
                    });
        } catch (IOException e) {
            LOG.debug("{} not read: {}", dir, e.getMessage());
        }
        return out;
    }

    private JsonNode read(Path file) {
        if (!Files.isRegularFile(file)) {
            return MissingNode.getInstance();
        }
        try {
            return json.readTree(file.toFile());
        } catch (IOException e) {
            // Being written: the next read has it
            return MissingNode.getInstance();
        }
    }

    private String activeJob() {
        try {
            return jobs.active();
        } catch (ResponseStatusException e) {
            return null;
        }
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
