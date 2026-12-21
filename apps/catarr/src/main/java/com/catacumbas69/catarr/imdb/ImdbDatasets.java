package com.catacumbas69.catarr.imdb;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.model.ImdbState;
import com.catacumbas69.catarr.model.ImdbState.FileState;
import com.catacumbas69.catarr.model.ImdbTitle;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.tasks.TaskTracker;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.BulkWriteOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOneModel;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.UpdateOneModel;
import com.mongodb.client.model.Updates;
import com.mongodb.client.model.WriteModel;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * IMDb's daily files (orch.md decision 200), its non-commercial datasets, for personal use: downloaded to the app's
 * own volume only when IMDb changed them ({@code If-Modified-Since}), then read line by line into
 * {@code catasonarr_imdb_titles}: every series in short, for searching, and in full (episodes, ratings, names in
 * other countries) only the series the app wants. Read on a thread of its own, as <i>Read IMDb's files</i> in
 * System → Tasks, so the other tasks go on meanwhile.
 */
@Service
public class ImdbDatasets {

    /** The task in System → Tasks. */
    public static final String TASK = "imdb-load";
    /** The episodes' seasons and numbers. */
    static final String EPISODES = "title.episode.tsv.gz";
    /** Every title: its type, names, years, runtime and genres. */
    static final String BASICS = "title.basics.tsv.gz";
    /** The ratings. */
    static final String RATINGS = "title.ratings.tsv.gz";
    /** The names in each country. */
    static final String AKAS = "title.akas.tsv.gz";
    /** The files, in the order they are read. */
    static final List<String> FILES = List.of(EPISODES, BASICS, RATINGS, AKAS);
    /** IMDb's types of series. */
    public static final Set<String> SERIES_TYPES = Set.of("tvSeries", "tvMiniSeries");

    private static final Logger LOG = LoggerFactory.getLogger(ImdbDatasets.class);
    private static final int BATCH = 2000;

