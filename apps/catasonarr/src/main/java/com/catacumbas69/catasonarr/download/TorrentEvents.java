package com.catacumbas69.catasonarr.download;

import com.catacumbas69.catarr.download.ClientItem;
import com.catacumbas69.catarr.download.DownloadClientService;
import com.catacumbas69.catarr.download.TorrentFiles;
import com.catacumbas69.catarr.download.TorrentLedger;
import com.catacumbas69.catarr.model.DownloadClient;
import com.catacumbas69.catarr.model.KnownTorrent;
import com.catacumbas69.catarr.model.TorrentFile;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catasonarr.service.CatasonarrActor;
import com.catacumbas69.catasonarr.service.FlowSubjects;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * What happens to the torrents in the download clients, told as events (orch.md decision 156):
 * {@code torrent.added} (grabbed by Catasonarr, or put in the {@code catasonarr} category by hand),
 * {@code torrent.completed} (all of it downloaded) and {@code torrent.removed} (by Catasonarr after the import, a
 * failure or a removal from the queue, or deleted in the client by hand). Each carries the torrent's name and files,
 * the client, the indexer, the release, its quality, series and episodes, and goes in the torrent's flow
 * ({@code trackingid}, rule EVT-9): its grab's, or one of its own when added by hand. Each is told once: the
 * torrents are kept in {@link TorrentLedger}, so a restart neither repeats nor misses one.
 */
@Component
public class TorrentEvents {

    /** Grabbed by Catasonarr. */
    public static final String SOURCE_CATASONARR = "catasonarr";
    /** Put in the category in the client by hand. */
    public static final String SOURCE_OUTSIDE = "outside";
    /** Already in the client, from a grab, when Catasonarr began to keep the torrents: not told. */
    public static final String SOURCE_BEFORE = "before";

    /** Removed by Catasonarr after its import (the client's "remove completed"). */
    public static final String REMOVED_IMPORTED = "imported";
    /** Removed by Catasonarr after it failed. */
    public static final String REMOVED_FAILED = "failed";
    /** Removed from the queue by someone. */
    public static final String REMOVED_MANUAL = "manual";
    /** Deleted in the client, not by Catasonarr. */
    public static final String REMOVED_OUTSIDE = "removedOutside";
    /** Removed with the episode files it gave, which were deleted (decision 157). */
    public static final String REMOVED_FILE_DELETED = "episodeFileDeleted";
    /** Removed with its series, deleted with its files (decision 157). */
    public static final String REMOVED_SERIES_DELETED = "seriesDeleted";

    private static final Logger LOG = LoggerFactory.getLogger(TorrentEvents.class);
    /** How long a torrent Catasonarr removed is not taken for one added or deleted by hand. */
    private static final Duration JUST_REMOVED = Duration.ofMinutes(10);
    /** How long a client may take to list a torrent just given to it before its absence counts. */
    private static final Duration JUST_ADDED = Duration.ofMinutes(5);

    private final TorrentLedger ledger;
    private final DownloadClientService clients;
    private final CatarrEvents events;
    private final Clock clock;
    private final Map<String, Instant> justRemoved = new ConcurrentHashMap<>();

    /**
     * Creates the publisher.
     *
     * @param ledger the torrents known
     * @param clients the download clients
     * @param events events
     * @param clock the time
     */
    public TorrentEvents(TorrentLedger ledger, DownloadClientService clients, CatarrEvents events, Clock clock) {
        this.ledger = ledger;
        this.clients = clients;
        this.events = events;
        this.clock = clock;
    }

