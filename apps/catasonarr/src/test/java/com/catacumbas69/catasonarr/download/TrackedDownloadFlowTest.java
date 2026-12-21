package com.catacumbas69.catasonarr.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.download.ClientItem;
import com.catacumbas69.catarr.download.DownloadClientService;
import com.catacumbas69.catarr.download.QBittorrentClient;
import com.catacumbas69.catarr.download.TorrentClient;
import com.catacumbas69.catarr.download.TorrentHealth;
import com.catacumbas69.catarr.model.DownloadClient;
import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.decision.ReleaseMatcher;
import com.catacumbas69.catasonarr.indexers.AutomaticSearch;
import com.catacumbas69.catasonarr.media.EpisodeImporter;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.History;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.model.Settings;
import com.catacumbas69.catasonarr.service.BlocklistService;
import com.catacumbas69.catasonarr.service.CatasonarrActor;
import com.catacumbas69.catasonarr.service.HistoryService;
import com.catacumbas69.catasonarr.service.SettingsService;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Decision 138: a download's events carry its grab's flow, in order, and end with each episode's. */
class TrackedDownloadFlowTest {

    private static final String HASH = "ABC123";
    private static final String RELEASE = "Animal.Control.S05E09.1080p.WEB.h264-GRP";

    /** One event told, with the flow it was told in. */
    private record Told(String type, String subject, String trackingId, Map<String, Object> details) {
    }

    @TempDir
    Path folder;

