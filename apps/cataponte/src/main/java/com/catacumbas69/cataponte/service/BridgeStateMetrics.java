package com.catacumbas69.cataponte.service;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.util.List;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The state of each bridge on this replica as a metric, for Prometheus' alerts (orch.md decision 154): gauge
 * {@code cataponte_bridge_state{bridge, state}}, 1 for the state the bridge is in (RUNNING, STARTING, STOPPING,
 * FAILED, BLOCKED). The rule merges the replicas as {@code GET /api/v1/bridges/status} does: a bridge is failed or
 * blocked only when no replica runs it. Read again every {@code cataponte.status.write-interval}.
 */
@Component
public class BridgeStateMetrics {

    private final BridgeManager manager;
    private final MultiGauge states;

    /**
     * Creates the metric.
     *
     * @param manager this replica's workers
     * @param registry where the gauge is registered
     */
    public BridgeStateMetrics(BridgeManager manager, MeterRegistry registry) {
        this.manager = manager;
        this.states = MultiGauge.builder("cataponte.bridge.state")
                .description("1 for the state each bridge is in on this replica")
                .register(registry);
    }

    /** Reads the bridges' states again. Scheduled; never throws. */
    @Scheduled(initialDelayString = "PT10S", fixedDelayString = "${cataponte.status.write-interval}")
    public void update() {
        try {
            List<MultiGauge.Row<?>> rows = manager.getStatuses().stream()
                    .<MultiGauge.Row<?>>map(status -> MultiGauge.Row.of(
                            Tags.of("bridge", status.name(), "state", status.state().name()), 1))
                    .toList();
            states.register(rows, true);
        } catch (RuntimeException e) {
            // the gauge keeps its last values; the next round reads them again
        }
    }
}
