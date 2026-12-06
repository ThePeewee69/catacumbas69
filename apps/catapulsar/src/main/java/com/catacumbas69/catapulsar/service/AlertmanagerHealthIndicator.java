package com.catacumbas69.catapulsar.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Reports whether Alertmanager answers, as health component {@code alertmanager} (orch.md decision 154). Not part
 * of readiness: only the alerts badge depends on it (RES-12).
 */
@Component("alertmanager")
public class AlertmanagerHealthIndicator implements HealthIndicator {

    private final RestClient client;
    private final AlertmanagerEndpoint endpoint;

    /**
     * Creates the indicator.
     *
     * @param client HTTP client for Alertmanager and Grafana
     * @param endpoint Alertmanager's URL
     */
    public AlertmanagerHealthIndicator(@Qualifier("monitoringRestClient") RestClient client,
                                       AlertmanagerEndpoint endpoint) {
        this.client = client;
        this.endpoint = endpoint;
    }

    @Override
    public Health health() {
        try {
            client.get().uri(endpoint.url() + "/-/healthy").retrieve().toBodilessEntity();
            return Health.up().withDetail("url", endpoint.url()).build();
        } catch (RuntimeException e) {
            return Health.down().withDetail("url", endpoint.url()).withDetail("error", e.getMessage()).build();
        }
    }
}
