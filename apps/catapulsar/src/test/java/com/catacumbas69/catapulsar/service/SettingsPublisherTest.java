package com.catacumbas69.catapulsar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catacommons.pulsar.RetryingSender;
import com.catacumbas69.catacommons.settings.SettingValue;
import com.catacumbas69.catapulsar.model.Setting;
import com.catacumbas69.catapulsar.repository.SettingRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class SettingsPublisherTest {

    @SuppressWarnings("unchecked")
    private final RetryingSender<SettingValue> sender = mock(RetryingSender.class);
    private final SettingRepository settings = mock(SettingRepository.class);
    private final SettingsPublisher publisher = new SettingsPublisher(sender, settings);

    @Test
    void changed_sendsTheValue_underItsId() {
        publisher.changed(Setting.CATAPONTE_URL, "http://cataponte:8082");

        verify(sender).send(Setting.CATAPONTE_URL, new SettingValue("http://cataponte:8082"));
    }

    @Test
    void changed_toDefault_sendsATombstone() {
        publisher.changed(Setting.REFRESH_INTERVAL_SECONDS, null);

        verify(sender).send(Setting.REFRESH_INTERVAL_SECONDS, null);
    }

    @Test
    void changed_ignoresUnknownSettings() {
        publisher.changed("something.else", "1");

        verify(sender, never()).send(any(), any());
    }

    @Test
    void publishAll_leavesOut_aSettingChangedWhileMongoDbWasRead() {
        // The value read before the change must never overwrite it on the topic
        when(settings.findAll()).thenAnswer(read -> {
            publisher.changed(Setting.DLQ_MAX_DELIVERIES, "7");
            return List.of();
        });

        assertThat(publisher.publishAll()).isTrue();

        verify(sender).send(Setting.DLQ_MAX_DELIVERIES, new SettingValue("7"));
        verify(sender, never()).send(Setting.DLQ_MAX_DELIVERIES, null);
        verify(sender).send(Setting.CATAPONTE_URL, null);
    }

    @Test
    void publishAll_sendsSavedValues_andTombstonesForDefaults() {
        when(settings.findAll()).thenReturn(List.of(
                new Setting(Setting.REFRESH_INTERVAL_SECONDS, "30", Instant.EPOCH, "10.0.0.1")));

        assertThat(publisher.publishAll()).isTrue();

        verify(sender).send(Setting.REFRESH_INTERVAL_SECONDS, new SettingValue("30"));
        verify(sender).send(Setting.CATAPONTE_URL, null);
        verify(sender).send(Setting.CATAUDIT_URL, null);
        verify(sender).send(Setting.ALERTMANAGER_URL, null);
        verify(sender).send(Setting.GRAFANA_URL, null);
    }

    @Test
    void publishAll_forgetsTheSettingsOfCatametricasAndCatavigia() {
        when(settings.findAll()).thenReturn(List.of());

        assertThat(publisher.publishAll()).isTrue();

        // Decision 154: the apps are gone, so are their settings on the topic
        verify(sender).send("catametricas.collect-interval-seconds", null);
        verify(sender).send("catapulsar.catavigia-url", null);
        verify(sender).send("alerts.debounce", null);
    }

    @Test
    void publishAll_sendsNothing_whenMongoIsDown() {
        when(settings.findAll()).thenThrow(new DataAccessResourceFailureException("down"));

        assertThat(publisher.publishAll()).isFalse();

        verify(sender, never()).send(any(), isNull());
        verify(sender, never()).send(any(), any(SettingValue.class));
    }
}
