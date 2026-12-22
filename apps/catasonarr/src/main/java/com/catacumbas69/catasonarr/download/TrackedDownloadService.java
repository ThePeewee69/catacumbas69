package com.catacumbas69.catasonarr.download;

import com.catacumbas69.catarr.decision.ProfileQualities;
import com.catacumbas69.catarr.download.ClientItem;
import com.catacumbas69.catarr.download.DownloadClientService;
import com.catacumbas69.catarr.download.TorrentClient;
import com.catacumbas69.catarr.download.TorrentHealth;
import com.catacumbas69.catarr.model.DownloadClient;
import com.catacumbas69.catarr.model.ReleaseInfo;
import com.catacumbas69.catarr.parser.ParserText;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.decision.QueueView;
import com.catacumbas69.catasonarr.decision.ReleaseMatcher;
import com.catacumbas69.catasonarr.decision.RemoteEpisode;
import com.catacumbas69.catasonarr.indexers.AutomaticSearch;
import com.catacumbas69.catasonarr.media.EpisodeImporter;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.History;
import com.catacumbas69.catasonarr.model.Settings;
import com.catacumbas69.catasonarr.parser.ParsedEpisodeInfo;
import com.catacumbas69.catasonarr.parser.Parser;
import com.catacumbas69.catasonarr.service.BlocklistService;
import com.catacumbas69.catasonarr.service.CatasonarrActor;
import com.catacumbas69.catasonarr.service.FlowSubjects;
import com.catacumbas69.catasonarr.service.HistoryService;
import com.catacumbas69.catasonarr.service.SettingsService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

/**
 * Follows Catasonarr's downloads (orch.md decision 122), as Sonarr's {@code DownloadMonitoringService},
 * {@code CompletedDownloadService} and {@code FailedDownloadService}: every minute each client's torrents in the
 * {@code catasonarr} category are read and matched to their grab (or, when added by hand, to a series by name).
 * A finished torrent is imported (moved and renamed) and then removed from its client; a failed one is
 * blocklisted, removed and searched for again. This is the queue the API and the decision engine see.
 *
 * <p>Each download goes on in its grab's flow (rule EVT-9, decision 138), so the audit follows it with one
 * {@code trackingid}: {@code download.completed}, {@code download.importStarted}, {@code episodefile.imported},
 * {@code download.removed}, {@code plex.scanRequested}, {@code download.imported} (or {@code download.failed}) and,
 * last, {@code episode.downloadFinished} for each of its episodes. Their subject is the series and its episodes,
 * e.g. {@code Animal Control S05E09}; the release's title is in the details. The torrent itself is told by
 * {@link TorrentEvents} (decision 156): {@code torrent.added}, {@code torrent.completed} and {@code torrent.removed},
 * also when someone adds or deletes it in the client by hand.
 */
@Service
public class TrackedDownloadService implements QueueView {

    private static final Logger LOG = LoggerFactory.getLogger(TrackedDownloadService.class);
    private static final Duration BLOCKED_RETRY = Duration.ofMinutes(10);

    private final DownloadClientService clients;
    private final HistoryService history;
    private final Library library;
    private final ReleaseMatcher matcher;
    private final CustomFormatCalculator formats;
    private final EpisodeImporter importer;
    private final BlocklistService blocklist;
    private final SettingsService settings;
    private final AutomaticSearch search;
    private final CatarrEvents events;
    private final TorrentEvents torrentEvents;
    private final Clock clock;
    private final Map<String, TrackedDownload> tracked = new ConcurrentHashMap<>();
    private final Set<Integer> unavailable = ConcurrentHashMap.newKeySet();
    private final ReentrantLock refreshing = new ReentrantLock();
    /** The downloads being imported anyway, so one is never started twice (orch.md decision 193). */
    private final Set<String> importingAnyway = ConcurrentHashMap.newKeySet();

