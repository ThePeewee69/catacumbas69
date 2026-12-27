package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.config.UpdatedAtConfig;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catarr.tasks.TaskTracker;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoCursor;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.Updates;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.bson.Document;
import org.bson.json.JsonMode;
import org.bson.json.JsonParseException;
import org.bson.json.JsonWriterSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Catasonarr's own backups (orch.md decision 171): its settings, its library and its history, as one file per backup
 * in the NAS folder {@code /volume1/Backups/meloes/catasonarr} (mounted at {@code catasonarr.backups.dir}): a
 * gzipped JSON line per document, MongoDB's extended JSON so every type comes back as it was, after a first line that
 * says what the file is. Made by the backup of meloes every day (decision 170), by Backup now, and before every load.
 * The newest 20 and the first of each of the last 6 months are kept.
 *
 * <p>Loading one (from the folder or a file from the computer) merges: a record changed after the backup was made
 * ({@code updatedAt}, {@link UpdatedAtConfig}) stays as it is, the others become the backup's, those only in the backup
 * are created, and nothing is deleted; loading it again changes nothing more. Forcing makes every collection exactly
 * the backup's, deleting what it does not have. The ids' counters only grow, so no new record takes an old id. Every
 * backup, load and removal is an event for the audit, with what it did.
 *
 * <p>While one is made (decision 172) it says how far it is: each collection weighs as many records as it has, and
 * moves as they are written; the page shows it, and so does the badge of what runs, as a background task
 * ({@code backup}). One is made at a time: another waits for it. A load says how far it is too, a background run
 * ({@code backup-load}): reading and checking the file, the backup of how things are, then the records, each phase
 * weighing as long as it took in the last load, and inside by the file read, that backup's progress and the records
 * loaded, with what each collection has had created, updated, kept, left and deleted so far.
 */
@Service
public class CatasonarrBackups {

    /** The ids' counters (catarr's {@code Sequences}, with Catasonarr's prefix). */
    static final String SEQUENCES = "catasonarr_sequences";

    /**
     * What is backed up, in this order: the settings, the library, the history. Not the queue of commands, the
     * releases held, the indexers' health, the tasks' runs, TRaSH Guides' copy, IMDb's files, OMDb's answers
     * (orch.md decision 200) nor Tautulli's viewings (decision 217): they come again by themselves.
     */
    static final List<String> COLLECTIONS = List.of(
            "catasonarr_config", "catasonarr_qualitydefinitions", "catasonarr_customformats",
            "catasonarr_qualityprofiles", "catasonarr_profilelimits", "catasonarr_delayprofiles",
            "catasonarr_releaseprofiles", "catasonarr_tags", "catasonarr_rootfolders",
            "catasonarr_remotepathmappings", "catasonarr_indexers", "catasonarr_jackett", "catasonarr_downloadclients",
            "catasonarr_plex", "catasonarr_calendar", "catasonarr_notices", "catasonarr_omdb",
            "catasonarr_tautulli", "catasonarr_space",
            "catasonarr_imdbseries", "catasonarr_ignoredfiles", "catasonarr_nameformats", "catasonarr_seriesformats",
            "catasonarr_series", "catasonarr_episodes", "catasonarr_episodefiles",
            "catasonarr_history", "catasonarr_blocklist", "catasonarr_torrents",
            SEQUENCES);

    /** The first line's key: a file without it is not a Catasonarr backup. */
    static final String MARK = "catasonarrBackup";

    private static final Logger LOG = LoggerFactory.getLogger(CatasonarrBackups.class);
    private static final Pattern NAME = Pattern.compile("catasonarr-\\d{4}-\\d{2}-\\d{2}T\\d{2}-\\d{2}-\\d{2}Z"
            + "(-\\d+)?\\.ndjson\\.gz");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH-mm-ss'Z'")
            .withZone(ZoneOffset.UTC);
    private static final JsonWriterSettings EXTENDED = JsonWriterSettings.builder().outputMode(JsonMode.EXTENDED)
            .build();
    private static final int NEWEST = 20;
    private static final int MONTHS = 6;
    /** How often, in records, the progress is said again. */
    private static final int EVERY = 500;
    /** The part of the percentage counting the records, and writing them; the rest is checking and the retention. */
    private static final int COUNTING = 1;
    private static final int WRITING = 97;
    /** Where how long each phase of the last load took is kept, to weigh them in the next one (decision 174). */
    static final String LOAD_TIMES = "catasonarr_loadtimes";
    /** A load's phases, in order. */
    static final List<String> PHASES = List.of("check", "safety", "apply");
    private static final List<String> PHASE_LABELS = List.of("Reading and checking the file",
            "A backup of how things are", "Loading the records");
    private static final int CHECK = 0;
    private static final int SAFETY = 1;
    private static final int APPLY = 2;
    /** How often, in records or lines, a load says how far it is. */
    private static final int LOAD_EVERY = 200;