    private final MongoTemplate mongo;
    private final CatarrCollections collections;
    private final CatarrEvents events;
    private final TaskTracker tracker;
    private final ImdbProperties properties;
    private final ObjectProvider<ImdbWanted> wanted;
    private final CatarrApp app;
    private final Clock clock;
    private final HttpClient http;
    private final AtomicBoolean loading = new AtomicBoolean();

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param collections the app's collections
     * @param events events
     * @param tracker the background runs
     * @param properties where the files are
     * @param wanted the titles the app wants in full, if it says
     * @param app the application
     * @param clock the time
     */
    public ImdbDatasets(MongoTemplate mongo, CatarrCollections collections, CatarrEvents events, TaskTracker tracker,
                        ImdbProperties properties, ObjectProvider<ImdbWanted> wanted, CatarrApp app, Clock clock) {
        this.mongo = mongo;
        this.collections = collections;
        this.events = events;
        this.tracker = tracker;
        this.properties = properties;
        this.wanted = wanted;
        this.app = app;
        this.clock = clock;
        this.http = HttpClient.newBuilder().connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    /**
     * The scheduled check: starts reading on its own thread, unless a read is going on.
     *
     * @return what it did
     */
    public String scheduled() {
        return start(app.id());
    }

    /**
     * Starts a check: downloads the files IMDb changed, and reads them when one changed or a title is wanted that
     * was not read; on a thread of its own, kept as <i>Read IMDb's files</i> in System → Tasks.
     *
     * @param actor who asked
     * @return what it did
     */
    public String start(String actor) {
        if (!loading.compareAndSet(false, true)) {
            return "IMDb's files are being read already";
        }
        Thread.ofPlatform().name(app.id() + "-imdb").daemon().start(() -> {
            String run = null;
            try {
                run = tracker.begin(TASK, "Read IMDb's files", "scheduled", "schedule", actor);
                tracker.complete(run, load(run, actor));
            } catch (RuntimeException e) {
                LOG.warn("IMDb's files not read: {}", e.getMessage());
                if (run != null) {
                    tracker.fail(run, e.getMessage());
                }
            } finally {
                loading.set(false);
            }
        });
        return "Reading IMDb's files on their own thread (System → Tasks: Read IMDb's files)";
    }

    /**
     * Whether the files are being read now (their titles may be half written).
     *
     * @return {@code true} while reading
     */
    public boolean loading() {
        return loading.get();
    }

    /**
     * Where the files stand.
     *
     * @return the state; empty before the first check
     */
    public ImdbState state() {
        ImdbState s = mongo.findById(ImdbState.ID, ImdbState.class);
        return s != null ? s : new ImdbState(ImdbState.ID, List.of(), null, null, List.of(), 0, 0);
    }

    /**
     * A title.
     *
     * @param imdbId e.g. {@code tt0944947}
     * @return it, when kept
     */
    public Optional<ImdbTitle> title(String imdbId) {
        return imdbId == null || imdbId.isBlank() ? Optional.empty()
                : Optional.ofNullable(mongo.findById(imdbId.strip(), ImdbTitle.class));
    }

    /**
     * A series' episodes, when the series is wanted.
     *
     * @param imdbId the series, e.g. {@code tt0944947}
     * @return its episodes, in no order
     */
    public List<ImdbTitle> episodes(String imdbId) {
        if (imdbId == null || imdbId.isBlank()) {
            return List.of();
        }
        return mongo.find(Query.query(Criteria.where("parent").is(imdbId.strip())), ImdbTitle.class);
    }

    /**
     * Searches the series by name: each word must start a word of its name or original name; the most voted first.
     *
     * @param text what was typed
     * @param limit how many at most
     * @return the series found
     */
    public List<ImdbTitle> search(String text, int limit) {
        List<Criteria> all = new ArrayList<>();
        all.add(Criteria.where("type").in(SERIES_TYPES));
        Arrays.stream(ImdbIds.searchText(text).split(" ")).filter(w -> !w.isEmpty())
                .forEach(w -> all.add(Criteria.where("search").regex("(^| )" + w)));
        if (all.size() == 1) {
            return List.of();
        }
        Query q = Query.query(new Criteria().andOperator(all)).with(Sort.by(Sort.Direction.DESC, "votes"))
                .limit(limit);
        return mongo.find(q, ImdbTitle.class);
    }

    /**
     * Downloads the files IMDb changed and reads them when needed.
     *
     * @param run the task's run, for its progress
     * @param actor who asked
     * @return what it did
     */
    String load(String run, String actor) {
        ImdbState before = state();
        try {
            Path dir = Path.of(properties.dir());
            Files.createDirectories(dir);
            List<FileState> files = new ArrayList<>();
            List<String> changed = new ArrayList<>();
            for (int i = 0; i < FILES.size(); i++) {
                String name = FILES.get(i);
                tracker.progress(run, 5 * i, "Downloading " + name);
                FileState was = file(before, name);
                FileState now = download(dir, name, was);
                files.add(now);
                if (now != was) {
                    changed.add(name);
                }
            }
            Set<String> want = wantedIds();
            boolean grew = before.loadedFor() == null || !new HashSet<>(before.loadedFor()).containsAll(want);
            if (changed.isEmpty() && !grew && before.loadedAt() != null) {
                mongo.save(new ImdbState(ImdbState.ID, files, before.loadedAt(), before.lastResult(),
                        before.loadedFor(), before.series(), before.episodes()));
                return "IMDb's files unchanged";
            }
            int[] counts = read(dir, want, run);
            String result = counts[0] + " series and " + counts[1] + " episodes read"
                    + (changed.isEmpty() ? " (for the series added)" : " (new: " + String.join(", ", changed) + ")");
            mongo.save(new ImdbState(ImdbState.ID, files, clock.instant(), result, List.copyOf(want), counts[0],
                    counts[1]));
            events.action("imdb", "loaded", "IMDb's files", actor, Map.of("files", String.join(", ", changed),
                    "series", counts[0], "episodes", counts[1], "wanted", want.size()));
            return result;
        } catch (IOException e) {
            String why = "IMDb's files not read: " + e.getMessage();
            mongo.save(new ImdbState(ImdbState.ID, before.files(), before.loadedAt(), why, before.loadedFor(),
                    before.series(), before.episodes()));
            throw new IllegalStateException(why, e);
        }
    }

    private Set<String> wantedIds() {
        ImdbWanted w = wanted.getIfAvailable();
        Set<String> ids = new LinkedHashSet<>();
        if (w != null) {
            w.imdbIds().stream().filter(id -> ImdbIds.number(id) >= 0).map(String::strip).forEach(ids::add);
        }
        return ids;
    }

    private static FileState file(ImdbState state, String name) {
        return state.files() == null ? null
                : state.files().stream().filter(f -> name.equals(f.name())).findFirst().orElse(null);
    }

    /** The file, downloaded when IMDb changed it since (or it is not on disk); the same state when not. */
    private FileState download(Path dir, String name, FileState was) throws IOException {
        Path file = dir.resolve(name);
        Path part = dir.resolve(name + ".partial");
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(properties.datasetsUrl() + name))
                .timeout(properties.readTimeout())
                .header("User-Agent", app.name() + " (https://github.com/ThePeewee69/catacumbas69)");
        boolean onDisk = Files.exists(file);
        if (was != null && was.lastModified() != null && onDisk) {
            request.header("If-Modified-Since", was.lastModified());
        }
        HttpResponse<Path> answer;
        try {
            answer = http.send(request.GET().build(), info -> info.statusCode() == 200
                    ? HttpResponse.BodySubscribers.ofFile(part)
                    : HttpResponse.BodySubscribers.<Path>replacing(null));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while downloading " + name, e);
        }
        if (answer.statusCode() == 304) {
            return was;
        }
        if (answer.statusCode() != 200) {
            throw new IOException(name + ": HTTP " + answer.statusCode());
        }
        Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return new FileState(name, answer.headers().firstValue("Last-Modified").orElse(null), Files.size(file),
                clock.instant());
    }

