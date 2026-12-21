package com.catacumbas69.catasonarr.metrics;

import com.catacumbas69.catarr.download.DownloadClientService;
import com.catacumbas69.catarr.indexers.IndexerService;
import com.catacumbas69.catarr.indexers.IndexerStatusService;
import com.catacumbas69.catarr.model.DownloadClient;
import com.catacumbas69.catarr.model.Indexer;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catasonarr.download.TrackedDownload;
import com.catacumbas69.catasonarr.download.TrackedDownloadService;
import com.catacumbas69.catasonarr.service.HistoryService;
import com.catacumbas69.catasonarr.service.PendingReleaseService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Catasonarr's own metrics (orch.md decision 157), on {@code /actuator/prometheus}, for Prometheus' alerts and the
 * Catasonarr dashboard:
 * <ul>
 *   <li>{@code catasonarr_downloadclient_available{client}}: 1 when the enabled client answered at the last read;</li>
 *   <li>{@code catasonarr_indexer_usable{indexer}}: 1 when the enabled indexer is used by searches;</li>
 *   <li>{@code catasonarr_queue_items{state}}: the queue's downloads by state, and {@code held} for the releases held
 *       back;</li>
 *   <li>{@code catasonarr_download_problem{download_id, release, problem}}: 1 for each download that needs a look
 *       (orch.md decision 197): {@code importBlocked}, {@code failed}, {@code warning}, {@code unknownSeries}, or
 *       {@code stalled} when its torrent finds no one to download from;</li>
 *   <li>{@code catasonarr_task_failures_consecutive{task}}: how many of a task's last runs failed in a row;</li>
 *   <li>{@code catasonarr_task_duration_seconds{task, status}}: how long its runs took;</li>
 *   <li>{@code catasonarr_events_total{entity, action}}: each event told, e.g. {@code release.grabbed},
 *       {@code download.imported}, {@code download.failed};</li>
 *   <li>{@code catasonarr_files_found_recent{series}} (orch.md decision 160): the files a rescan found in the
 *       series' folder in the last hour, put there by someone else; read from the history, so a restart keeps
 *       them.</li>
 * </ul>
 * The gauges are read again every 30 s, as often as Prometheus reads them.
 */
@Component
public class CatasonarrMetrics {

    private static final Logger LOG = LoggerFactory.getLogger(CatasonarrMetrics.class);
    /** How long a file found on disk counts: the alert fires for an hour, then goes by itself. */
    static final Duration FOUND_WINDOW = Duration.ofHours(1);

    private final MeterRegistry registry;
    private final DownloadClientService clients;
    private final TrackedDownloadService tracked;
    private final IndexerService indexers;
    private final IndexerStatusService status;
    private final PendingReleaseService pending;
    private final HistoryService history;
    private final Clock clock;
    private final MultiGauge clientAvailable;
    private final MultiGauge indexerUsable;
    private final MultiGauge queueItems;
    private final MultiGauge problems;
    private final MultiGauge taskFailures;
    private final MultiGauge filesFound;
    private final Map<String, Integer> failuresInARow = new ConcurrentHashMap<>();

    /**
     * Creates the metrics.
     *
     * @param registry Micrometer's registry
     * @param clients the download clients
     * @param tracked the queue's downloads
     * @param indexers the indexers
     * @param status whether each indexer is used
     * @param pending the releases held back
     * @param history the history, for the files found on disk
     * @param clock the time
     */
    @SuppressWarnings("checkstyle:parameternumber")
    public CatasonarrMetrics(MeterRegistry registry, DownloadClientService clients, TrackedDownloadService tracked,
                             IndexerService indexers, IndexerStatusService status, PendingReleaseService pending,
                             HistoryService history, Clock clock) {
        this.registry = registry;
        this.clients = clients;
        this.tracked = tracked;
        this.indexers = indexers;
        this.status = status;
        this.pending = pending;
        this.history = history;
        this.clock = clock;
        clientAvailable = MultiGauge.builder("catasonarr.downloadclient.available")
                .description("1 when the download client answered at the last read").register(registry);
        indexerUsable = MultiGauge.builder("catasonarr.indexer.usable")
                .description("1 when the indexer is used by searches").register(registry);
        queueItems = MultiGauge.builder("catasonarr.queue.items")
                .description("The queue's downloads by state; held: the releases held back").register(registry);
        problems = MultiGauge.builder("catasonarr.download.problem")
                .description("1 for each download that needs a look: its import blocked or failed, a warning, an"
                        + " unknown series, or its torrent stalled")
                .register(registry);
        taskFailures = MultiGauge.builder("catasonarr.task.failures.consecutive")
                .description("How many of the task's last runs failed in a row").register(registry);
        filesFound = MultiGauge.builder("catasonarr.files.found.recent")
                .description("Files a rescan found in the series' folder in the last hour, not imported by Catasonarr")
                .register(registry);
    }

