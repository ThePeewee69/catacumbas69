package com.catacumbas69.catapulsar.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The alerts firing, counted for the badge (orch.md decision 154). Prometheus raises them from the rules in
 * {@code microshift/apps/monitoring/catacumbas69-alerts.yaml} (and from the chart's own rules); Alertmanager holds
 * them; Grafana shows them. Catapulsar only counts those of severity {@code critical} or {@code warning}, so the
 * chart's {@code Watchdog} and {@code InfoInhibitor} (severity {@code none}) and {@code info} ones do not count,
 * and gives the address of Grafana's alert list.
 */
@Service
public class AlertsService {

    /** Grafana's list of alert rules, with their state: where the badge leads. */
    static final String GRAFANA_ALERTS = "/alerting/list";

    private final RestClient client;
    private final AlertmanagerEndpoint alertmanager;
    private final GrafanaEndpoint grafana;

    /**
     * The alerts firing now.
     *
     * @param firing how many
     * @param critical how many are critical
     * @param warning how many are warnings
     * @param worst {@code critical}, {@code warning}, or {@code null} when none fires
     * @param names the name of each, sorted, repeated as often as it fires
     * @param grafanaUrl Grafana's alert list, which the badge opens
     */
    public record Summary(int firing, int critical, int warning, String worst, List<String> names,
                          String grafanaUrl) {
    }

    /**
     * Grafana's answer to {@code /api/health}.
     *
     * @param version its version
     * @param database {@code ok} when its database answers
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GrafanaHealth(String version, String database) {
    }

    /**
     * Creates the service.
     *
     * @param client HTTP client for Alertmanager and Grafana
     * @param alertmanager Alertmanager's URL
     * @param grafana Grafana's URL
     */
    public AlertsService(@Qualifier("monitoringRestClient") RestClient client, AlertmanagerEndpoint alertmanager,
                         GrafanaEndpoint grafana) {
        this.client = client;
        this.alertmanager = alertmanager;
        this.grafana = grafana;
    }

    /**
     * Counts the alerts firing: active, neither silenced nor inhibited, of severity critical or warning.
     *
     * @return the count, by severity
     * @throws MonitoringUnavailableException if Alertmanager does not answer
     */
    public Summary summary() {
        List<Map<String, Object>> alerts;
        try {
            alerts = client.get()
                    .uri(alertmanager.url() + "/api/v2/alerts?active=true&silenced=false&inhibited=false")
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<Map<String, Object>>>() { });
        } catch (RestClientException e) {
            throw new MonitoringUnavailableException("Alertmanager", e);
        }
        int critical = 0;
        List<String> names = new ArrayList<>();
        for (Map<String, Object> alert : alerts == null ? List.<Map<String, Object>>of() : alerts) {
            Map<?, ?> labels = alert.get("labels") instanceof Map<?, ?> m ? m : Map.of();
            Object severity = labels.get("severity");
            if ("critical".equals(severity)) {
                critical++;
            } else if (!"warning".equals(severity)) {
                continue;
            }
            names.add(String.valueOf(labels.get("alertname")));
        }
        names.sort(null);
        int firing = names.size();
        String worst = firing == 0 ? null : critical > 0 ? "critical" : "warning";
        return new Summary(firing, critical, firing - critical, worst, names, grafana.url() + GRAFANA_ALERTS);
    }

    /**
     * Asks Grafana whether it answers, at the URL in use (Settings → Connections → Check).
     *
     * @return its version and database state
     * @throws MonitoringUnavailableException if it does not answer
     */
    public GrafanaHealth grafanaHealth() {
        try {
            return client.get().uri(grafana.url() + "/api/health").retrieve().body(GrafanaHealth.class);
        } catch (RestClientException e) {
            throw new MonitoringUnavailableException("Grafana", e);
        }
    }
}