    /** Reads the files into MongoDB; the titles of an older read are removed at the end. */
    private int[] read(Path dir, Set<String> want, String run) throws IOException {
        long generation = clock.millis();
        MongoCollection<Document> titles = mongo.getCollection(collections.name("imdb_titles"));
        titles.createIndex(Indexes.ascending("parent"));
        titles.createIndex(Indexes.compoundIndex(Indexes.ascending("type"), Indexes.descending("votes")));
        BitSet wantedSeries = new BitSet();
        want.forEach(id -> wantedSeries.set(ImdbIds.number(id)));
        // An episode of a series wanted: its series, season and number (-1: none)
        Map<Integer, int[]> episodes = new HashMap<>();
        tracker.progress(run, 25, "Reading " + EPISODES);
        TsvReader.read(dir.resolve(EPISODES), r -> {
            int parent = ImdbIds.number(r[1]);
            if (parent >= 0 && wantedSeries.get(parent)) {
                episodes.put(ImdbIds.number(r[0]), new int[] {parent, orNone(r[2]), orNone(r[3])});
            }
        });
        BitSet series = new BitSet();
        int[] counts = new int[2];
        Batch batch = new Batch(titles);
        tracker.progress(run, 40, "Reading " + BASICS);
        TsvReader.read(dir.resolve(BASICS), r -> {
            int n = ImdbIds.number(r[0]);
            boolean isSeries = n >= 0 && r[1] != null && SERIES_TYPES.contains(r[1]) && !"1".equals(r[4]);
            int[] episode = isSeries || n < 0 ? null : episodes.get(n);
            if (!isSeries && episode == null) {
                return;
            }
            Document d = basics(r, generation);
            if (isSeries) {
                series.set(n);
                d.append("search", ImdbIds.searchText(r[2] + " " + (r[3] == null ? "" : r[3])));
                counts[0]++;
            } else {
                d.append("parent", ImdbIds.id(episode[0])).append("season", episode[1] < 0 ? null : episode[1])
                        .append("episode", episode[2] < 0 ? null : episode[2]);
                counts[1]++;
            }
            batch.add(new ReplaceOneModel<>(Filters.eq("_id", r[0]), d, new ReplaceOptions().upsert(true)));
        });
        batch.flush();
        titles.deleteMany(Filters.or(Filters.lt("generation", generation), Filters.exists("generation", false)));
        tracker.progress(run, 70, "Reading " + RATINGS);
        TsvReader.read(dir.resolve(RATINGS), r -> {
            int n = ImdbIds.number(r[0]);
            if (n >= 0 && (series.get(n) || episodes.containsKey(n))) {
                batch.add(new UpdateOneModel<>(Filters.eq("_id", r[0]),
                        Updates.combine(Updates.set("rating", decimal(r[1])),
                                Updates.set("votes", TsvReader.integer(r[2])))));
            }
        });
        batch.flush();
        tracker.progress(run, 80, "Reading " + AKAS);
        Map<String, List<Document>> akas = new HashMap<>();
        TsvReader.read(dir.resolve(AKAS), r -> {
            int n = ImdbIds.number(r[0]);
            if (n >= 0 && wantedSeries.get(n) && r[2] != null) {
                akas.computeIfAbsent(r[0], k -> new ArrayList<>())
                        .add(new Document("title", r[2]).append("region", r[3]).append("language", r[4]));
            }
        });
        akas.forEach((id, list) -> batch.add(new UpdateOneModel<>(Filters.eq("_id", id), Updates.set("akas", list))));
        batch.flush();
        return counts;
    }

    private static Document basics(String[] r, long generation) {
        return new Document("_id", r[0]).append("type", r[1]).append("title", r[2]).append("originalTitle", r[3])
                .append("startYear", TsvReader.integer(r[5])).append("endYear", TsvReader.integer(r[6]))
                .append("runtime", TsvReader.integer(r[7]))
                .append("genres", r[8] == null ? List.of() : List.of(r[8].split(",")))
                .append("generation", generation);
    }

    private static int orNone(String value) {
        Integer n = TsvReader.integer(value);
        return n == null ? -1 : n;
    }

    private static Double decimal(String value) {
        try {
            return value == null ? null : Double.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Writes in batches, unordered. */
    private static final class Batch {

        private final MongoCollection<Document> collection;
        private final List<WriteModel<Document>> pending = new ArrayList<>();

        Batch(MongoCollection<Document> collection) {
            this.collection = collection;
        }

        void add(WriteModel<Document> write) {
            pending.add(write);
            if (pending.size() >= BATCH) {
                flush();
            }
        }

        void flush() {
            if (!pending.isEmpty()) {
                collection.bulkWrite(pending, new BulkWriteOptions().ordered(false));
                pending.clear();
            }
        }
    }
}