    /** Reads the state again; a failure only leaves the last values. */
    @Scheduled(initialDelayString = "PT20S", fixedDelayString = "PT30S")
    public void update() {
        try {
            List<MultiGauge.Row<?>> rows = new ArrayList<>();
            for (DownloadClient c : clients.all()) {
                if (c.enable()) {
                    rows.add(MultiGauge.Row.of(Tags.of("client", c.name()), tracked.unavailable(c.id()) ? 0 : 1));
                }
            }
            clientAvailable.register(rows, true);

            rows = new ArrayList<>();
            for (Indexer i : indexers.all()) {
                if (i.enableRss() || i.enableAutomaticSearch() || i.enableInteractiveSearch()) {
                    rows.add(MultiGauge.Row.of(Tags.of("indexer", i.name()), status.usable(i.id()) ? 1 : 0));
                }
            }
            indexerUsable.register(rows, true);

            Map<String, Integer> byState = new TreeMap<>();
            List<MultiGauge.Row<?>> problemRows = new ArrayList<>();
            for (TrackedDownload t : tracked.all()) {
                byState.merge(t.state, 1, Integer::sum);
                String problem = t.problem();
                if (problem != null) {
                    problemRows.add(problem(t, problem));
                }
            }
            byState.put("held", pending.all().size());
            rows = new ArrayList<>();
            for (Map.Entry<String, Integer> e : byState.entrySet()) {
                rows.add(MultiGauge.Row.of(Tags.of("state", e.getKey()), e.getValue()));
            }
            queueItems.register(rows, true);
            problems.register(problemRows, true);

            rows = new ArrayList<>();
            for (Map.Entry<String, Integer> e : history.foundOnDiskSince(clock.instant().minus(FOUND_WINDOW))
                    .entrySet()) {
                rows.add(MultiGauge.Row.of(Tags.of("series", e.getKey()), e.getValue()));
            }
            filesFound.register(rows, true);
        } catch (RuntimeException e) {
            LOG.debug("Metrics not read again: {}", e.getMessage());
        }
    }

    /**
     * Counts each event, and follows the tasks' runs: their duration and failures in a row.
     *
     * @param told the event
     */
    @EventListener
    public void told(CatarrEvents.Told told) {
        registry.counter("catasonarr.events", "entity", told.entity(), "action", told.action()).increment();
        if (!"task".equals(told.entity()) || !(told.details().get("task") instanceof String task)) {
            return;
        }
        if (told.details().get("durationMs") instanceof Number ms) {
            Timer.builder("catasonarr.task.duration").description("How long the task's runs took")
                    .tags("task", task, "status", told.action()).register(registry)
                    .record(Duration.ofMillis(ms.longValue()));
        }
        if ("failed".equals(told.action())) {
            failuresInARow.merge(task, 1, Integer::sum);
        } else if ("completed".equals(told.action())) {
            failuresInARow.put(task, 0);
        } else {
            return;
        }
        List<MultiGauge.Row<?>> rows = new ArrayList<>();
        failuresInARow.forEach((t, n) -> rows.add(MultiGauge.Row.of(Tags.of("task", t), n)));
        taskFailures.register(rows, true);
    }

    private static MultiGauge.Row<?> problem(TrackedDownload t, String problem) {
        return MultiGauge.Row.of(Tags.of("download_id", t.item.downloadId(), "release", t.item.title(),
                "problem", problem), 1);
    }
}
