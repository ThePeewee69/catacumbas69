package com.catacumbas69.catapulsar.controller;

import com.catacumbas69.catapulsar.service.AlertsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The alerts badge and the Grafana check (orch.md decision 154). The alerts themselves are Prometheus' rules; they
 * are seen in Grafana.
 */
@Tag(name = "Alerts")
@RestController
public class AlertsController {

    private final AlertsService alerts;

    /**
     * Creates the controller.
     *
     * @param alerts Alertmanager and Grafana
     */
    public AlertsController(AlertsService alerts) {
        this.alerts = alerts;
    }

    /**
     * Counts the alerts firing, by severity, for the badge.
     *
     * @return the count and Grafana's alert list
     */
    @Operation(summary = "Alerts firing in Alertmanager, by severity")
    @GetMapping("/api/v1/alerts/summary")
    public AlertsService.Summary summary() {
        return alerts.summary();
    }

    /**
     * Asks Grafana whether it answers at the URL in use.
     *
     * @return its version and database state
     */
    @Operation(summary = "Grafana's health, at the URL in use")
    @GetMapping("/api/v1/grafana/health")
    public AlertsService.GrafanaHealth grafana() {
        return alerts.grafanaHealth();
    }
}
