package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catacommons.settings.SharedSettings;
import com.catacumbas69.catapulsar.config.CatapulsarProperties;
import com.catacumbas69.catapulsar.model.Setting;
import com.catacumbas69.catapulsar.repository.SettingRepository;
import java.time.Clock;
import org.springframework.stereotype.Service;

/**
 * The Alertmanager base URL, from which the badge counts the alerts firing (orch.md decision 154). Starts with
 * {@code catapulsar.monitoring.alertmanager-url} ({@code ALERTMANAGER_URL}) and can be changed from the UI (see
 * {@link UrlSetting}).
 */
@Service
public class AlertmanagerEndpoint extends UrlSetting {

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
    public AlertmanagerEndpoint(CatapulsarProperties properties, SettingRepository settings, AuditService audit,
                                SettingsPublisher publisher, SharedSettings shared, Clock clock) {
        super(Setting.ALERTMANAGER_URL, "Alertmanager", "http://alertmanager:9093",
                properties.monitoring().alertmanagerUrl(), settings, audit, publisher, shared, clock);
    }
}