    /**
     * Creates the service.
     *
     * @param clients the download clients
     * @param history the history
     * @param library the series and episodes
     * @param matcher maps names to series
     * @param formats custom formats
     * @param importer imports finished downloads
     * @param blocklist the blocklist
     * @param settings completed and failed download handling
     * @param search searches again after a failure (lazy: it needs this queue)
     * @param events events
     * @param torrentEvents the torrents' own events (decision 156)
     * @param clock the time
     */
    @SuppressWarnings("checkstyle:parameternumber")
    public TrackedDownloadService(DownloadClientService clients, HistoryService history, Library library,
                                  ReleaseMatcher matcher, CustomFormatCalculator formats, EpisodeImporter importer,
                                  BlocklistService blocklist, SettingsService settings, @Lazy AutomaticSearch search,
                                  CatarrEvents events, TorrentEvents torrentEvents, Clock clock) {
        this.clients = clients;
        this.history = history;
        this.library = library;
        this.matcher = matcher;
        this.formats = formats;
        this.importer = importer;
        this.blocklist = blocklist;
        this.settings = settings;
        this.search = search;
        this.events = events;
        this.torrentEvents = torrentEvents;
        this.clock = clock;
    }

    /**
     * Reads the clients and handles finished and failed downloads, every minute (Sonarr's interval; System → Tasks,
     * orch.md decision 153). A failure is thrown: the task's run keeps it.
     *
     * @return what it did
     */
    public String scheduledRefresh() {
        return refresh() ? "Download clients read" : "A refresh was already running";
    }

    /**
     * Reads the clients now ({@code RefreshMonitoredDownloads}); skipped when a refresh is running.
     *
     * @return whether it ran
     */
    public boolean refresh() {
        if (!refreshing.tryLock()) {
            return false;
        }
        try {
            Set<String> seen = new HashSet<>();
            for (DownloadClient client : clients.all()) {
                if (!client.enable()) {
                    continue;
                }
                List<ClientItem> items;
                try {
                    items = clients.implementation(client).items(client);
                    unavailable.remove(client.id());
                } catch (RuntimeException e) {
                    if (unavailable.add(client.id())) {
                        LOG.warn("Download client {} is unavailable: {}", client.name(), e.getMessage());
                    }
                    tracked.forEach((k, t) -> {
                        if (t.item.clientId() == client.id()) {
                            seen.add(k);
                        }
                    });
                    continue;
                }
                torrentsGone(client, items);
                for (ClientItem item : items) {
                    String key = key(item.clientId(), item.downloadId());
                    seen.add(key);
                    TrackedDownload t = tracked.computeIfAbsent(key, k -> {
                        TrackedDownload created = new TrackedDownload(item);
                        map(created);
                        return created;
                    });
                    t.item = item;
                    Flow.run(t.trackingId, () -> {
                        torrentSeen(client, t);
                        process(t, client);
                    });
                }
            }
            tracked.keySet().retainAll(seen);
            return true;
        } finally {
            refreshing.unlock();
        }
    }

    /** The torrents a client no longer lists (decision 156); a failure there never stops the refresh. */
    private void torrentsGone(DownloadClient client, List<ClientItem> items) {
        try {
            torrentEvents.gone(client, items);
        } catch (RuntimeException e) {
            LOG.warn("Torrents removed from {} not checked: {}", client.name(), e.getMessage());
        }
    }

    /** A torrent as listed now (decision 156); a failure there never stops its download's handling. */
    private void torrentSeen(DownloadClient client, TrackedDownload t) {
        try {
            torrentEvents.seen(client, t);
        } catch (RuntimeException e) {
            LOG.warn("Torrent {} not checked: {}", t.item.title(), e.getMessage());
        }
    }

    /** Removes a torrent and its files from its client, and tells it (decision 156). */
    private void removeFromClient(DownloadClient client, TrackedDownload t, String reason, String actor) {
        torrentEvents.removing(client, t);
        clients.implementation(client).remove(client, t.item.downloadId(), true);
        try {
            torrentEvents.removed(client, t, reason, true, actor);
        } catch (RuntimeException e) {
            LOG.warn("Removal of {} not told: {}", t.item.title(), e.getMessage());
        }
    }

    /**
     * How many downloads need a look (orch.md decision 197): {@code needsAttention} (blocked or failed imports,
     * warnings, unknown series) and {@code stalled}.
     *
     * @return the two counts
     */
    public Map<String, Integer> attention() {
        int needs = 0;
        int stalled = 0;
        for (TrackedDownload t : all()) {
            String problem = t.problem();
            if ("stalled".equals(problem)) {
                stalled++;
            } else if (problem != null) {
                needs++;
            }
        }
        return Map.of("needsAttention", needs, "stalled", stalled);
    }

