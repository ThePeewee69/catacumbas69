package com.catacumbas69.cataponte.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Decision 154: each bridge's state as a gauge, for Prometheus' alerts. */
class BridgeStateMetricsTest {

    private final BridgeManager manager = mock(BridgeManager.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final BridgeStateMetrics metrics = new BridgeStateMetrics(manager, registry);

    @Test
    void eachBridge_hasOneForItsState_andAGoneBridgeLeaves() {
        when(manager.getStatuses()).thenReturn(List.of(status("orders", BridgeState.RUNNING),
                status("loop", BridgeState.BLOCKED)));

        metrics.update();

        assertThat(registry.get("cataponte.bridge.state").tags("bridge", "orders", "state", "RUNNING").gauge()
                .value()).isEqualTo(1.0);
        assertThat(registry.get("cataponte.bridge.state").tags("bridge", "loop", "state", "BLOCKED").gauge()
                .value()).isEqualTo(1.0);

        when(manager.getStatuses()).thenReturn(List.of(status("orders", BridgeState.FAILED)));
        metrics.update();

        assertThat(registry.find("cataponte.bridge.state").tags("bridge", "loop").gauge()).isNull();
        assertThat(registry.find("cataponte.bridge.state").tags("bridge", "orders", "state", "RUNNING").gauge())
                .isNull();
        assertThat(registry.get("cataponte.bridge.state").tags("bridge", "orders", "state", "FAILED").gauge()
                .value()).isEqualTo(1.0);
    }

    @Test
    void aFailureReadingTheBridges_isSwallowed() {
        when(manager.getStatuses()).thenThrow(new IllegalStateException("boom"));

        metrics.update();

        assertThat(registry.find("cataponte.bridge.state").gauges()).isEmpty();
    }

    private static BridgeWorkerStatus status(String name, BridgeState state) {
        return new BridgeWorkerStatus(name + "-id", name, state, state == BridgeState.RUNNING, 0, 0, 0, null,
                "persistent://public/default/" + name, List.of(), false, null, null, false);
    }
}