    /**
     * One backup in the folder.
     *
     * @param name its file
     * @param createdAt when it was made
     * @param bytes its size
     * @param reason why: {@code daily}, {@code by hand}, {@code before loading …}
     * @param by who made it
     * @param counts documents per collection
     */
    public record Backup(String name, Instant createdAt, long bytes, String reason, String by,
                        Map<String, Integer> counts) {
    }

    /**
     * What a load did to one collection.
     *
     * @param created only in the backup, made
     * @param updated older here, now the backup's
     * @param kept changed here after the backup, left as they are
     * @param unchanged the same in both
     * @param deleted not in the backup, deleted (forcing only)
     */
    public record Counts(int created, int updated, int kept, int unchanged, int deleted) {
    }

    /**
     * What a load did.
     *
     * @param backup the backup loaded
     * @param createdAt when it was made
     * @param force whether it was forced
     * @param safety the backup made just before, to go back to
     * @param collections per collection
     * @param total all together
     */
    public record Outcome(String backup, Instant createdAt, boolean force, String safety,
                         Map<String, Counts> collections, Counts total) {
    }

    /**
     * One collection of a backup being made.
     *
     * @param collection its name
     * @param label as the page names it, e.g. {@code episodes}
     * @param records how many it had when the backup began
     * @param written how many are written
     * @param state {@code waiting}, {@code writing} or {@code done}
     */
    public record Part(String collection, String label, long records, long written, String state) {
    }

    /**
     * A backup being made.
     *
     * @param run its run in System → Tasks
     * @param reason why
     * @param by who asked
     * @param startedAt when it began
     * @param percent how far, 0 to 99
     * @param now what it does, e.g. {@code episodes: 12 340 of 20 000 records}
     * @param written the records written
     * @param records the records to write
     * @param parts each collection
     */
    public record Making(String run, String reason, String by, Instant startedAt, int percent, String now,
                         long written, long records, List<Part> parts) {
    }

    private final MongoTemplate mongo;
    private final CatarrEvents events;
    private final ApplicationEventPublisher local;
    private final TaskTracker tasks;
    private final Clock clock;
    private final Path dir;
    private final ReentrantLock loading = new ReentrantLock();
    private final ReentrantLock making = new ReentrantLock();
    private final AtomicReference<Making> current = new AtomicReference<>();
    private final AtomicReference<LoadRun> load = new AtomicReference<>();

    /**
     * One collection of a backup being loaded (decision 174).
     *
     * @param collection its name
     * @param label as the page names it
     * @param records its records in the backup
     * @param done those loaded so far
     * @param created only in the backup, made
     * @param updated older here, now the backup's
     * @param kept changed here after the backup, left
     * @param unchanged the same
     * @param deleted not in the backup, deleted (forcing)
     * @param state {@code waiting}, {@code loading} or {@code done}
     */
    public record LoadPart(String collection, String label, long records, long done, int created, int updated,
                           int kept, int unchanged, int deleted, String state) {
    }

    /**
     * A phase of a load.
     *
     * @param name {@code check}, {@code safety} or {@code apply}
     * @param label what the page says
     * @param state {@code waiting}, {@code running}, {@code done} or {@code skipped} (no backup without the folder)
     * @param weight its share of the percentage, from how long it took in the last load
     */
    public record LoadPhase(String name, String label, String state, double weight) {
    }

    /**
     * A backup being loaded.
     *
     * @param run its run in System → Tasks
     * @param source the backup, or the file's name
     * @param force whether it is forced
     * @param by who asked
     * @param startedAt when it began
     * @param percent how far, 0 to 99
     * @param phase the phase running
     * @param now what it does, e.g. {@code episodes: 12,340 of 31,200 records}
     * @param phases every phase
     * @param parts each collection, once the file is checked
     */
    public record Loading(String run, String source, boolean force, String by, Instant startedAt, int percent,
                          String phase, String now, List<LoadPhase> phases, List<LoadPart> parts) {
    }
    /** What each file holds, read once: a backup never changes after it is made. */
    private final Map<String, Backup> described = new ConcurrentHashMap<>();