    /**
     * Why a download's torrent is where it is (orch.md decision 197): its files and their progress, its seeds and
     * peers, what its trackers answer, as its client tells it.
     *
     * @param downloadId the torrent's hash
     * @return its health
     * @throws NotFoundException if the download is not followed
     * @throws BadRequestException if its client cannot tell
     */
    public TorrentHealth health(String downloadId) {
        TrackedDownload t = find(downloadId).orElseThrow(() -> new NotFoundException("Download " + downloadId));
        DownloadClient client = clients.find(t.item.clientId())
                .orElseThrow(() -> new NotFoundException("The download's client"));
        try {
            return clients.implementation(client).health(client, t.item.downloadId());
        } catch (TorrentClient.ClientException e) {
            throw new BadRequestException(null, e.getMessage());
        }
    }

    /**
     * Starts a download's torrent at once, whatever its client's queue and limits say (orch.md decision 197):
     * qBittorrent's <i>Force resume</i>. Audited ({@code download.forceResumed}).
     *
     * @param downloadId the torrent's hash
     * @param actor who asked
     * @throws NotFoundException if the download is not followed
     * @throws BadRequestException if its client cannot
     */
    public void forceResume(String downloadId, String actor) {
        TrackedDownload t = find(downloadId).orElseThrow(() -> new NotFoundException("Download " + downloadId));
        DownloadClient client = clients.find(t.item.clientId())
                .orElseThrow(() -> new NotFoundException("The download's client"));
        Flow.run(t.trackingId, () -> {
            try {
                clients.implementation(client).forceResume(client, t.item.downloadId());
            } catch (TorrentClient.ClientException e) {
                throw new BadRequestException(null, e.getMessage());
            }
            events.action("download", "forceResumed", subject(t), actor, details(t, client));
        });
    }

    /**
     * Whether a client could not be read at the last refresh.
     *
     * @param clientId the client
     * @return whether it is unavailable
     */
    public boolean unavailable(int clientId) {
        return unavailable.contains(clientId);
    }

    /**
     * The downloads followed, oldest first; imported ones are left out.
     *
     * @return the downloads
     */
    public List<TrackedDownload> all() {
        return tracked.values().stream().filter(t -> !TrackedDownload.IMPORTED.equals(t.state))
                .sorted(Comparator.comparing((TrackedDownload t) -> t.added == null ? Instant.EPOCH : t.added))
                .toList();
    }

    /**
     * Every torrent in the clients, whatever its state (also imported and seeding), as last read.
     *
     * @return the downloads
     */
    public List<TrackedDownload> inClients() {
        return List.copyOf(tracked.values());
    }

    /**
     * Removes a torrent and its files from its client, not as a queue removal (orch.md decision 157): after the
     * episode files it gave, or its series, were deleted. Told as {@code torrent.removed}, in its flow.
     *
     * @param downloadId the torrent's hash
     * @param reason {@link TorrentEvents#REMOVED_FILE_DELETED} or {@link TorrentEvents#REMOVED_SERIES_DELETED}
     * @param actor who asked
     * @return whether it was in a client and was removed
     */
    public boolean removeTorrent(String downloadId, String reason, String actor) {
        Optional<TrackedDownload> found = find(downloadId);
        if (found.isEmpty()) {
            return false;
        }
        TrackedDownload t = found.get();
        DownloadClient client = clients.find(t.item.clientId()).orElse(null);
        if (client == null) {
            return false;
        }
        Flow.run(t.trackingId, () -> removeFromClient(client, t, reason, actor));
        tracked.remove(key(t.item.clientId(), t.item.downloadId()));
        return true;
    }

    /**
     * A download by its hash.
     *
     * @param downloadId the hash
     * @return the download, if followed
     */
    public Optional<TrackedDownload> find(String downloadId) {
        return tracked.values().stream().filter(t -> t.item.downloadId().equalsIgnoreCase(downloadId)).findFirst();
    }

    @Override
    public List<Queued> queued() {
        return tracked.values().stream().filter(t -> t.series != null)
                .filter(t -> !TrackedDownload.IMPORTED.equals(t.state) && !TrackedDownload.FAILED.equals(t.state))
                .map(t -> new Queued(t.series.id(), t.episodeIds(), t.quality, t.customFormats,
                        TrackedDownload.FAILED_PENDING.equals(t.state)))
                .toList();
    }

