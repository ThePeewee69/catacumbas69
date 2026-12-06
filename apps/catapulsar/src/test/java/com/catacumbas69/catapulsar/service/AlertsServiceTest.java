package com.catacumbas69.catapulsar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Decision 154: the badge counts the alerts firing in Alertmanager. */
class AlertsServiceTest {

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final AlertmanagerEndpoint alertmanager = mock(AlertmanagerEndpoint.class);
    private final GrafanaEndpoint grafana = mock(GrafanaEndpoint.class);
    private final AlertsService service = new AlertsService(builder.build(), alertmanager, grafana);

    AlertsServiceTest() {
        when(alertmanager.url()).thenReturn("http://am:9093");
        when(grafana.url()).thenReturn("https://grafana.example.com");
    }

    @Test
    void summary_countsCriticalAndWarnings_andLeadsToGrafana() {
        server.expect(requestTo("http://am:9093/api/v2/alerts?active=true&silenced=false&inhibited=false"))
                .andRespond(withSuccess("""
                        [{"labels":{"alertname":"ServiceDown","severity":"critical"}},
                         {"labels":{"alertname":"DeadLetters","severity":"warning"}},
                         {"labels":{"alertname":"Backlog","severity":"warning"}},
                         {"labels":{"alertname":"Watchdog","severity":"none"}},
                         {"labels":{"alertname":"KubeletTooManyPods","severity":"info"}}]""",
                        MediaType.APPLICATION_JSON));

        AlertsService.Summary summary = service.summary();

        assertThat(summary.firing()).isEqualTo(3);
        assertThat(summary.critical()).isEqualTo(1);
        assertThat(summary.warning()).isEqualTo(2);
        assertThat(summary.worst()).isEqualTo("critical");
        assertThat(summary.names()).containsExactly("Backlog", "DeadLetters", "ServiceDown");
        assertThat(summary.grafanaUrl()).isEqualTo("https://grafana.example.com/alerting/list");
    }

    @Test
    void summary_withNothingFiring() {
        server.expect(requestTo("http://am:9093/api/v2/alerts?active=true&silenced=false&inhibited=false"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        AlertsService.Summary summary = service.summary();

        assertThat(summary.firing()).isZero();
        assertThat(summary.worst()).isNull();
    }

    @Test
    void summary_whenAlertmanagerFails_isUnavailable() {
        server.expect(requestTo("http://am:9093/api/v2/alerts?active=true&silenced=false&inhibited=false"))
                .andRespond(withServerError());

        assertThatThrownBy(service::summary).isInstanceOf(MonitoringUnavailableException.class)
                .hasMessageStartingWith("Alertmanager is not reachable");
    }

    @Test
    void grafanaHealth_readsItsVersion() {
        server.expect(requestTo("https://grafana.example.com/api/health"))
                .andRespond(withSuccess("{\"database\":\"ok\",\"version\":\"12.3.0\",\"commit\":\"x\"}",
                        MediaType.APPLICATION_JSON));

        assertThat(service.grafanaHealth()).isEqualTo(new AlertsService.GrafanaHealth("12.3.0", "ok"));
    }
}