    /**
     * Creates the backups.
     *
     * @param mongo Catasonarr's MongoDB
     * @param events the events, for the audit
     * @param local Spring's events, so what is kept in memory is made again after a load
     * @param tasks the background runs, where a backup being made shows with its progress
     * @param clock the time
     * @param dir the folder, {@code catasonarr.backups.dir}
     */
    public CatasonarrBackups(MongoTemplate mongo, CatarrEvents events, ApplicationEventPublisher local,
                             TaskTracker tasks, Clock clock, @Value("${catasonarr.backups.dir:/backups}") String dir) {
        this.mongo = mongo;
        this.events = events;
        this.local = local;
        this.tasks = tasks;
        this.clock = clock;
        this.dir = Path.of(dir);
    }

    /**
     * Whether the folder is here.
     *
     * @return whether backups can be made and listed
     */
    public boolean available() {
        return Files.isDirectory(dir) && Files.isWritable(dir);
    }

    /**
     * The backups in the folder, newest first.
     *
     * @return each one, from its first line
     */
    public List<Backup> list() {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<Backup> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> NAME.matcher(p.getFileName().toString()).matches()).forEach(p -> {
                try {
                    out.add(described.computeIfAbsent(p.getFileName().toString(), n -> describe(p)));
                } catch (RuntimeException e) {
                    LOG.debug("{} not read: {}", p, e.getMessage());
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        out.sort(Comparator.comparing(Backup::name).reversed());
        return out;
    }

    /**
     * The backup being made now, with how far it is.
     *
     * @return it, or {@code null} when none is
     */
    public Making making() {
        return current.get();
    }

    /**
     * Makes a backup now, then applies the retention; after the one being made, if one is. It is a background run
     * ({@code backup}) while it is made.
     *
     * @param reason why
     * @param trigger {@code manual}, or {@code event} before a load
     * @param actor who asked
     * @return the backup
     */
    public Backup create(String reason, String trigger, String actor) {
        if (!available()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The backups' folder is not here (" + dir + ")");
        }
        making.lock();
        try {
            String run = tasks.begin("backup", "Backup", "internal", trigger, actor);
            try {
                Backup made = write(reason, actor, run);
                tasks.complete(run, made.name() + ": " + made.counts().values().stream().mapToInt(Integer::intValue)
                        .sum() + " records, " + made.bytes() + " bytes");
                return made;
            } catch (RuntimeException e) {
                tasks.fail(run, String.valueOf(e.getMessage()));
                throw e;
            }
        } finally {
            current.set(null);
            making.unlock();
        }
    }

    private Backup write(String reason, String actor, String run) {
        Instant now = clock.instant();
        String name = freeName(now);
        Path target = dir.resolve(name);
        Path part = dir.resolve(name + ".part");
        List<Part> parts = new ArrayList<>();
        for (String c : COLLECTIONS) {
            parts.add(new Part(c, label(c), collection(c).estimatedDocumentCount(), 0, "waiting"));
        }
        long records = parts.stream().mapToLong(Part::records).sum();
        Making base = new Making(run, reason, actor, now, COUNTING, "Counting the records", 0, records, parts);
        say(base);
        Map<String, Integer> counts = new LinkedHashMap<>();
        try (Writer out = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(part)),
                StandardCharsets.UTF_8))) {
            Document head = new Document(MARK, 1).append("createdAt", Date.from(now)).append("reason", reason)
                    .append("by", actor).append("collections", COLLECTIONS);
            out.write(head.toJson(EXTENDED));
            out.write('\n');
            long written = 0;
            for (int i = 0; i < COLLECTIONS.size(); i++) {
                String c = COLLECTIONS.get(i);
                int n = 0;
                parts.set(i, withPart(parts.get(i), 0, "writing"));
                say(progress(base, parts, written));
                try (MongoCursor<Document> docs = collection(c).find().iterator()) {
                    while (docs.hasNext()) {
                        out.write(new Document("c", c).append("d", docs.next()).toJson(EXTENDED));
                        out.write('\n');
                        n++;
                        if (n % EVERY == 0) {
                            parts.set(i, withPart(parts.get(i), n, "writing"));
                            say(progress(base, parts, written + n));
                        }
                    }
                }
                written += n;
                parts.set(i, withPart(parts.get(i), n, "done"));
                counts.put(c, n);
            }
            // The counts at the end too, so a file cut short is seen when it is read
            out.write(new Document("end", counts).toJson(EXTENDED));
            out.write('\n');
            say(new Making(run, reason, actor, now, COUNTING + WRITING, "Checking the file and the retention", written,
                    records, List.copyOf(parts)));
        } catch (IOException e) {
            deleteQuietly(part);
            throw new UncheckedIOException("Backup not written: " + e.getMessage(), e);
        }
        try {
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            deleteQuietly(part);
            throw new UncheckedIOException("Backup not written: " + e.getMessage(), e);
        }
        long bytes = size(target);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        details.put("bytes", bytes);
        details.put("documents", counts.values().stream().mapToInt(Integer::intValue).sum());
        details.put("counts", counts);
        events.action("backup", "created", name, actor, details);
        LOG.info("Backup {} made ({}, {} bytes)", name, reason, bytes);
        prune();
        return new Backup(name, now, bytes, reason, actor, counts);
    }

    /**
     * How far a backup is: counting 1 %, then the records written against those counted (each collection weighs
     * its records), up to 98 %; never 100 % before it ends. The count is MongoDB's estimate, so the written may pass
     * it.
     */
    static Making progress(Making base, List<Part> parts, long written) {
        double share = base.records() > 0 ? Math.min(1.0, (double) written / base.records()) : 0;
        int percent = Math.min(COUNTING + WRITING, COUNTING + (int) Math.floor(WRITING * share));
        Part now = parts.stream().filter(p -> "writing".equals(p.state())).findFirst().orElse(null);
        String what = now == null ? "Writing"
                : String.format("%s: %,d of %,d records", now.label(), now.written(), now.records());
        return new Making(base.run(), base.reason(), base.by(), base.startedAt(), percent, what, written,
                base.records(), List.copyOf(parts));
    }

    private void say(Making m) {
        current.set(m);
        tasks.progress(m.run(), m.percent(), m.now());
        LoadRun run = load.get();
        if (run != null && run.phase() == SAFETY) {
            run.fraction(m.percent() / 100.0, "Backup of how things are: " + m.now());
            publish(run);
        }
    }

    private static Part withPart(Part p, long written, String state) {
        return new Part(p.collection(), p.label(), p.records(), written, state);
    }

    /** A collection as the page names it: {@code catasonarr_episodes} → {@code episodes}. */
    static String label(String collection) {
        return collection.startsWith("catasonarr_") ? collection.substring("catasonarr_".length()) : collection;
    }

    /**
     * The file of a backup in the folder.
     *
     * @param name its name
     * @return its path
     * @throws NotFoundException when there is none
     */
    public Path file(String name) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new NotFoundException("No backup " + name);
        }
        Path p = dir.resolve(name);
        if (!Files.isRegularFile(p)) {
            throw new NotFoundException("No backup " + name);
        }
        return p;
    }

    /**
     * Loads a backup of the folder.
     *
     * @param name its name
     * @param force exactly as the backup, deleting what it does not have
     * @param actor who asked
     * @return what it did
     */
    public Outcome load(String name, boolean force, String actor) {
        Path p = file(name);
        try (InputStream in = Files.newInputStream(p)) {
            return load(in, name, force, actor);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loads a backup, from the folder or a file from the computer. A backup of how things are is made first.
     *
     * @param gzipped the file, as made by {@link #create}
     * @param source its name, for the audit
     * @param force exactly as the backup, deleting what it does not have
     * @param actor who asked
     * @return what it did
     */
    public Outcome load(InputStream gzipped, String source, boolean force, String actor) {
        if (!loading.tryLock()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A backup is being loaded; try again when it ends");
        }
        String task = null;
        try {
            task = tasks.begin("backup-load", "Load a backup", "internal", "manual", actor);
            boolean safe = available();
            LoadRun run = new LoadRun(task, source, force, actor, clock.instant(), loadWeights(safe), safe);
            load.set(run);
            Path copy = Files.createTempFile("catasonarr-load", ".ndjson.gz");
            try {
                long[] took = new long[PHASES.size()];
                Instant from = clock.instant();
                run.phase(CHECK, "Reading the file");
                publish(run);
                Files.copy(gzipped, copy, StandardCopyOption.REPLACE_EXISTING);
                Checked checked = check(copy, run);
                took[CHECK] = Duration.between(from, clock.instant()).toMillis();
                from = clock.instant();
                String safety = null;
                if (safe) {
                    run.phase(SAFETY, "Starting");
                    publish(run);
                    safety = create("before loading " + source, "event", actor).name();
                }
                took[SAFETY] = Duration.between(from, clock.instant()).toMillis();
                from = clock.instant();
                run.plan(checked.counts());
                run.phase(APPLY, "Loading the records");
                publish(run);
                Outcome outcome = apply(copy, source, checked.createdAt(), force, safety, run);
                took[APPLY] = Duration.between(from, clock.instant()).toMillis();
                keepLoadTimes(took, safe);
                told(outcome, actor);
                Counts t = outcome.total();
                tasks.complete(task, String.format("%s: %d created, %d updated, %d kept, %d the same, %d deleted",
                        source, t.created(), t.updated(), t.kept(), t.unchanged(), t.deleted()));
                return outcome;
            } finally {
                deleteQuietly(copy);
            }
        } catch (IOException e) {
            UncheckedIOException failed = new UncheckedIOException(e);
            failTask(task, failed);
            throw failed;
        } catch (RuntimeException e) {
            failTask(task, e);
            throw e;
        } finally {
            load.set(null);
            loading.unlock();
        }
    }

    /**
     * The backup being loaded now, with how far it is.
     *
     * @return it, or {@code null} when none is
     */
    public Loading loadingNow() {
        LoadRun run = load.get();
        return run == null ? null : run.snapshot();
    }

    private void failTask(String task, RuntimeException e) {
        if (task != null) {
            tasks.fail(task, String.valueOf(e.getMessage()));
        }
    }

    private void publish(LoadRun run) {
        tasks.progress(run.task, run.percent(), run.now());
    }

    /**
     * Each phase's share: as long as it took in the last load; equal the first time, or when one was not timed; the
     * backup of how things are counts nothing when there is no folder to make it in.
     */
    double[] loadWeights(boolean safe) {
        double[] took = new double[PHASES.size()];
        try {
            Document last = collection(LOAD_TIMES).find(Filters.eq("_id", "last")).first();
            for (int i = 0; last != null && i < took.length; i++) {
                took[i] = last.get(PHASES.get(i)) instanceof Number n ? n.doubleValue() : 0;
            }
        } catch (RuntimeException e) {
            LOG.debug("The last load's times not read: {}", e.getMessage());
        }
        return weights(took, safe);
    }

    /** The shares from the times taken: equal when one is missing; without the backup, it counts nothing. */
    static double[] weights(double[] took, boolean safe) {
        double[] w = new double[took.length];
        boolean timed = true;
        for (int i = 0; i < took.length; i++) {
            if ((safe || i != SAFETY) && took[i] <= 0) {
                timed = false;
            }
        }
        double sum = 0;
        for (int i = 0; i < took.length; i++) {
            w[i] = !safe && i == SAFETY ? 0 : timed ? took[i] : 1;
            sum += w[i];
        }
        for (int i = 0; i < w.length; i++) {
            w[i] = w[i] / sum;
        }
        return w;
    }

    private void keepLoadTimes(long[] took, boolean safe) {
        if (!safe) {
            return; // without the backup the times say nothing of a load with one
        }
        Document times = new Document("_id", "last");
        for (int i = 0; i < took.length; i++) {
            times.append(PHASES.get(i), took[i]);
        }
        try {
            collection(LOAD_TIMES).replaceOne(Filters.eq("_id", "last"), times, new ReplaceOptions().upsert(true));
        } catch (RuntimeException e) {
            LOG.debug("The load's times not kept: {}", e.getMessage());
        }
    }

    /** What the check read: when the backup was made, and the records of each collection. */
    record Checked(Instant createdAt, Map<String, Integer> counts) {
    }

    /** Reads the file through once: a Catasonarr backup, whole; when it was made and its counts. */
    private Checked check(Path file, LoadRun run) {
        Instant createdAt = null;
        Document end = null;
        long size = Math.max(1, size(file));
        long[] read = new long[1];
        try (BufferedReader in = reader(file, read)) {
            String first = in.readLine();
            Document head = first == null ? null : Document.parse(first);
            if (head == null || !head.containsKey(MARK) || !(head.get("createdAt") instanceof Date d)) {
                throw new BadRequestException("file", "Not a Catasonarr backup");
            }
            createdAt = d.toInstant();
            String line;
            long lines = 0;
            while ((line = in.readLine()) != null) {
                if (!line.isBlank()) {
                    Document doc = Document.parse(line);
                    end = doc.get("end") instanceof Document counts ? counts : null;
                }
                if (++lines % (LOAD_EVERY * 5) == 0) {
                    run.fraction((double) read[0] / size, String.format("Checking the file: %.1f of %.1f MB",
                            read[0] / 1e6, size / 1e6));
                    publish(run);
                }
            }
        } catch (IOException | JsonParseException e) {
            throw new BadRequestException("file", "Not a Catasonarr backup, or cut short: " + e.getMessage());
        }
        if (end == null) {
            throw new BadRequestException("file", "The backup is cut short: its end is missing");
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String c : COLLECTIONS) {
            if (end.get(c) instanceof Number n) {
                counts.put(c, n.intValue());
            }
        }
        return new Checked(createdAt, counts);
    }

    private Outcome apply(Path file, String source, Instant createdAt, boolean force, String safety, LoadRun run) {
        Map<String, int[]> counts = new LinkedHashMap<>();
        Map<String, Set<Object>> ids = new HashMap<>();
        try (BufferedReader in = reader(file)) {
            in.readLine();
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                Document entry = Document.parse(line);
                String c = entry.getString("c");
                Document d = entry.get("d", Document.class);
                if (c == null || d == null || !COLLECTIONS.contains(c)) {
                    continue;
                }
                ids.computeIfAbsent(c, k -> new HashSet<>()).add(d.get("_id"));
                int[] n = counts.computeIfAbsent(c, k -> new int[5]);
                int what = SEQUENCES.equals(c) ? counter(d, force) : merge(c, d, createdAt, force);
                n[what]++;
                if (run.counted(c, what) % LOAD_EVERY == 0) {
                    publish(run);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (force) {
            for (String c : COLLECTIONS) {
                Set<Object> keep = ids.getOrDefault(c, Set.of());
                long deleted = collection(c).deleteMany(Filters.nin("_id", keep)).getDeletedCount();
                counts.computeIfAbsent(c, k -> new int[5])[4] += (int) deleted;
                run.deleted(c, deleted);
            }
        }
        Map<String, Counts> per = new LinkedHashMap<>();
        int[] total = new int[5];
        counts.forEach((c, n) -> {
            per.put(c, new Counts(n[0], n[1], n[2], n[3], n[4]));
            for (int i = 0; i < 5; i++) {
                total[i] += n[i];
            }
        });
        return new Outcome(source, createdAt, force, safety, per,
                new Counts(total[0], total[1], total[2], total[3], total[4]));
    }

    /**
     * One document: 0 created, 1 updated, 2 kept, 3 unchanged. Without forcing, one changed here after the backup
     * stays; forced, it becomes the backup's too.
     */
    int merge(String c, Document backup, Instant createdAt, boolean force) {
        MongoCollection<Document> col = collection(c);
        Document now = col.find(Filters.eq("_id", backup.get("_id"))).first();
        if (now == null) {
            col.insertOne(backup);
            return 0;
        }
        if (now.equals(backup)) {
            return 3;
        }
        if (!force && now.get(UpdatedAtConfig.FIELD) instanceof Date changed
                && changed.toInstant().isAfter(createdAt)) {
            return 2;
        }
        col.replaceOne(Filters.eq("_id", backup.get("_id")), backup, new ReplaceOptions().upsert(true));
        return 1;
    }

    /**
     * An id counter only grows (its highest), so no new record takes an id a record of the backup has; forced, it
     * is as it was.
     */
    private int counter(Document backup, boolean force) {
        MongoCollection<Document> col = collection(SEQUENCES);
        Document now = col.find(Filters.eq("_id", backup.get("_id"))).first();
        if (now == null) {
            col.insertOne(backup);
            return 0;
        }
        if (Objects.equals(now.get("seq"), backup.get("seq"))) {
            return 3;
        }
        if (force) {
            col.replaceOne(Filters.eq("_id", backup.get("_id")), backup);
            return 1;
        }
        Object seq = backup.get("seq");
        if (seq instanceof Number s && now.get("seq") instanceof Number n && s.longValue() > n.longValue()) {
            col.updateOne(Filters.eq("_id", backup.get("_id")), Updates.max("seq", seq));
            return 1;
        }
        return 2;
    }

    /** The load told: for the audit with the counts, and inside Catasonarr so what it keeps in memory is made again. */
    private void told(Outcome o, String actor) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("createdAt", o.createdAt().toString());
        after.put("force", o.force());
        after.put("safety", o.safety() == null ? "none (no folder)" : o.safety());
        after.put("created", o.total().created());
        after.put("updated", o.total().updated());
        after.put("kept", o.total().kept());
        after.put("unchanged", o.total().unchanged());
        after.put("deleted", o.total().deleted());
        Map<String, Object> per = new LinkedHashMap<>();
        o.collections().forEach((c, n) -> per.put(c.replace("catasonarr_", ""), n));
        after.put("collections", per);
        events.change("backup", o.force() ? "forced" : "loaded", o.backup(), actor, null, after);
        for (String entity : new LinkedHashSet<>(List.of("series", "customformat", "qualityprofile", "indexer",
                "downloadclient", "settings"))) {
            local.publishEvent(new CatarrEvents.Changed(entity, "loaded"));
        }
        events.tell(new WantedStale("import", "backup " + o.backup(), actor, Set.of(), Set.of(), true,
                Flow.current()));
        LOG.info("Backup {} {}: {}", o.backup(), o.force() ? "forced" : "loaded", o.total());
    }

    /**
     * Keeps the newest 20 and the first of each of the last 6 months, as the backup of meloes does; each one removed
     * is a {@code backup.pruned}.
     */
    void prune() {
        List<String> names = list().stream().map(Backup::name).toList();
        Set<String> keep = new HashSet<>(names.subList(0, Math.min(NEWEST, names.size())));
        List<String> months = names.stream().map(n -> n.substring("catasonarr-".length(), "catasonarr-".length() + 7))
                .distinct().limit(MONTHS).toList();
        for (String m : months) {
            names.stream().filter(n -> n.startsWith("catasonarr-" + m)).min(Comparator.naturalOrder())
                    .ifPresent(keep::add);
        }
        for (String n : names) {
            if (!keep.contains(n)) {
                try {
                    Files.deleteIfExists(dir.resolve(n));
                    described.remove(n);
                    events.action("backup", "pruned", n, CatasonarrActor.SELF, Map.of("reason", "retention"));
                } catch (IOException e) {
                    LOG.warn("Backup {} not removed: {}", n, e.getMessage());
                }
            }
        }
    }

    private Backup describe(Path p) {
        try (BufferedReader in = reader(p)) {
            Document head = Document.parse(in.readLine());
            Date created = head.get("createdAt", Date.class);
            Map<String, Integer> counts = new LinkedHashMap<>();
            String last = null;
            String line;
            while ((line = in.readLine()) != null) {
                if (!line.isBlank()) {
                    last = line;
                }
            }
            Document end = last == null ? null : Document.parse(last).get("end", Document.class);
            if (end != null) {
                end.forEach((k, v) -> counts.put(k, v instanceof Number n ? n.intValue() : 0));
            }
            return new Backup(p.getFileName().toString(), created == null ? created(p) : created.toInstant(),
                    size(p), head.getString("reason"), head.getString("by"), counts);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String freeName(Instant now) {
        String base = "catasonarr-" + STAMP.format(now);
        String name = base + ".ndjson.gz";
        for (int i = 2; Files.exists(dir.resolve(name)); i++) {
            name = base + "-" + i + ".ndjson.gz";
        }
        return name;
    }

    private static Instant created(Path p) {
        String stamp = p.getFileName().toString().substring("catasonarr-".length(), "catasonarr-".length() + 20);
        try {
            return STAMP.parse(stamp, Instant::from);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private MongoCollection<Document> collection(String name) {
        return mongo.getCollection(name);
    }

    /** A reader that counts in {@code read[0]} the bytes of the file read so far, before they are unzipped. */
    private static BufferedReader reader(Path file, long[] read) throws IOException {
        InputStream counted = new FilterInputStream(Files.newInputStream(file)) {
            @Override
            public int read() throws IOException {
                int b = super.read();
                if (b >= 0) {
                    read[0]++;
                }
                return b;
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                int n = super.read(buffer, offset, length);
                if (n > 0) {
                    read[0] += n;
                }
                return n;
            }
        };
        return new BufferedReader(new InputStreamReader(new GZIPInputStream(counted), StandardCharsets.UTF_8));
    }

    private static BufferedReader reader(Path file) throws IOException {
        return new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)),
                StandardCharsets.UTF_8));
    }

    private static long size(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return 0;
        }
    }

    private static void deleteQuietly(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException e) {
            LOG.debug("{} not deleted: {}", p, e.getMessage());
        }
    }

    /** A load as it goes: changed by the thread loading, read by the page (decision 174). */
    static final class LoadRun {

        private final String task;
        private final String source;
        private final boolean force;
        private final String by;
        private final Instant startedAt;
        private final double[] weights;
        private final boolean safe;
        private final Map<String, long[]> parts = new LinkedHashMap<>();
        private int phase;
        private double fraction;
        private String now = "";
        private String loadingNow;
        private long records;
        private long done;

        LoadRun(String task, String source, boolean force, String by, Instant startedAt, double[] weights,
                boolean safe) {
            this.task = task;
            this.source = source;
            this.force = force;
            this.by = by;
            this.startedAt = startedAt;
            this.weights = weights.clone();
            this.safe = safe;
        }

        synchronized int phase() {
            return phase;
        }

        synchronized String now() {
            return now;
        }

        /** A phase begins. */
        synchronized void phase(int p, String what) {
            phase = p;
            fraction = 0;
            now = what;
        }

        /** How far the phase is, 0 to 1, and what it does. */
        synchronized void fraction(double f, String what) {
            fraction = Math.max(0, Math.min(1, f));
            now = what;
        }

        /** The collections to load and their records, from the file's end. */
        synchronized void plan(Map<String, Integer> counts) {
            counts.forEach((c, n) -> parts.put(c, new long[] {n, 0, 0, 0, 0, 0, 0}));
            records = counts.values().stream().mapToLong(Integer::longValue).sum();
        }

        /**
         * One record loaded: 0 created, 1 updated, 2 kept, 3 unchanged.
         *
         * @return the records loaded so far
         */
        synchronized long counted(String c, int what) {
            long[] p = parts.computeIfAbsent(c, k -> new long[7]);
            p[1]++;
            p[2 + what]++;
            loadingNow = c;
            done++;
            fraction = records > 0 ? (double) done / records : 0;
            now = String.format("%s: %,d of %,d records", label(c), p[1], p[0]);
            return done;
        }

        /** Records deleted, forcing. */
        synchronized void deleted(String c, long n) {
            parts.computeIfAbsent(c, k -> new long[7])[6] += n;
            now = "Deleting what is not in the backup: " + label(c);
        }

        /** 0 to 99: the phases done, and the share of the one running. */
        synchronized int percent() {
            double share = 0;
            for (int i = 0; i < phase; i++) {
                share += weights[i];
            }
            share += weights[phase] * Math.min(0.99, fraction);
            return (int) Math.max(0, Math.min(99, Math.floor(share * 100)));
        }

        synchronized Loading snapshot() {
            List<LoadPhase> phases = new ArrayList<>();
            for (int i = 0; i < PHASES.size(); i++) {
                String state = i == SAFETY && !safe ? "skipped" : i < phase ? "done" : i == phase ? "running"
                        : "waiting";
                phases.add(new LoadPhase(PHASES.get(i), PHASE_LABELS.get(i), state, weights[i]));
            }
            List<LoadPart> list = new ArrayList<>();
            for (Map.Entry<String, long[]> e : parts.entrySet()) {
                long[] p = e.getValue();
                String state = p[1] >= p[0] && (p[0] > 0 || phase == APPLY) ? "done"
                        : p[1] > 0 || e.getKey().equals(loadingNow) ? "loading" : "waiting";
                list.add(new LoadPart(e.getKey(), label(e.getKey()), p[0], p[1], (int) p[2], (int) p[3], (int) p[4],
                        (int) p[5], (int) p[6], state));
            }
            return new Loading(task, source, force, by, startedAt, percent(), PHASES.get(phase), now,
                    List.copyOf(phases), List.copyOf(list));
        }
    }
}