    /**
     * Removes a download from the queue (Sonarr's {@code DELETE /api/v3/queue/{id}}).
     *
     * @param downloadId the hash
     * @param removeFromClient also remove the torrent and its data from the client
     * @param addToBlocklist blocklist the release (and search again unless {@code skipRedownload})
     * @param skipRedownload do not search again
     * @param actor who asked
     */
    public void remove(String downloadId, boolean removeFromClient, boolean addToBlocklist, boolean skipRedownload,
                       String actor) {
        TrackedDownload t = find(downloadId).orElseThrow(() -> new NotFoundException("Download " + downloadId));
        DownloadClient client = clients.find(t.item.clientId()).orElse(null);
        Flow.run(t.trackingId, () -> {
            if (removeFromClient && client != null) {
                removeFromClient(client, t, TorrentEvents.REMOVED_MANUAL, actor);
            }
            if (addToBlocklist) {
                failed(t, client, "Manually marked as failed", skipRedownload, false, actor);
            }
            tracked.remove(key(t.item.clientId(), t.item.downloadId()));
            Map<String, Object> details = details(t, client);
            details.put("removeFromClient", removeFromClient);
            details.put("blocklist", addToBlocklist);
            details.put("skipRedownload", skipRedownload);
            events.action("queue", "removed", subject(t), actor, details);
            if (!addToBlocklist) {
                finished(t, Set.of(), "removed", actor);
            }
        });
    }

    /**
     * Marks a grab as failed (Sonarr's {@code POST /api/v3/history/failed/{id}}): blocklisted and searched again,
     * removed from its client when still there.
     *
     * @param downloadId the grab's hash
     * @param actor who asked
     */
    public void markFailed(String downloadId, String actor) {
        Optional<TrackedDownload> found = find(downloadId);
        if (found.isPresent()) {
            remove(downloadId, true, true, false, actor);
            return;
        }
        List<History> grabs = history.grabbed(downloadId);
        if (grabs.isEmpty()) {
            throw new NotFoundException("Grab " + downloadId);
        }
        History grab = grabs.get(0);
        long size = grab.data() == null ? 0 : integer(grab.data().get("size"));
        TrackedDownload t = new TrackedDownload(new ClientItem(0, null, downloadId.toUpperCase(java.util.Locale.ROOT),
                grab.sourceTitle(), null, size, 0, null, "failed", null, null, 0));
        map(t);
        Flow.run(t.trackingId, () -> failed(t, null, "Manually marked as failed", false, false, actor));
    }

    private void map(TrackedDownload t) {
        String hash = t.item.downloadId();
        List<History> grabs = history.grabbed(hash);
        if (!grabs.isEmpty()) {
            History grab = grabs.stream().max(Comparator.comparing(History::date)).orElseThrow();
            t.grabbed = true;
            t.series = library.series(grab.seriesId()).orElse(null);
            t.episodes = library.episodes(grabs.stream().map(History::episodeId).distinct().toList());
            t.quality = grab.quality();
            t.languages = grab.languages() == null ? List.of() : grab.languages();
            t.indexer = grab.data() == null ? null : grab.data().get("indexer");
            t.trackingId = grab.data() == null ? null : grab.data().get("trackingId");
            t.added = grab.date();
        } else {
            ParsedEpisodeInfo parsed = matcher.parseTitle(t.item.title(), null);
            RemoteEpisode remote = parsed == null ? null : matcher.map(parsed, 0, null, null);
            if (remote != null && remote.series != null && !remote.episodes.isEmpty()) {
                t.series = remote.series;
                t.episodes = remote.episodes;
                t.quality = parsed.quality;
                t.languages = remote.languages;
            }
            t.added = clock.instant();
        }
        if (t.trackingId == null && t.item.clientId() > 0) {
            // Added by hand: the flow it was first seen in, kept across restarts (decision 156)
            t.trackingId = torrentEvents.trackingId(t.item.clientId(), hash).orElse(null);
        }
        if (t.trackingId == null) {
            // Added by hand, or grabbed before flows (decision 138): its events still share an id of their own
            t.trackingId = Flow.newId();
        }
        if (t.series == null) {
            t.warn("Unknown series: the download could not be matched to a series in the library");
            return;
        }
        t.customFormats = formats.forTitle(t.item.title(), t.quality, t.languages, t.item.totalSize(), t.series);
        t.customFormatScore = ProfileQualities.score(library.profile(t.series), t.customFormats);
        // Already imported (Catasonarr restarted while it seeds): its completion was told then
        t.completedTold = "completed".equals(t.item.status()) && !t.episodes.isEmpty()
                && importedBefore(t).containsAll(t.episodeIds());
    }

