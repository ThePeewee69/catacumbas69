package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catacommons.settings.SharedSettings;
import com.catacumbas69.catapulsar.config.CatapulsarProperties;
import com.catacumbas69.catapulsar.model.Setting;
import com.catacumbas69.catapulsar.repository.SettingRepository;
import java.time.Clock;
import org.springframework.stereotype.Service;

/**
 * Grafana's address as the browser opens it (orch.md decision 154): the badge opens its alerts, and each overview
 * row its Pulsar dashboard. Starts with {@code catapulsar.monitoring.grafana-url} ({@code GRAFANA_URL}) and can be
 * changed from the UI (see {@link UrlSetting}).
 */
@Service
public class GrafanaEndpoint extends UrlSetting {

    /**
     * Creates the endpoint holder.
     *
     * @param properties application properties, for the default URL
     * @param settings stored settings
     * @param audit audit log
     * @param publisher publishes the URL on the settings topic
     * @param shared values read from the settings topic
     * @param clock time source
     */
    public GrafanaEndpoint(CatapulsarProperties properties, SettingRepository settings, AuditService audit,
                           SettingsPublisher publisher, SharedSettings shared, Clock clock) {
        super(Setting.GRAFANA_URL, "Grafana", "https://grafana.example.com", properties.monitoring().grafanaUrl(),
                settings, audit, publisher, shared, clock);
    }
}
