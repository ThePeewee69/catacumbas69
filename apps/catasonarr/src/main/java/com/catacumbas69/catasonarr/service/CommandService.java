package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catarr.service.Sequences;
import com.catacumbas69.catarr.tasks.TaskTracker;
import com.catacumbas69.catasonarr.download.TrackedDownloadService;
import com.catacumbas69.catasonarr.indexers.AutomaticSearch;
import com.catacumbas69.catasonarr.media.DiskScan;
import com.catacumbas69.catasonarr.media.FixMatch;
import com.catacumbas69.catasonarr.media.MediaCoverService;
import com.catacumbas69.catasonarr.media.RenameService;
import com.catacumbas69.catasonarr.model.AddOptions;
import com.catacumbas69.catasonarr.model.Command;
import com.catacumbas69.catasonarr.model.Series;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Sonarr's commands (orch.md decisions 112 and 122), run in the background: {@code RefreshSeries} (then a rescan),
 * {@code RescanSeries}, one at a time; and the searches ({@code SeriesSearch}, {@code SeasonSearch},
 * {@code EpisodeSearch}, {@code MissingEpisodeSearch}, {@code CutoffUnmetEpisodeSearch}), {@code RssSync} and
 * {@code RefreshMonitoredDownloads}, one at a time on their own worker, so a long refresh does not hold a search.
 */
@Service
public class CommandService implements AutoCloseable {

    /** Sequence name. */
    public static final String SEQUENCE = "command";

    private static final Logger LOG = LoggerFactory.getLogger(CommandService.class);
    /** What touches the NAS, one at a time: the rescans and the renames (decision 147), never next to an import. */
    private static final Set<String> DISK = Set.of("refreshseries", "rescanseries", "renamefiles", "renameseries",
            "rename", "fixmatch");
    private static final Set<String> SEARCHES = Set.of("seriessearch", "seasonsearch", "episodesearch",
            "missingepisodesearch", "cutoffunmetepisodesearch", "rsssync", "refreshmonitoreddownloads");
    /**
     * The searches that start a flow (decision 138). The RSS sync does not: what it grabs is for many series, so each
     * grab starts its own.
     */
    private static final Set<String> FLOWS = Set.of("seriessearch", "seasonsearch", "episodesearch",
            "missingepisodesearch", "cutoffunmetepisodesearch");