    private void process(TrackedDownload t, DownloadClient client) {
        if (TrackedDownload.IMPORTED.equals(t.state) || TrackedDownload.FAILED.equals(t.state)) {
            return;
        }
        Settings s = settings.get();
        if ("failed".equals(t.item.status())) {
            if (!t.grabbed) {
                t.warn("Download wasn't grabbed by Catasonarr, skipping");
                return;
            }
            failed(t, client, t.item.message() == null ? "The download client reported a failure"
                    : t.item.message(), false, true, CatasonarrActor.SELF);
            return;
        }
        if ("completed".equals(t.item.status()) && !t.completedTold) {
            t.completedTold = true;
            Map<String, Object> details = details(t, client);
            details.put("size", t.item.totalSize());
            events.action("download", "completed", subject(t), CatasonarrActor.SELF, details);
        }
        if (!"completed".equals(t.item.status()) || !s.enableCompletedDownloadHandling()) {
            if (t.series != null && !TrackedDownload.IMPORT_BLOCKED.equals(t.state)) {
                t.status(TrackedDownload.OK, new ArrayList<>());
            }
            return;
        }
        if (TrackedDownload.IMPORT_BLOCKED.equals(t.state) && t.lastImport != null
                && t.lastImport.plus(BLOCKED_RETRY).isAfter(clock.instant())) {
            return;
        }
        complete(t, client);
    }

    /** Sonarr's {@code CompletedDownloadService.Check} and {@code Import}. */
    private void complete(TrackedDownload t, DownloadClient client) {
        t.lastImport = clock.instant();
        if (t.series == null) {
            t.state = TrackedDownload.IMPORT_BLOCKED;
            return;
        }
        Set<Integer> before = importedBefore(t);
        if (!before.isEmpty() && before.containsAll(t.episodeIds())) {
            t.state = TrackedDownload.IMPORTED;
            t.status(TrackedDownload.OK, new ArrayList<>());
            removeImported(t, client);
            return;
        }
        String output = t.item.outputPath();
        if (ParserText.isBlank(output)) {
            t.state = TrackedDownload.IMPORT_BLOCKED;
            t.warn("Download doesn't contain intermediate path, Skipping.");
            return;
        }
        Path path = Path.of(output);
        if (!Files.exists(path)) {
            t.state = TrackedDownload.IMPORT_BLOCKED;
            t.warn("Import failed, path does not exist or is not accessible by Catasonarr: " + output
                    + ". Ensure the path is mapped correctly.");
            return;
        }
        t.state = TrackedDownload.IMPORTING;
        Map<String, Object> starting = details(t, client);
        starting.put("path", output);
        events.action("download", "importStarted", subject(t), CatasonarrActor.SELF, starting);
        List<EpisodeImporter.Outcome> outcomes;
        try {
            outcomes = importer.importDownload(t.series, path, new EpisodeImporter.Download(t.item.downloadId(),
                    t.item.title(), client.implementation(), client.name()), CatasonarrActor.SELF);
        } catch (RuntimeException e) {
            LOG.warn("Unable to import {}: {}", t.item.title(), e.getMessage());
            t.state = TrackedDownload.IMPORT_BLOCKED;
            t.status(TrackedDownload.ERROR, List.of(new TrackedDownload.StatusMessage(t.item.title(),
                    List.of("Import failed: " + e.getMessage()))));
            return;
        }
        afterImport(t, client, output, outcomes, CatasonarrActor.SELF);
    }

    /**
     * Lists the files of a blocked download as an import sees them, for the Import anyway window (orch.md decision
     * 193).
     *
     * @param downloadId the download's hash
     * @return each video file, with its episodes, quality and rejection
     */
    public List<EpisodeImporter.Candidate> importCandidates(String downloadId) {
        TrackedDownload t = importable(downloadId);
        DownloadClient client = clients.find(t.item.clientId()).orElse(null);
        return importer.preview(t.series, Path.of(t.item.outputPath()), downloadOf(t, client));
    }

