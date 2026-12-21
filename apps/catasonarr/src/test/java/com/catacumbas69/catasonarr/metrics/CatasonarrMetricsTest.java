package com.catacumbas69.catasonarr.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.download.ClientItem;
import com.catacumbas69.catarr.download.DownloadClientService;
import com.catacumbas69.catarr.download.QBittorrentClient;
import com.catacumbas69.catarr.indexers.IndexerService;
import com.catacumbas69.catarr.indexers.IndexerStatusService;
import com.catacumbas69.catarr.model.DownloadClient;
import com.catacumbas69.catarr.model.Indexer;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catasonarr.download.TrackedDownload;
import com.catacumbas69.catasonarr.download.TrackedDownloadService;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.HistoryService;
import com.catacumbas69.catasonarr.service.PendingReleaseService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Decision 157: the metrics behind Catasonarr's alerts and dashboard. */
class CatasonarrMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final DownloadClientService clients = mock(DownloadClientService.class);
    private final TrackedDownloadService tracked = mock(TrackedDownloadService.class);
    private final IndexerService indexers = mock(IndexerService.class);
    private final IndexerStatusService status = mock(IndexerStatusService.class);
    private final PendingReleaseService pending = mock(PendingReleaseService.class);
    private final HistoryService history = mock(HistoryService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-08T12:00:00Z"), ZoneOffset.UTC);
    private CatasonarrMetrics metrics;

    @BeforeEach
    void setUp() {
        metrics = new CatasonarrMetrics(registry, clients, tracked, indexers, status, pending, history, clock);
    }

    @Test
    void theClients_indexers_queueAndProblems_areRead() {
        DownloadClient qbit = mock(DownloadClient.class);
        when(qbit.id()).thenReturn(1);
        when(qbit.name()).thenReturn("qBittorrent");
        when(qbit.enable()).thenReturn(true);
        when(clients.all()).thenReturn(List.of(qbit));
        when(tracked.unavailable(1)).thenReturn(true);
        Indexer jackett = mock(Indexer.class);
        when(jackett.id()).thenReturn(3);
        when(jackett.name()).thenReturn("TheRARBG (Jackett)");
        when(jackett.enableRss()).thenReturn(true);
        when(indexers.all()).thenReturn(List.of(jackett));
        when(status.usable(3)).thenReturn(true);
        TrackedDownload stalled = new TrackedDownload(new ClientItem(1, "qBittorrent", "AAA", "Show.S01E01", "tv",
                100, 100, null, "warning", QBittorrentClient.STALLED, null, 0));
        TrackedDownload blocked = new TrackedDownload(new ClientItem(1, "qBittorrent", "BBB", "Show.S01E02", "tv",
                100, 0, null, "completed", null, "/downloads/x", 1));
        blocked.state = TrackedDownload.IMPORT_BLOCKED;
        when(tracked.all()).thenReturn(List.of(stalled, blocked));
        when(pending.all()).thenReturn(List.of());

        metrics.update();

        assertThat(registry.get("catasonarr.downloadclient.available").tag("client", "qBittorrent").gauge().value())
                .isZero();
        assertThat(registry.get("catasonarr.indexer.usable").tag("indexer", "TheRARBG (Jackett)").gauge().value())
                .isEqualTo(1);
        assertThat(registry.get("catasonarr.queue.items").tag("state", "importBlocked").gauge().value()).isEqualTo(1);
        assertThat(registry.get("catasonarr.queue.items").tag("state", "held").gauge().value()).isZero();
        assertThat(registry.get("catasonarr.download.problem").tag("problem", "stalled").tag("release", "Show.S01E01")
                .gauge().value()).isEqualTo(1);
        assertThat(registry.get("catasonarr.download.problem").tag("problem", "importBlocked")
                .tag("download_id", "BBB").gauge().value()).isEqualTo(1);
    }

    @Test
    void everyProblem_ofTheNeedsAttentionTab_isExported() {
        // Decision 197: a warning of the client, an unknown series and a failure count too
        TrackedDownload missing = new TrackedDownload(new ClientItem(1, "qBittorrent", "CCC", "Show.S01E03", "tv",
                100, 50, null, "warning", "The download is missing files", null, 0));
        missing.series = mock(Series.class);
        TrackedDownload unknown = new TrackedDownload(new ClientItem(1, "qBittorrent", "DDD", "Other.S01E01", "tv",
                100, 50, null, "downloading", null, null, 0));
        TrackedDownload failed = new TrackedDownload(new ClientItem(1, "qBittorrent", "EEE", "Show.S01E04", "tv",
                100, 0, null, "completed", null, "/downloads/y", 1));
        failed.state = TrackedDownload.FAILED_PENDING;
        when(tracked.all()).thenReturn(List.of(missing, unknown, failed));
        when(pending.all()).thenReturn(List.of());

        metrics.update();

        assertThat(registry.get("catasonarr.download.problem").tag("download_id", "CCC").gauge().getId()
                .getTag("problem")).isEqualTo("warning");
        assertThat(registry.get("catasonarr.download.problem").tag("download_id", "DDD").gauge().getId()
                .getTag("problem")).isEqualTo("unknownSeries");
        assertThat(registry.get("catasonarr.download.problem").tag("download_id", "EEE").gauge().getId()
                .getTag("problem")).isEqualTo("failed");
    }

    @Test
    void theFilesFoundOnDisk_inTheLastHour_areCountedBySeries() {
        when(history.foundOnDiskSince(Instant.parse("2026-12-08T11:00:00Z"))).thenReturn(Map.of("Andor", 2));

        metrics.update();

        // Decision 160: behind the alert CatasonarrFilesFoundOnDisk
        assertThat(registry.get("catasonarr.files.found.recent").tag("series", "Andor").gauge().value())
                .isEqualTo(2);
    }

    @Test
    void aTasksFailuresInARow_areCounted_untilARunCompletes() {
        metrics.told(new CatarrEvents.Told("task", "failed", Map.of("task", "rss-sync", "durationMs", 1200)));
        metrics.told(new CatarrEvents.Told("task", "failed", Map.of("task", "rss-sync", "durationMs", 900)));
        assertThat(registry.get("catasonarr.task.failures.consecutive").tag("task", "rss-sync").gauge().value())
                .isEqualTo(2);

        metrics.told(new CatarrEvents.Told("task", "completed", Map.of("task", "rss-sync", "durationMs", 800)));

        assertThat(registry.get("catasonarr.task.failures.consecutive").tag("task", "rss-sync").gauge().value())
                .isZero();
        assertThat(registry.get("catasonarr.task.duration").tag("task", "rss-sync").tag("status", "failed").timer()
                .count()).isEqualTo(2);
        assertThat(registry.get("catasonarr.events").tag("entity", "task").tag("action", "failed").counter().count())
                .isEqualTo(2);
    }
}