    /**
     * A torrent Catasonarr just gave its client: kept, and {@code torrent.added} told in the grab's flow.
     *
     * @param client the client
     * @param hash the torrent's hash
     * @param name the release's name
     * @param torrentFile the .torrent file, or {@code null} for a magnet link (its files come later)
     * @param metadata the release, indexer, quality, series and episodes, and {@code subject}
     * @param actor who grabbed it
     */
    public void grabbed(DownloadClient client, String hash, String name, byte[] torrentFile,
                        Map<String, Object> metadata, String actor) {
        List<TorrentFile> files = torrentFile == null ? List.of() : TorrentFiles.files(torrentFile);
        KnownTorrent known = new KnownTorrent(KnownTorrent.id(client.id(), hash), client.id(), upper(hash), name,
                SOURCE_CATASONARR, Flow.current(), clock.instant(), null, files, new LinkedHashMap<>(metadata));
        ledger.save(known);
        tell("added", known, client, null, Map.of(), actor);
    }

    /**
     * A torrent as its client lists it now, at each refresh, in its download's flow: kept and told as
     * {@code torrent.added} when it was put there by hand, told as {@code torrent.completed} when it is complete;
     * its files are read once they are known.
     *
     * @param client the client
     * @param t the download
     */
    public void seen(DownloadClient client, TrackedDownload t) {
        ClientItem item = t.item;
        if (justRemoved(client.id(), item.downloadId())) {
            return;
        }
        boolean complete = "completed".equals(item.status());
        KnownTorrent known = ledger.find(client.id(), item.downloadId()).orElse(null);
        if (known == null) {
            String source = t.grabbed ? SOURCE_BEFORE : SOURCE_OUTSIDE;
            known = new KnownTorrent(KnownTorrent.id(client.id(), item.downloadId()), client.id(),
                    upper(item.downloadId()), item.title(), source, t.trackingId, clock.instant(),
                    complete && t.grabbed ? clock.instant() : null, files(client, item), metadata(t));
            ledger.save(known);
            if (SOURCE_OUTSIDE.equals(source)) {
                tell("added", known, client, item, Map.of(), CatasonarrActor.SELF);
            }
        } else if (known.files() == null || known.files().isEmpty()) {
            List<TorrentFile> files = files(client, item);
            if (!files.isEmpty()) {
                known = known.withFiles(files);
                ledger.save(known);
            }
        }
        if (complete && known.completed() == null) {
            known = known.completedAt(clock.instant());
            ledger.save(known);
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("outputPath", item.outputPath());
            extra.put("ratio", item.seedRatio());
            extra.put("addedAt", String.valueOf(known.added()));
            tell("completed", known, client, item, extra, CatasonarrActor.SELF);
        }
    }

    /**
     * Before Catasonarr removes a torrent from its client: its files are read while it is still there.
     *
     * @param client the client
     * @param t the download
     */
    public void removing(DownloadClient client, TrackedDownload t) {
        ledger.find(client.id(), t.item.downloadId()).filter(k -> k.files() == null || k.files().isEmpty())
                .ifPresent(k -> {
                    List<TorrentFile> files = files(client, t.item);
                    if (!files.isEmpty()) {
                        ledger.save(k.withFiles(files));
                    }
                });
    }

    /**
     * Catasonarr removed a torrent from its client: forgotten, and {@code torrent.removed} told.
     *
     * @param client the client
     * @param t the download
     * @param reason {@link #REMOVED_IMPORTED}, {@link #REMOVED_FAILED} or {@link #REMOVED_MANUAL}
     * @param deleteData whether its files were deleted too
     * @param actor who removed it
     */
    public void removed(DownloadClient client, TrackedDownload t, String reason, boolean deleteData, String actor) {
        String hash = t.item.downloadId();
        justRemoved.put(KnownTorrent.id(client.id(), hash), clock.instant());
        KnownTorrent known = ledger.find(client.id(), hash).orElseGet(() -> new KnownTorrent(
                KnownTorrent.id(client.id(), hash), client.id(), upper(hash), t.item.title(), SOURCE_BEFORE,
                t.trackingId, null, null, List.of(), metadata(t)));
        ledger.delete(client.id(), hash);
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("reason", reason);
        extra.put("deleteData", deleteData);
        extra.put("ratio", t.item.seedRatio());
        tell("removed", known, client, t.item, extra, actor);
    }