    /**
     * Starts importing the files chosen in the Import anyway window in the background, and returns at once: moving
     * gigabytes between the NAS's volumes takes minutes, longer than a request may wait (orch.md decision 193). The
     * queue shows the download importing, then imported, or blocked with why each file was not.
     *
     * @param downloadId the download's hash
     * @param choices the files chosen, with their episodes when chosen by hand
     * @param actor who chose
     * @throws BadRequestException if the download cannot be imported, or is being imported anyway already
     */
    public void startImportAnyway(String downloadId, List<EpisodeImporter.Choice> choices, String actor) {
        importable(downloadId);
        if (!importingAnyway.add(downloadId)) {
            throw new BadRequestException(null, "The download is being imported already");
        }
        LOG.info("Import anyway of {} asked by {}: {} file(s)", downloadId, actor, choices.size());
        Thread.ofPlatform().name("import-anyway").daemon(true).start(() -> {
            try {
                List<EpisodeImporter.Outcome> outcomes = importAnyway(downloadId, choices, actor);
                LOG.info("Import anyway of {} done: {} imported, {} not", downloadId,
                        outcomes.stream().filter(EpisodeImporter.Outcome::imported).count(),
                        outcomes.stream().filter(o -> !o.imported()
                                && !EpisodeImporter.NOT_CHOSEN.equals(o.rejection())).count());
            } catch (RuntimeException e) {
                LOG.warn("Import anyway of {} failed: {}", downloadId, e.getMessage());
            } finally {
                importingAnyway.remove(downloadId);
            }
        });
    }

    /**
     * Imports the files chosen in the Import anyway window, whatever the import rejected them for (orch.md decision
     * 193), then goes on as after any import: imported when every episode is, removed from the client if it says so.
     * Waits for a refresh that is running, so a file is never imported twice.
     *
     * @param downloadId the download's hash
     * @param choices the files chosen, with their episodes when chosen by hand
     * @param actor who chose
     * @return what happened to each file
     */
    public List<EpisodeImporter.Outcome> importAnyway(String downloadId, List<EpisodeImporter.Choice> choices,
                                                      String actor) {
        refreshing.lock();
        try {
            TrackedDownload t = importable(downloadId);
            DownloadClient client = clients.find(t.item.clientId())
                    .orElseThrow(() -> new NotFoundException("The download's client"));
            List<List<EpisodeImporter.Outcome>> result = new ArrayList<>();
            Flow.run(t.trackingId, () -> {
                t.lastImport = clock.instant();
                t.state = TrackedDownload.IMPORTING;
                Map<String, Object> starting = details(t, client);
                starting.put("path", t.item.outputPath());
                starting.put("files", choices.stream().map(EpisodeImporter.Choice::file).toList());
                starting.put("anyway", true);
                events.action("download", "importStarted", subject(t), actor, starting);
                List<EpisodeImporter.Outcome> outcomes;
                try {
                    outcomes = importer.importChosen(t.series, Path.of(t.item.outputPath()), downloadOf(t, client),
                            choices, actor);
                } catch (RuntimeException e) {
                    LOG.warn("Unable to import {} anyway: {}", t.item.title(), e.getMessage());
                    t.state = TrackedDownload.IMPORT_BLOCKED;
                    throw e;
                }
                afterImport(t, client, t.item.outputPath(), outcomes, actor);
                result.add(outcomes);
            });
            return result.isEmpty() ? List.of() : result.get(0);
        } finally {
            refreshing.unlock();
        }
    }

    /** A followed download that has finished, has a series and whose files Catasonarr can see. */
    private TrackedDownload importable(String downloadId) {
        TrackedDownload t = find(downloadId).orElseThrow(() -> new NotFoundException("Download " + downloadId));
        if (t.series == null) {
            throw new BadRequestException(null, "The download is not matched to a series");
        }
        if (!"completed".equals(t.item.status())) {
            throw new BadRequestException(null, "The download has not finished");
        }
        if (ParserText.isBlank(t.item.outputPath()) || !Files.exists(Path.of(t.item.outputPath()))) {
            throw new BadRequestException(null, "Catasonarr cannot see the download's files: " + t.item.outputPath());
        }
        return t;
    }

    private static EpisodeImporter.Download downloadOf(TrackedDownload t, DownloadClient client) {
        return new EpisodeImporter.Download(t.item.downloadId(), t.item.title(),
                client == null ? null : client.implementation(), client == null ? null : client.name());
    }

