package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catacommons.pulsar.RetryingSender;
import com.catacumbas69.catacommons.settings.SettingValue;
import com.catacumbas69.catapulsar.model.Setting;
import com.catacumbas69.catapulsar.repository.SettingRepository;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Publishes the shared settings on the compacted topic {@code catacumbas69/catapulsar/settings} (ADR 0011):
 * key = setting id, value = {@link SettingValue}, and an empty message (tombstone) when the setting is back to
 * its default. Every service reads the topic through catacommons' {@code SharedSettings}.
 *
 * <p>Every value is published when it changes and once at start-up, so the topic always matches
 * {@code catapulsar_settings}; the start-up publication is retried every 30 s while MongoDB is down. Publishing is
 * asynchronous and retried; it never fails the caller.
 *
 * <p>A setting changed while the start-up publication runs is never overwritten by the value read before it: the
 * start-up publication leaves out every setting changed since it began reading MongoDB, and the change and each
 * start-up value are sent one at a time, in order.
 */
@Service
public class SettingsPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(SettingsPublisher.class);
    private static final Duration RETRY = Duration.ofSeconds(30);

    private final RetryingSender<SettingValue> sender;
    private final SettingRepository settings;
    /** Sends one value at a time, so the order on the topic is the order decided here. */
    private final Object sending = new Object();
    private final AtomicLong changes = new AtomicLong();
    /** The number of each setting's last change, against {@link #changes}. */
    private final Map<String, Long> changedAt = new ConcurrentHashMap<>();

    /**
     * Creates the publisher.
     *
     * @param sender sends to the settings topic
     * @param settings stored settings, read at start-up
     */
    public SettingsPublisher(RetryingSender<SettingValue> sender, SettingRepository settings) {
        this.sender = sender;
        this.settings = settings;
    }

    /**
     * Publishes a setting's new value.
     *
     * @param id setting id (its key on the topic)
     * @param value the stored value, or {@code null} when the setting went back to its default
     */
    public void changed(String id, String value) {
        if (!Setting.ids().contains(id)) {
            LOG.warn("Setting {} is not a shared setting, not published", id);
            return;
        }
        synchronized (sending) {
            changedAt.put(id, changes.incrementAndGet());
            sender.send(id, value == null ? null : new SettingValue(value));
        }
    }

    /** Publishes every setting once the application has started, in the background. */
    @EventListener(ApplicationReadyEvent.class)
    public void publishAllInBackground() {
        Thread.ofVirtual().name("settings-publisher").start(this::publishAllUntilDone);
    }

    private void publishAllUntilDone() {
        while (!publishAll()) {
            try {
                Thread.sleep(RETRY);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * Publishes the stored value, or a tombstone, of every shared setting. Never throws.
     *
     * @return {@code false} if MongoDB could not be read (nothing was published)
     */
    boolean publishAll() {
        long reading = changes.get();
        Map<String, String> stored = new HashMap<>();
        try {
            settings.findAll().forEach(setting -> stored.put(setting.getId(), setting.getValue()));
        } catch (RuntimeException e) {
            LOG.warn("Settings not published yet, MongoDB not read; retrying in {} s: {}", RETRY.toSeconds(),
                    e.getMessage());
            return false;
        }
        Setting.ids().forEach(id -> publishUnlessChanged(id, stored.get(id), reading));
        // The settings of Catametricas and Catavigia, gone with them (orch.md decision 154): forgotten by the topic
        Setting.retired().forEach(id -> sender.send(id, null));
        LOG.info("Published {} setting(s) to the settings topic ({} saved)", Setting.ids().size(), stored.size());
        return true;
    }

    /** A start-up value, unless the setting changed since MongoDB was read: that change was published itself. */
    private void publishUnlessChanged(String id, String value, long reading) {
        synchronized (sending) {
            if (changedAt.getOrDefault(id, 0L) > reading) {
                LOG.info("Setting {} changed while the settings were being published; its new value stands", id);
                return;
            }
            sender.send(id, value == null ? null : new SettingValue(value));
        }
    }
}