    /**
     * The torrents a client no longer lists, though Catasonarr did not remove them: deleted there by hand. Each is
     * forgotten and told as {@code torrent.removed} ({@link #REMOVED_OUTSIDE}) in its flow.
     *
     * @param client the client, read just now
     * @param items what it lists
     */
    public void gone(DownloadClient client, Collection<ClientItem> items) {
        Set<String> listed = items.stream().map(i -> KnownTorrent.id(client.id(), i.downloadId()))
                .collect(Collectors.toSet());
        Instant now = clock.instant();
        for (KnownTorrent known : ledger.ofClient(client.id())) {
            if (listed.contains(known.id())
                    || known.added() != null && known.added().plus(JUST_ADDED).isAfter(now)) {
                continue;
            }
            ledger.delete(client.id(), known.hash());
            if (justRemoved(client.id(), known.hash())) {
                continue;
            }
            Flow.run(known.trackingId(), () -> tell("removed", known, client, null,
                    Map.of("reason", REMOVED_OUTSIDE), CatasonarrActor.SELF));
        }
    }

    /**
     * The flow of a torrent added by hand, kept across restarts.
     *
     * @param clientId its client
     * @param hash its hash
     * @return its {@code trackingid}, if known
     */
    public Optional<String> trackingId(int clientId, String hash) {
        return ledger.find(clientId, hash).map(KnownTorrent::trackingId);
    }

    private void tell(String action, KnownTorrent known, DownloadClient client, ClientItem item,
                      Map<String, Object> extra, String actor) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("torrent", item == null ? known.name() : item.title());
        details.put("downloadId", known.hash());
        details.put("files", known.files() == null ? List.of() : known.files().stream()
                .map(f -> Map.of("path", f.path(), "size", f.size())).toList());
        details.put("downloadClient", client.name());
        details.put("downloadClientImplementation", client.implementation());
        if (item != null) {
            details.put("category", item.category());
            details.put("size", item.totalSize());
        }
        details.put("source", known.source());
        Map<String, Object> metadata = known.metadata() == null ? Map.of() : known.metadata();
        metadata.forEach((k, v) -> {
            if (!"subject".equals(k)) {
                details.putIfAbsent(k, v);
            }
        });
        details.putAll(extra);
        Object subject = metadata.get("subject");
        events.action("torrent", action, subject == null ? known.name() : subject.toString(), actor, details);
    }

    private List<TorrentFile> files(DownloadClient client, ClientItem item) {
        if ("queued".equals(item.status())) {
            return List.of(); // a magnet link may still wait for its metadata
        }
        try {
            return clients.implementation(client).files(client, item.downloadId());
        } catch (RuntimeException e) {
            LOG.debug("Files of {} not read from {}: {}", item.title(), client.name(), e.getMessage());
            return List.of();
        }
    }

    private boolean justRemoved(int clientId, String hash) {
        Instant now = clock.instant();
        justRemoved.values().removeIf(when -> when.plus(JUST_REMOVED).isBefore(now));
        return justRemoved.containsKey(KnownTorrent.id(clientId, hash));
    }

    /** What the events of a download repeat, from what Catasonarr knows of it. */
    static Map<String, Object> metadata(TrackedDownload t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("subject", t.series == null ? t.item.title() : FlowSubjects.subject(t.series.title(), t.episodes));
        m.put("release", t.item.title());
        m.put("indexer", t.indexer);
        m.put("quality", t.quality == null ? null : t.quality.toString());
        m.put("customFormatScore", t.customFormatScore);
        m.put("seriesId", t.series == null ? null : t.series.id());
        m.put("series", t.series == null ? null : t.series.title());
        m.put("episodeIds", t.episodeIds());
        return m;
    }

    private static String upper(String hash) {
        return hash.toUpperCase(java.util.Locale.ROOT);
    }
}