    /** After an import: imported when every episode is (and removed from the client if it says so), else blocked. */
    private void afterImport(TrackedDownload t, DownloadClient client, String output,
                             List<EpisodeImporter.Outcome> outcomes, String actor) {
        Set<Integer> imported = importedBefore(t);
        outcomes.stream().filter(EpisodeImporter.Outcome::imported).forEach(o -> imported.addAll(o.episodeIds()));
        boolean everyFileDone = !outcomes.isEmpty() && outcomes.stream().allMatch(o -> o.imported() || o.sample()
                || o.rejection() != null && o.rejection().startsWith("Episode file already imported"));
        boolean all = !imported.isEmpty() && (imported.containsAll(t.episodeIds()) || everyFileDone);
        if (all) {
            t.state = TrackedDownload.IMPORTED;
            t.status(TrackedDownload.OK, new ArrayList<>());
            removeImported(t, client);
            Map<String, Object> details = details(t, client);
            details.put("importedEpisodeIds", new ArrayList<>(imported));
            details.put("removed", client.removeCompletedDownloads());
            events.action("download", "imported", subject(t), actor, details);
            finished(t, imported, "imported", actor);
            return;
        }
        t.state = TrackedDownload.IMPORT_BLOCKED;
        List<TrackedDownload.StatusMessage> messages = new ArrayList<>();
        if (outcomes.isEmpty()) {
            messages.add(new TrackedDownload.StatusMessage(t.item.title(),
                    List.of("No files found are eligible for import in " + output)));
        }
        for (EpisodeImporter.Outcome o : outcomes) {
            if (!o.imported() && !o.sample() && !EpisodeImporter.NOT_CHOSEN.equals(o.rejection())) {
                messages.add(new TrackedDownload.StatusMessage(o.path().getFileName().toString(),
                        List.of(o.rejection())));
            }
        }
        if (messages.isEmpty()) {
            messages.add(new TrackedDownload.StatusMessage(t.item.title(), List.of("One or more episodes expected"
                    + " in this release were not imported or missing from the release")));
        }
        t.status(TrackedDownload.WARNING, messages);
    }

    /** The episodes already imported from this download since it was grabbed (Sonarr's import history). */
    private Set<Integer> importedBefore(TrackedDownload t) {
        Instant grabbedAt = t.added == null ? Instant.EPOCH : t.added;
        Set<Integer> imported = new HashSet<>();
        history.byDownloadId(t.item.downloadId()).stream()
                .filter(h -> HistoryService.DOWNLOAD_FOLDER_IMPORTED.equals(h.eventType()))
                .filter(h -> !h.date().isBefore(grabbedAt)).forEach(h -> imported.add(h.episodeId()));
        return imported;
    }

    /** Removes an imported torrent and its data from its client, when the client says so. */
    private void removeImported(TrackedDownload t, DownloadClient client) {
        if (!client.removeCompletedDownloads()) {
            return;
        }
        try {
            removeFromClient(client, t, TorrentEvents.REMOVED_IMPORTED, CatasonarrActor.SELF);
            events.action("download", "removed", subject(t), CatasonarrActor.SELF, details(t, client));
        } catch (RuntimeException e) {
            LOG.warn("Imported {}, but unable to remove it from {}: {}", t.item.title(), client.name(),
                    e.getMessage());
        }
    }

    /** The subject of the download's events: the series and its episodes, or the release when not matched. */
    private static String subject(TrackedDownload t) {
        return t.series == null ? t.item.title() : FlowSubjects.subject(t.series.title(), t.episodes);
    }

