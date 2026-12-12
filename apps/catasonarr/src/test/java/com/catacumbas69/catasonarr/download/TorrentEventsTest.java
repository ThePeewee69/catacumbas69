package com.catacumbas69.catasonarr.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.download.ClientItem;
import com.catacumbas69.catarr.download.DownloadClientService;
import com.catacumbas69.catarr.download.TorrentClient;
import com.catacumbas69.catarr.download.TorrentLedger;
import com.catacumbas69.catarr.model.DownloadClient;
import com.catacumbas69.catarr.model.KnownTorrent;
import com.catacumbas69.catarr.model.TorrentFile;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Decision 156: each torrent is told once as added, completed and removed, in its flow, with its files. */
class TorrentEventsTest {

    private static final String HASH = "ABC123";
    private static final String NAME = "Show.S01E01.1080p.WEB.h264-GRP";

    /** One event told, with the flow it was told in. */
    private record Told(String type, String subject, String actor, String trackingId, Map<String, Object> details) {
    }

    /** The ledger, in memory. */
    private static final class MemoryLedger extends TorrentLedger {

        private final Map<String, KnownTorrent> torrents = new LinkedHashMap<>();

        MemoryLedger() {
            super(null);
        }

        @Override
        public Optional<KnownTorrent> find(int clientId, String hash) {
            return Optional.ofNullable(torrents.get(KnownTorrent.id(clientId, hash)));
        }

        @Override
        public List<KnownTorrent> ofClient(int clientId) {
            return torrents.values().stream().filter(t -> t.clientId() == clientId).toList();
        }

        @Override
        public void save(KnownTorrent torrent) {
            torrents.put(torrent.id(), torrent);
        }

        @Override
        public void delete(int clientId, String hash) {
            torrents.remove(KnownTorrent.id(clientId, hash));
        }
    }

    /** A clock that can be moved on. */
    private static final class MovingClock extends Clock {