    private final DownloadClientService clients = mock(DownloadClientService.class);
    private final TorrentClient torrents = mock(TorrentClient.class);
    private final HistoryService history = mock(HistoryService.class);
    private final Library library = mock(Library.class);
    private final EpisodeImporter importer = mock(EpisodeImporter.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final Settings values = mock(Settings.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final TorrentEvents torrentEvents = mock(TorrentEvents.class);
    private final DownloadClient client = mock(DownloadClient.class);
    private final Series series = mock(Series.class);
    private final Episode episode = new Episode(9, 7, 0, 5, 9, null, "Pilot", null, null, null, 30, true, List.of(), 0);
    private final List<Told> told = new ArrayList<>();
    private TrackedDownloadService service;

    @BeforeEach
    void setUp() {
        when(client.id()).thenReturn(1);
        when(client.name()).thenReturn("qBittorrent");
        when(client.implementation()).thenReturn("QBittorrent");
        when(client.enable()).thenReturn(true);
        when(client.removeCompletedDownloads()).thenReturn(true);
        when(clients.all()).thenReturn(List.of(client));
        when(clients.implementation(client)).thenReturn(torrents);
        when(series.id()).thenReturn(7);
        when(series.title()).thenReturn("Animal Control");
        when(library.series(7)).thenReturn(java.util.Optional.of(series));
        when(library.episodes(List.of(9))).thenReturn(List.of(episode));
        when(library.profile(series)).thenReturn(mock(QualityProfile.class));
        when(settings.get()).thenReturn(values);
        when(values.enableCompletedDownloadHandling()).thenReturn(true);
        doAnswer(i -> told.add(new Told(i.getArgument(0) + "." + i.getArgument(1), i.getArgument(2), Flow.current(),
                i.getArgument(4)))).when(events).action(anyString(), anyString(), anyString(), anyString(), anyMap());
        CustomFormatCalculator formats = mock(CustomFormatCalculator.class);
        when(formats.forTitle(any(), any(), anyList(), anyLong(), any())).thenReturn(List.of());
        service = new TrackedDownloadService(clients, history, library, mock(ReleaseMatcher.class), formats, importer,
                mock(BlocklistService.class), settings, mock(AutomaticSearch.class), events, torrentEvents,
                Clock.fixed(Instant.parse("2026-12-01T21:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void imported_tellsEachStepInTheGrabsFlow_andEndsWithTheEpisode() {
        grabbedIn("flow-1");
        when(torrents.items(client)).thenReturn(List.of(item("completed")));
        when(importer.importDownload(eq(series), eq(folder), any(), anyString())).thenReturn(List.of(
                new EpisodeImporter.Outcome(folder.resolve("a.mkv"), List.of(9), "/tv/a.mkv", null, false)));

        service.refresh();
        service.refresh();

        assertThat(told).extracting(Told::type).containsExactly("download.completed", "download.importStarted",
                "download.removed", "download.imported", "episode.downloadFinished");
        assertThat(told).allSatisfy(t -> {
            assertThat(t.trackingId()).isEqualTo("flow-1");
            assertThat(t.subject()).isEqualTo("Animal Control S05E09");
        });
        assertThat(told.get(0).details()).containsEntry("release", RELEASE).containsEntry("downloadId", HASH);
        assertThat(told.get(4).details()).containsEntry("episodeId", 9).containsEntry("outcome", "imported");
        verify(torrents).remove(client, HASH, true);
        assertThat(Flow.current()).isNull();
    }

    @Test
    void theTorrent_isToldAsSeen_andRemovedAfterItsImport() {
        grabbedIn("flow-4");
        when(torrents.items(client)).thenReturn(List.of(item("completed")));
        when(importer.importDownload(eq(series), eq(folder), any(), anyString())).thenReturn(List.of(
                new EpisodeImporter.Outcome(folder.resolve("a.mkv"), List.of(9), "/tv/a.mkv", null, false)));

        service.refresh();

        verify(torrentEvents).gone(eq(client), anyList());
        verify(torrentEvents).seen(eq(client), any(TrackedDownload.class));
        verify(torrentEvents).removing(eq(client), any(TrackedDownload.class));
        verify(torrentEvents).removed(eq(client), any(TrackedDownload.class), eq(TorrentEvents.REMOVED_IMPORTED),
                eq(true), eq(CatasonarrActor.SELF));
    }

    @Test
    void aRemovalFromTheQueue_tellsTheTorrentRemoved_byWhoAsked() {
        grabbedIn("flow-5");
        when(clients.find(1)).thenReturn(java.util.Optional.of(client));
        when(torrents.items(client)).thenReturn(List.of(item("downloading")));
        service.refresh();

        service.remove(HASH, true, false, false, "hugo");

        verify(torrents).remove(client, HASH, true);
        verify(torrentEvents).removed(eq(client), any(TrackedDownload.class), eq(TorrentEvents.REMOVED_MANUAL),
                eq(true), eq("hugo"));
        assertThat(told).extracting(Told::type).contains("queue.removed");
    }

    @Test
    void blocked_tellsTheCompletionOnce() {
        grabbedIn("flow-2");
        when(torrents.items(client)).thenReturn(List.of(new ClientItem(1, "qBittorrent", HASH, RELEASE, "catasonarr",
                100, 0, null, "completed", null, folder.resolve("gone").toString(), 1.0)));

        service.refresh();
        service.refresh();

        assertThat(told).extracting(Told::type).containsExactly("download.completed");
        assertThat(told.get(0).trackingId()).isEqualTo("flow-2");
    }

    @Test
    void failed_endsEachEpisodeAsFailed_inTheGrabsFlow() {
        grabbedIn("flow-3");
        when(torrents.items(client)).thenReturn(List.of(item("failed")));

        service.refresh();

        assertThat(told).extracting(Told::type).containsExactly("download.failed", "episode.downloadFinished");
        assertThat(told).extracting(Told::trackingId).containsOnly("flow-3");
        assertThat(told.get(1).details()).containsEntry("outcome", "failed");
    }

    @Test
    void aGrabFromBeforeFlows_getsAFlowOfItsOwn_sharedByItsEvents() {
        grabbedIn(null);
        when(torrents.items(client)).thenReturn(List.of(item("failed")));

        service.refresh();

        assertThat(told).hasSize(2);
        assertThat(told.get(0).trackingId()).isNotBlank().isEqualTo(told.get(1).trackingId());
    }

    @Test
    void importAnyway_importsTheChosenFiles_inTheGrabsFlow_byWhoChose() {
        // Decision 193: a blocked download's files imported whatever they were rejected for
        grabbedIn("flow-6");
        when(torrents.items(client)).thenReturn(List.of(item("completed")));
        when(importer.importDownload(eq(series), eq(folder), any(), anyString())).thenReturn(List.of(
                new EpisodeImporter.Outcome(folder.resolve("a.mkv"), List.of(9), null, "Not an upgrade", false)));
        service.refresh();
        assertThat(service.find(HASH)).get().extracting(t -> t.state).isEqualTo(TrackedDownload.IMPORT_BLOCKED);
        when(clients.find(1)).thenReturn(java.util.Optional.of(client));
        List<EpisodeImporter.Choice> choices = List.of(new EpisodeImporter.Choice("a.mkv", List.of()));
        when(importer.importChosen(eq(series), eq(folder), any(), eq(choices), eq("peewee69"))).thenReturn(List.of(
                new EpisodeImporter.Outcome(folder.resolve("a.mkv"), List.of(9), "/tv/a.mkv", null, false)));
        told.clear();

        List<EpisodeImporter.Outcome> outcomes = service.importAnyway(HASH, choices, "peewee69");

        assertThat(outcomes).singleElement().matches(EpisodeImporter.Outcome::imported);
        assertThat(told).extracting(Told::type).containsExactly("download.importStarted", "download.removed",
                "download.imported", "episode.downloadFinished");
        assertThat(told).allSatisfy(t -> assertThat(t.trackingId()).isEqualTo("flow-6"));
        assertThat(told.get(0).details()).containsEntry("anyway", true).containsEntry("files", List.of("a.mkv"));
        verify(events).action(eq("download"), eq("imported"), anyString(), eq("peewee69"), anyMap());
        verify(torrents).remove(client, HASH, true);
    }

    @Test
    void startImportAnyway_runsInTheBackground_andNeverTwiceAtOnce() throws Exception {
        // Moving gigabytes between the NAS's volumes outlasts a request: 202 at once, one import at a time
        grabbedIn("flow-7");
        when(torrents.items(client)).thenReturn(List.of(item("completed")));
        when(importer.importDownload(eq(series), eq(folder), any(), anyString())).thenReturn(List.of(
                new EpisodeImporter.Outcome(folder.resolve("a.mkv"), List.of(9), null, "Not an upgrade", false)));
        service.refresh();
        when(clients.find(1)).thenReturn(java.util.Optional.of(client));
        java.util.concurrent.CountDownLatch moving = new java.util.concurrent.CountDownLatch(1);
        List<EpisodeImporter.Choice> choices = List.of(new EpisodeImporter.Choice("a.mkv", List.of()));
        when(importer.importChosen(eq(series), eq(folder), any(), eq(choices), eq("peewee69"))).thenAnswer(i -> {
            moving.await();
            return List.of(new EpisodeImporter.Outcome(folder.resolve("a.mkv"), List.of(9), "/tv/a.mkv", null,
                    false));
        });

        service.startImportAnyway(HASH, choices, "peewee69");

        assertThatThrownBy(() -> service.startImportAnyway(HASH, choices, "peewee69"))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("being imported already");
        moving.countDown();
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(5)).untilAsserted(() ->
                verify(events).action(eq("download"), eq("imported"), anyString(), eq("peewee69"), anyMap()));
    }

    @Test
    void forceResume_startsTheTorrent_andIsAudited_byWhoAsked() {
        // Decision 197: Activity → Stalled → Force resume
        grabbedIn("flow-8");
        when(torrents.items(client)).thenReturn(List.of(new ClientItem(1, "qBittorrent", HASH, RELEASE, "tv", 100, 90,
                null, "warning", QBittorrentClient.STALLED, null, 0)));
        service.refresh();
        when(clients.find(1)).thenReturn(java.util.Optional.of(client));
        told.clear();

        service.forceResume(HASH, "peewee69");

        verify(torrents).forceResume(client, HASH);
        assertThat(told).extracting(Told::type).containsExactly("download.forceResumed");
        assertThat(told.get(0).trackingId()).isEqualTo("flow-8");
        assertThat(service.attention()).containsEntry("stalled", 1).containsEntry("needsAttention", 0);
    }

    @Test
    void health_isWhatTheClientTells_andAClientThatCannot_isABadRequest() {
        grabbedIn("flow-9");
        when(torrents.items(client)).thenReturn(List.of(item("downloading")));
        service.refresh();
        when(clients.find(1)).thenReturn(java.util.Optional.of(client));
        TorrentHealth health = new TorrentHealth(List.of(), 0, 3, 0, 9, 0, null, null, List.of());
        when(torrents.health(client, HASH)).thenReturn(health);

        assertThat(service.health(HASH)).isSameAs(health);

        when(torrents.health(client, HASH)).thenThrow(new TorrentClient.ClientException("cannot tell"));
        assertThatThrownBy(() -> service.health(HASH)).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("cannot tell");
    }

    private void grabbedIn(String trackingId) {
        Map<String, String> data = new HashMap<>();
        data.put("indexer", "Jackett");
        if (trackingId != null) {
            data.put("trackingId", trackingId);
        }
        when(history.grabbed(HASH)).thenReturn(List.of(new History(1, 9, 7, RELEASE, null, List.of(),
                Instant.parse("2026-12-01T20:00:00Z"), HistoryService.GRABBED, HASH, data)));
        when(history.byDownloadId(HASH)).thenReturn(List.of());
    }

    private ClientItem item(String status) {
        return new ClientItem(1, "qBittorrent", HASH, RELEASE, "catasonarr", 100, 0, null, status, null,
                folder.toString(), 1.0);
    }
}