    /** What every event of the download keeps. */
    private static Map<String, Object> details(TrackedDownload t, DownloadClient client) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("release", t.item.title());
        details.put("seriesId", t.series == null ? null : t.series.id());
        details.put("episodeIds", t.episodeIds());
        details.put("downloadId", t.item.downloadId());
        details.put("downloadClient", client == null ? null : client.name());
        return details;
    }

    /**
     * The end of the flow for each of the download's episodes (decision 138): {@code episode.downloadFinished}, with
     * {@code imported} for those imported, and the download's outcome ({@code failed}, {@code removed}) or
     * {@code notImported} for the others.
     */
    private void finished(TrackedDownload t, Set<Integer> imported, String outcome, String actor) {
        if (t.series == null) {
            return;
        }
        for (Episode e : t.episodes) {
            boolean done = imported.contains(e.id());
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("seriesId", t.series.id());
            details.put("episodeId", e.id());
            details.put("release", t.item.title());
            details.put("downloadId", t.item.downloadId());
            details.put("outcome", done ? "imported" : "imported".equals(outcome) ? "notImported" : outcome);
            events.action("episode", "downloadFinished", FlowSubjects.subject(t.series.title(), List.of(e)), actor,
                    details);
        }
    }

    /** Sonarr's {@code FailedDownloadService}: history, blocklist, removal and a new search. */
    private void failed(TrackedDownload t, DownloadClient client, String message, boolean skipRedownload,
                        boolean removeFromClient, String actor) {
        t.state = TrackedDownload.FAILED_PENDING;
        List<History> grabs = history.grabbed(t.item.downloadId());
        Map<String, String> grab = grabs.stream().map(History::data).filter(Objects::nonNull).findFirst()
                .orElse(Map.of());
        if (t.series != null) {
            Map<String, String> data = new LinkedHashMap<>();
            data.put("message", message);
            data.put("downloadClient", client == null ? null : client.implementation());
            data.put("downloadClientName", client == null ? null : client.name());
            data.put("indexer", grab.get("indexer"));
            data.put("releaseGroup", grab.get("releaseGroup"));
            data.put("size", String.valueOf(t.item.totalSize()));
            history.record(HistoryService.DOWNLOAD_FAILED, t.series.id(), t.episodeIds(), t.item.title(), t.quality,
                    t.languages, t.item.downloadId(), data);
            ReleaseInfo release = new ReleaseInfo(grab.get("guid"), grabs.isEmpty() ? t.item.title()
                    : grabs.get(0).sourceTitle(), t.item.totalSize(), grab.get("downloadUrl"), null,
                    t.item.downloadId(), grab.get("nzbInfoUrl"), 0, grab.get("indexer"), 0, 0, grab.get("imdbId"),
                    grab.get("publishedDate") == null ? null : Instant.parse(grab.get("publishedDate")), null, null,
                    integer(grab.get("indexerFlags")));
            blocklist.block(t.series.id(), t.episodeIds(), release, t.quality, t.languages,
                    integer(grab.get("releaseType")), message, actor);
        }
        if (removeFromClient && client != null && client.removeFailedDownloads()) {
            try {
                removeFromClient(client, t, TorrentEvents.REMOVED_FAILED, actor);
            } catch (RuntimeException e) {
                LOG.warn("Unable to remove the failed {} from {}: {}", t.item.title(), client.name(), e.getMessage());
            }
        }
        t.state = TrackedDownload.FAILED;
        t.status(TrackedDownload.ERROR, List.of(new TrackedDownload.StatusMessage(t.item.title(), List.of(message))));
        Map<String, Object> failure = details(t, client);
        failure.put("message", message);
        events.action("download", "failed", subject(t), actor, failure);
        finished(t, Set.of(), "failed", actor);
        LOG.info("Download {} failed: {}", t.item.title(), message);
        Settings s = settings.get();
        boolean interactive = "InteractiveSearch".equals(grab.get("releaseSource"));
        if (skipRedownload || t.series == null || t.episodes.isEmpty() || !s.autoRedownloadFailed()
                || interactive && !s.autoRedownloadFailedFromInteractiveSearch()) {
            return;
        }
        int seriesId = t.series.id();
        List<Integer> ids = t.episodeIds();
        ParsedEpisodeInfo parsed = Parser.parseTitle(t.item.title());
        boolean season = parsed != null && parsed.fullSeason;
        int seasonNumber = t.episodes.get(0).seasonNumber();
        String subject = subject(t);
        String failedFlow = t.trackingId;
        // The new search is a new request, so a new flow; it names the failed one (decision 138)
        Thread.ofVirtual().name("redownload").start(() -> Flow.run(Flow.newId(), () -> {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("seriesId", seriesId);
            details.put("episodeIds", ids);
            details.put("reason", "redownloadFailed");
            details.put("failedTrackingId", failedFlow);
            events.action("search", "started", subject, CatasonarrActor.SELF, details);
            try {
                AutomaticSearch.Result r = season ? search.seasonSearch(seriesId, seasonNumber, CatasonarrActor.SELF)
                        : search.episodeSearch(ids, CatasonarrActor.SELF);
                details.put("outcome", "completed");
                details.put("message", r == null ? "" : r.message());
                LOG.info("Searched again after the failure of {}: {}", t.item.title(), r == null ? "" : r.message());
            } catch (RuntimeException e) {
                details.put("outcome", "failed");
                details.put("message", String.valueOf(e.getMessage()));
                LOG.warn("Unable to search again after {}: {}", t.item.title(), e.getMessage());
            }
            events.action("search", "finished", subject, CatasonarrActor.SELF, details);
        }));
    }

    private static String key(int clientId, String hash) {
        return clientId + ":" + hash.toUpperCase(java.util.Locale.ROOT);
    }

    private static int integer(String s) {
        Integer n = ParserText.tryParseInt(s);
        return n == null ? 0 : n;
    }
}
