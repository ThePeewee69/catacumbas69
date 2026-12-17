package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catacommons.consumers.ConnectionProbe;
import com.catacumbas69.catacommons.consumers.ConnectionProbes;
import com.catacumbas69.catacommons.consumers.ProbeResult;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.actuate.health.Status;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * The services outside the platform Catapulsar talks to, as connections for the Connections tab (orch.md decision
 * 191): Cataponte, Cataudit and Alertmanager through their health indicators, and Grafana's {@code /api/health}, at
 * the URLs of the Settings. Each down is shown, recorded and alerted on, and pauses nothing.
 */
@Component
public class NeighbourConnections implements ConnectionProbes {

    private final List<ConnectionProbe> probes;

    /**
     * Creates the connections.
     *
     * @param cataponte Cataponte's health indicator
     * @param cataudit Cataudit's health indicator
     * @param alertmanager Alertmanager's health indicator
     * @param monitoring HTTP client for Grafana
     * @param grafana Grafana's URL
     */
    public NeighbourConnections(CataponteHealthIndicator cataponte, CatauditHealthIndicator cataudit,
                                AlertmanagerHealthIndicator alertmanager,
                                @Qualifier("monitoringRestClient") RestClient monitoring, GrafanaEndpoint grafana) {
        this.probes = List.of(
                of("cataponte", cataponte),
                of("cataudit", cataudit),
                of("alertmanager", alertmanager),
                timed("grafana", () -> monitoring.get().uri(grafana.url() + "/api/health").retrieve()
                        .toBodilessEntity()));
    }

    @Override
    public List<ConnectionProbe> probes() {
        return probes;
    }

    private static ConnectionProbe of(String name, HealthIndicator indicator) {
        return timed(name, () -> {
            Health health = indicator.health();
            if (!Status.UP.equals(health.getStatus())) {
                Object error = health.getDetails().get("error");
                throw new IllegalStateException(error == null ? String.valueOf(health.getStatus()) : error.toString());
            }
            return health;
        });
    }

    private static ConnectionProbe timed(String name, Supplier<?> call) {
        return new ConnectionProbe() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public ProbeResult probe() {
                long start = System.nanoTime();
                try {
                    call.get();
                    return ProbeResult.up(elapsed(start));
                } catch (RuntimeException e) {
                    return ProbeResult.down(elapsed(start), e.getMessage());
                }
            }

            @Override
            public boolean external() {
                return true;
            }
        };
    }

    private static long elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }
}