        private Instant now = Instant.parse("2026-12-08T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MemoryLedger ledger = new MemoryLedger();
    private final DownloadClientService clients = mock(DownloadClientService.class);
    private final TorrentClient torrents = mock(TorrentClient.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final DownloadClient client = mock(DownloadClient.class);
    private final MovingClock clock = new MovingClock();
    private final List<Told> told = new ArrayList<>();
    private TorrentEvents service;

    @BeforeEach
    void setUp() {
        when(client.id()).thenReturn(1);
        when(client.name()).thenReturn("qBittorrent");
        when(client.implementation()).thenReturn("QBittorrent");
        when(clients.implementation(client)).thenReturn(torrents);
        when(torrents.files(client, HASH)).thenReturn(List.of(new TorrentFile(NAME + "/a.mkv", 900)));
        doAnswer(i -> told.add(new Told(i.getArgument(0) + "." + i.getArgument(1), i.getArgument(2),
                i.getArgument(3), Flow.current(), i.getArgument(4)))).when(events)
                .action(anyString(), anyString(), anyString(), anyString(), anyMap());
        service = new TorrentEvents(ledger, clients, events, clock);
    }

    @Test
    void aGrab_isToldAdded_inItsFlow_withTheFilesOfItsTorrentFile() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("subject", "Show S01E01");
        metadata.put("indexer", "TheRARBG (Jackett)");
        metadata.put("quality", "WEBDL-1080p v1");

        Flow.run("flow-1", () -> service.grabbed(client, HASH, NAME, torrentFile(), metadata, "hugo"));

        assertThat(told).hasSize(1);
        Told added = told.get(0);
        assertThat(added.type()).isEqualTo("torrent.added");
        assertThat(added.subject()).isEqualTo("Show S01E01");
        assertThat(added.actor()).isEqualTo("hugo");
        assertThat(added.trackingId()).isEqualTo("flow-1");
        assertThat(added.details()).containsEntry("torrent", NAME).containsEntry("downloadId", HASH)
                .containsEntry("indexer", "TheRARBG (Jackett)").containsEntry("source", "catasonarr")
                .containsEntry("files", List.of(Map.of("path", "Show/a.mkv", "size", 700L),
                        Map.of("path", "Show/b.srt", "size", 3L)))
                .doesNotContainKey("subject");
        assertThat(ledger.find(1, HASH)).get().extracting(KnownTorrent::trackingId).isEqualTo("flow-1");
    }

    @Test
    void aTorrentAddedByHand_isToldAdded_withTheFilesItsClientLists() {
        TrackedDownload t = download("downloading", false, "flow-2");

        Flow.run("flow-2", () -> service.seen(client, t));
        Flow.run("flow-2", () -> service.seen(client, t));

        assertThat(told).extracting(Told::type).containsExactly("torrent.added");
        assertThat(told.get(0).details()).containsEntry("source", "outside")
                .containsEntry("files", List.of(Map.of("path", NAME + "/a.mkv", "size", 900L)));
        assertThat(told.get(0).trackingId()).isEqualTo("flow-2");
        assertThat(service.trackingId(1, HASH)).contains("flow-2");
    }

    @Test
    void aGrabFromBeforeTheLedger_isKeptWithoutBeingTold() {
        service.seen(client, download("completed", true, "flow-3"));

        assertThat(told).isEmpty();
        assertThat(ledger.find(1, HASH)).isPresent();
    }

    @Test
    void theCompletion_isToldOnce() {
        Flow.run("flow-4", () -> service.grabbed(client, HASH, NAME, null, Map.of(), "catasonarr"));
        TrackedDownload t = download("completed", true, "flow-4");

        Flow.run("flow-4", () -> service.seen(client, t));
        Flow.run("flow-4", () -> service.seen(client, t));

        assertThat(told).extracting(Told::type).containsExactly("torrent.added", "torrent.completed");
        assertThat(told.get(1).details()).containsEntry("outputPath", "/downloads/" + NAME)
                .containsEntry("files", List.of(Map.of("path", NAME + "/a.mkv", "size", 900L)));
    }

    @Test
    void aTorrentDeletedInTheClient_isToldRemovedOutside_inItsFlow() {
        Flow.run("flow-5", () -> service.grabbed(client, HASH, NAME, null, Map.of(), "catasonarr"));
        service.gone(client, List.of());
        assertThat(told).extracting(Told::type).containsExactly("torrent.added"); // just given: may not be listed yet

        clock.now = clock.now.plus(Duration.ofMinutes(10));
        service.gone(client, List.of());

        assertThat(told).extracting(Told::type).containsExactly("torrent.added", "torrent.removed");
        assertThat(told.get(1).details()).containsEntry("reason", "removedOutside");
        assertThat(told.get(1).trackingId()).isEqualTo("flow-5");
        assertThat(ledger.find(1, HASH)).isEmpty();
    }

    @Test
    void aRemovalByCatasonarr_isToldOnce_andNotAgainAsDeletedOutside() {
        Flow.run("flow-6", () -> service.grabbed(client, HASH, NAME, null, Map.of(), "catasonarr"));
        TrackedDownload t = download("completed", true, "flow-6");

        Flow.run("flow-6", () -> service.removed(client, t, TorrentEvents.REMOVED_MANUAL, true, "hugo"));
        clock.now = clock.now.plus(Duration.ofMinutes(6));
        service.gone(client, List.of());
        service.seen(client, t); // still listed by a refresh that read the client before the removal

        assertThat(told).extracting(Told::type).containsExactly("torrent.added", "torrent.removed");
        assertThat(told.get(1).details()).containsEntry("reason", "manual").containsEntry("deleteData", true);
        assertThat(told.get(1).actor()).isEqualTo("hugo");
    }

    private TrackedDownload download(String status, boolean grabbed, String trackingId) {
        TrackedDownload t = new TrackedDownload(new ClientItem(1, "qBittorrent", HASH, NAME, "catasonarr", 900,
                0, null, status, null, "/downloads/" + NAME, 1.5));
        t.grabbed = grabbed;
        t.trackingId = trackingId;
        return t;
    }

    /** A .torrent of two files, in the folder {@code Show}. */
    private static byte[] torrentFile() {
        String info = "d5:filesld6:lengthi700e4:pathl5:a.mkveed6:lengthi3e4:pathl5:b.srteee4:name4:Showe";
        return ("d8:announce3:url4:info" + info + "e").getBytes(StandardCharsets.ISO_8859_1);
    }
}
