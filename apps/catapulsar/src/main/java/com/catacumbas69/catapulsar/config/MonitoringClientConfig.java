package com.catacumbas69.catapulsar.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * HTTP client for Alertmanager and Grafana (orch.md decision 154), with explicit timeouts (RES-2): the badge's count
 * of the alerts firing, and the checks of Settings → Connections.
 */
@Configuration
public class MonitoringClientConfig {

    /**
     * Client for calls to Alertmanager and Grafana.
     *
     * @param properties application properties
     * @return a client with timeouts set; the URLs are taken per call, because they can be changed at runtime
     */
    @Bean
    public RestClient monitoringRestClient(CatapulsarProperties properties) {
        CatapulsarProperties.Monitoring monitoring = properties.monitoring();
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(monitoring.connectTimeout());
        requestFactory.setReadTimeout(monitoring.readTimeout());
        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }
}