    private final MongoTemplate mongo;
    private final Sequences sequences;
    private final SeriesService series;
    private final SeriesRefresher refresher;
    private final DiskScan disk;
    private final AutomaticSearch search;
    private final TrackedDownloadService downloads;
    private final CatarrEvents events;
    private final Clock clock;
    private final MediaCoverService covers;
    private final RenameService rename;
    private final TaskTracker tracker;
    private final FixMatch fixMatch;
    /** Each command's run in System → Tasks (orch.md decision 153), until it starts. */
    private final Map<Integer, String> runs = new ConcurrentHashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofVirtual()
            .name("catasonarr-command").factory());
    private final ExecutorService searcher = Executors.newSingleThreadExecutor(Thread.ofVirtual()
            .name("catasonarr-search").factory());

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param sequences ids
     * @param series the series
     * @param refresher the refresh of every series
     * @param disk the rescan of a series' folder
     * @param search the searches (lazy: they reach the queue, which reaches back)
     * @param downloads the downloads followed
     * @param events events
     * @param clock the time
     * @param covers the pictures kept, for Force refresh all (orch.md decision 128)
     * @param rename the renames (orch.md decision 147)
     * @param tracker the runs System → Tasks shows (orch.md decision 153)
     * @param fixMatch a folder given to its series (decision 176)
     */
    @SuppressWarnings("checkstyle:parameternumber")
    public CommandService(MongoTemplate mongo, Sequences sequences, SeriesService series, SeriesRefresher refresher,
                          DiskScan disk, @Lazy AutomaticSearch search, @Lazy TrackedDownloadService downloads,
                          CatarrEvents events, Clock clock, MediaCoverService covers, RenameService rename,
                          TaskTracker tracker, FixMatch fixMatch) {
        this.mongo = mongo;
        this.sequences = sequences;
        this.series = series;
        this.refresher = refresher;
        this.disk = disk;
        this.search = search;
        this.downloads = downloads;
        this.events = events;
        this.clock = clock;
        this.covers = covers;
        this.rename = rename;
        this.tracker = tracker;
        this.fixMatch = fixMatch;
    }

    /**
     * Receives a command.
     *
     * @param body what was sent; {@code name} is the command
     * @param actor who sent it
     * @return the command as kept
     */
    public Command submit(Map<String, Object> body, String actor) {
        Object nameValue = body.get("name");
        if (nameValue == null || nameValue.toString().isBlank()) {
            throw new BadRequestException("name", "'Name' must not be empty.");
        }
        String name = nameValue.toString();
        String key = name.toLowerCase(Locale.ROOT);
        if (!DISK.contains(key) && !SEARCHES.contains(key)) {
            throw new BadRequestException("name", "Unknown command: " + name);
        }
        // A search request starts a flow (rule EVT-9, decision 138): its events and those of what it grabs share an id
        String flow = FLOWS.contains(key) ? Flow.newId() : null;
        Command command = Flow.with(flow, () -> record(name, body, actor));
        (DISK.contains(key) ? worker : searcher).submit(() -> run(command.id(), () -> execute(command, key, body,
                actor, flow)));
        return command;
    }

    /**
     * What follows adding a series, as Sonarr does: its folder is scanned, then the search asked in
     * {@code addOptions} runs (missing episodes, cutoff unmet, or both as a {@code SeriesSearch}).
     *
     * @param added the series
     * @param options what was asked
     * @param actor who added it
     * @return the rescan command
     */
    public Command seriesAdded(Series added, AddOptions options, String actor) {
        Command rescan = submit(Map.of("name", "RescanSeries", "seriesId", added.id()), actor);
        if (options == null || !options.searchForMissingEpisodes() && !options.searchForCutoffUnmetEpisodes()) {
            return rescan;
        }
        String name = options.searchForMissingEpisodes() && options.searchForCutoffUnmetEpisodes() ? "SeriesSearch"
                : options.searchForMissingEpisodes() ? "MissingEpisodeSearch" : "CutoffUnmetEpisodeSearch";
        // Both asked: the cutoff unmet too, so the series search may upgrade (decision 161)
        Map<String, Object> body = "SeriesSearch".equals(name)
                ? Map.of("name", name, "seriesId", added.id(), "upgrades", true)
                : Map.of("name", name, "seriesId", added.id());
        String flow = Flow.newId();
        Command search = Flow.with(flow, () -> record(name, body, actor));
        String key = name.toLowerCase(Locale.ROOT);
        // Kept now, so it shows as queued; run on the search worker once the rescan before it has ended
        worker.submit(() -> searcher.submit(() -> run(search.id(), () -> execute(search, key, body, actor, flow))));
        return rescan;
    }

    /** Keeps a command as queued and tells it as received. */
    private Command record(String name, Map<String, Object> body, String actor) {
        Command command = new Command(sequences.next(SEQUENCE), name, body, "queued", "unknown", null, "manual",
                clock.instant(), null, null);
        mongo.insert(command);
        Map<String, Object> details = new LinkedHashMap<>(body);
        details.put("commandId", command.id());
        events.action("command", "received", name, actor, details);
        runs.put(command.id(), tracker.queue("command:" + name.toLowerCase(Locale.ROOT), name, "command", "manual",
                actor, command.id()));
        return command;
    }

    /**
     * Cancels a command that has not started (Sonarr's {@code DELETE /api/v3/command/{id}}; System → Tasks, orch.md
     * decision 153).
     *
     * @param id the command
     * @param actor who
     * @return the command, cancelled
     * @throws BadRequestException when it has started or ended
     */
    public Command cancel(int id, String actor) {
        Command c = get(id);
        if (!"queued".equals(c.status())) {
            throw new BadRequestException(null, c.name() + " has " + ("started".equals(c.status()) ? "started"
                    : "ended") + ": only a queued command can be cancelled");
        }
        String run = runs.remove(id);
        if (run != null && !tracker.cancel(run, actor)) {
            throw new BadRequestException(null, c.name() + " has started: only a queued command can be cancelled");
        }
        set(id, Update.update("status", "cancelled").set("result", "unsuccessful")
                .set("message", "Cancelled by " + actor).set("ended", clock.instant()));
        events.action("command", "cancelled", c.name(), actor, Map.of("commandId", id));
        return get(id);
    }

    /**
     * Returns the commands not ended yet and those of the last hour, newest first.
     *
     * @return the commands
     */
    public List<Command> recent() {
        Instant hourAgo = clock.instant().minusSeconds(3600);
        Query q = Query.query(new Criteria().orOperator(Criteria.where("ended").is(null),
                Criteria.where("ended").gte(hourAgo))).with(Sort.by(Sort.Direction.DESC, "id"));
        return mongo.find(q, Command.class);
    }

    /**
     * Returns a command.
     *
     * @param id the id
     * @return the command
     */
    public Command get(int id) {
        Command c = mongo.findById(id, Command.class);
        if (c == null) {
            throw new NotFoundException("Command " + id);
        }
        return c;
    }

    /** Stops the background workers. */
    @Override
    public void close() {
        worker.shutdownNow();
        searcher.shutdownNow();
    }

    private void run(int commandId, Supplier<String> work) {
        String run = runs.remove(commandId);
        Command kept = mongo.findById(commandId, Command.class);
        if (kept != null && "cancelled".equals(kept.status()) || run != null && !tracker.start(run)) {
            return; // cancelled while it waited
        }
        set(commandId, Update.update("status", "started").set("started", clock.instant()));
        try {
            String message = work.get();
            set(commandId, Update.update("status", "completed").set("result", "successful").set("message", message)
                    .set("ended", clock.instant()));
            if (run != null) {
                tracker.complete(run, message);
            }
        } catch (RuntimeException e) {
            LOG.warn("Command {} failed: {}", commandId, e.getMessage());
            set(commandId, Update.update("status", "failed").set("result", "unsuccessful")
                    .set("message", e.getMessage()).set("ended", clock.instant()));
            if (run != null) {
                tracker.fail(run, String.valueOf(e.getMessage()));
            }
        }
    }

    /**
     * Runs a command; a search runs in its flow and ends it with {@code search.finished} (decision 138), also when it
     * fails, so the audit shows how far it went.
     */
    private String execute(Command command, String key, Map<String, Object> body, String actor, String flow) {
        if (flow == null) {
            return execute(key, body, actor);
        }
        return Flow.with(flow, () -> {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("commandId", command.id());
            try {
                String message = execute(key, body, actor);
                details.put("outcome", "completed");
                details.put("message", message);
                return message;
            } catch (RuntimeException e) {
                details.put("outcome", "failed");
                details.put("message", String.valueOf(e.getMessage()));
                throw e;
            } finally {
                events.action("search", "finished", command.name(), actor, details);
            }
        });
    }

    private String execute(String key, Map<String, Object> body, String actor) {
        List<Integer> ids = seriesIds(body);
        Integer seriesId = ids.isEmpty() ? null : ids.get(0);
        AutomaticSearch.Result r;
        switch (key) {
            case "refreshseries":
                return refresh(ids, Boolean.TRUE.equals(body.get("forceMediaCovers")), actor);
            case "rescanseries":
                return rescan(ids, actor);
            case "rsssync":
                r = search.rssSync(actor);
                return r == null ? "An RSS sync was already running" : r.message();
            case "refreshmonitoreddownloads":
                return downloads.refresh() ? "Downloads refreshed" : "A refresh was already running";
            case "seriessearch":
                // upgrades is Catasonarr's own (decision 161): without it, only what is missing is grabbed
                r = search.seriesSearch(required(seriesId, "seriesId"), true, upgrades(body), actor);
                return r.message();
            case "seasonsearch":
                r = search.seasonSearch(required(seriesId, "seriesId"), required(number(body.get("seasonNumber")),
                        "seasonNumber"), upgrades(body), actor);
                return r.message();
            case "episodesearch":
                List<Integer> episodeIds = numbers(body.get("episodeIds"));
                if (episodeIds.isEmpty()) {
                    throw new BadRequestException("episodeIds", "episodeIds must not be empty");
                }
                return search.episodeSearch(episodeIds, actor).message();
            case "missingepisodesearch":
                // seriesIds is Catasonarr's own: Wanted's Search all with its filter by name (orch.md decision 158)
                if (ids.size() > 1) {
                    return search.missingSearchIn(ids, actor).message();
                }
                // seasonNumber is Catasonarr's own: the Search missing of one season (orch.md decision 141)
                return search.missingSearch(seriesId, number(body.get("seasonNumber")), actor).message();
            case "cutoffunmetepisodesearch":
                // keepUpgrading is Catasonarr's own (decision 161): the series searched upgrade by themselves after
                if (Boolean.TRUE.equals(body.get("keepUpgrading"))) {
                    keepUpgrading(ids, actor);
                }
                return (ids.size() > 1 ? search.cutoffUnmetSearchIn(ids, actor)
                        : search.cutoffUnmetSearch(seriesId, actor)).message();
            case "renamefiles":
                // Sonarr's: the files chosen, keeping the name and the folder
                List<Integer> fileIds = numbers(body.get("files"));
                if (fileIds.isEmpty()) {
                    throw new BadRequestException("files", "files must not be empty");
                }
                return rename.rename(required(seriesId, "seriesId"), null, false, fileIds, actor);
            case "renameseries":
                // Sonarr's: every file of each series whose name changes
                if (ids.isEmpty()) {
                    throw new BadRequestException("seriesIds", "seriesIds must not be empty");
                }
                return ids.stream().map(id -> rename.rename(id, null, false, null, actor))
                        .collect(Collectors.joining("; "));
            case "rename":
                // Catasonarr's own (decision 147): the name to go by, the folder and the files chosen; with
                // keepNames only the files' season folders (decision 177)
                Object choice = body.get("titleChoice");
                return rename.rename(required(seriesId, "seriesId"), choice == null ? null : choice.toString(),
                        Boolean.TRUE.equals(body.get("moveFolder")),
                        body.containsKey("files") ? numbers(body.get("files")) : null,
                        Boolean.TRUE.equals(body.get("keepNames")), actor);
            case "fixmatch":
                // Catasonarr's own (decision 176): the series' folder is another series' (tvdbId); or, with path, a
                // folder no series has yet is a series' of the library (Import library)
                int tvdb = required(number(body.get("tvdbId")), "tvdbId");
                List<FixMatch.Outcome> fixed = body.get("path") != null
                        ? fixMatch.fixFolder(body.get("path").toString(), tvdb, actor)
                        : fixMatch.fix(required(seriesId, "seriesId"), tvdb, actor);
                return fixed.stream().map(FixMatch::message).collect(Collectors.joining("; "));
            default:
                throw new BadRequestException("name", "Unknown command: " + key);
        }
    }

    private String refresh(List<Integer> seriesIds, boolean forceMediaCovers, String actor) {
        if (seriesIds.isEmpty()) {
            int done = refresher.refreshAll(true, actor);
            if (done < 0) {
                return "A refresh was already running";
            }
            // Force refresh all (orch.md decision 128): every picture kept is deleted and downloaded again
            return forceMediaCovers ? "Refreshed " + done + " series; pictures of " + covers.forceAll()
                    + " series downloading again" : "Refreshed " + done + " series";
        }
        for (int id : seriesIds) {
            disk.rescan(series.refresh(id, actor), actor);
        }
        return "Refreshed and rescanned " + seriesIds.size() + " series";
    }

    private String rescan(List<Integer> seriesIds, String actor) {
        List<Series> all = seriesIds.isEmpty() ? series.all() : seriesIds.stream().map(series::get).toList();
        List<String> messages = new ArrayList<>();
        for (Series s : all) {
            messages.add(disk.rescan(s, actor).message());
        }
        return all.size() == 1 ? messages.get(0) : "Rescanned " + all.size() + " series";
    }

    private static int required(Integer value, String name) {
        if (value == null) {
            throw new BadRequestException(name, name + " must be provided");
        }
        return value;
    }

    private static Integer number(Object o) {
        return o instanceof Number n ? n.intValue() : null;
    }

    private static List<Integer> numbers(Object o) {
        List<Integer> out = new ArrayList<>();
        if (o instanceof List<?> list) {
            list.stream().filter(Number.class::isInstance).map(n -> ((Number) n).intValue()).forEach(out::add);
        }
        return out;
    }

    private void set(int id, Update update) {
        mongo.updateFirst(Query.query(Criteria.where("id").is(id)), update, Command.class);
    }

    /** Whether a series or season search may upgrade (decision 161): only when asked. */
    private static boolean upgrades(Map<String, Object> body) {
        return Boolean.TRUE.equals(body.get("upgrades"));
    }

    /**
     * Turns on the automatic upgrades of the series a cutoff unmet search is for (decision 161): those given, or
     * every monitored series with a file below its cutoff. Each is a {@code series.updated}.
     */
    private void keepUpgrading(List<Integer> ids, String actor) {
        List<Integer> chosen = ids;
        if (chosen.isEmpty()) {
            Set<Integer> monitored = series.all().stream().filter(Series::monitored).map(Series::id)
                    .collect(Collectors.toSet());
            chosen = mongo.findDistinct(Query.query(Criteria.where("cutoffNotMet").is(true)), "seriesId",
                    "catasonarr_episodefiles", Integer.class).stream().filter(monitored::contains).toList();
        }
        List<Integer> off = chosen.stream().filter(id -> !series.get(id).upgradesAutomatically()).toList();
        if (!off.isEmpty()) {
            series.edit(new SeriesService.EditorChange(off, null, null, null, null, null, true), actor);
        }
    }

    private static List<Integer> seriesIds(Map<String, Object> body) {
        List<Integer> ids = new ArrayList<>();
        Object one = body.get("seriesId");
        if (one instanceof Number n) {
            ids.add(n.intValue());
        }
        if (body.get("seriesIds") instanceof List<?> many) {
            many.stream().filter(Number.class::isInstance).map(n -> ((Number) n).intValue()).forEach(ids::add);
        }
        return ids;
    }
}
