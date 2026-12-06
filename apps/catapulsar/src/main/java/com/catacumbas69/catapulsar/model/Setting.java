package com.catacumbas69.catapulsar.model;

import java.time.Instant;
import java.util.Set;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A runtime setting changed from the UI, stored in Catapulsar's {@value #COLLECTION} collection and published
 * on the settings topic (ADR 0011). Settings override the matching value from {@code application.properties};
 * deleting one restores the default. The document id is the setting key on the topic.
 */
@Document(collection = Setting.COLLECTION)
public class Setting {

    /** Catapulsar's settings collection (ADR 0010). */
    public static final String COLLECTION = "catapulsar_settings";

    /** Cataponte base URL. */
    public static final String CATAPONTE_URL = "catapulsar.cataponte-url";

    /** Cataudit base URL (ADR 0009). */
    public static final String CATAUDIT_URL = "catapulsar.cataudit-url";

    /** UI auto-refresh interval, in seconds. */
    public static final String REFRESH_INTERVAL_SECONDS = "catapulsar.refresh-interval-seconds";

    /** Alertmanager base URL, from which the badge counts the alerts firing (orch.md decision 154). */
    public static final String ALERTMANAGER_URL = "catapulsar.alertmanager-url";

    /** Grafana's address, which the badge and the overviews open (orch.md decision 154). */
    public static final String GRAFANA_URL = "catapulsar.grafana-url";

    /**
     * Deliveries before a message goes to its DLQ, read by every app with consumer control and by Cataponte
     * (orch.md decision 154).
     */
    public static final String DLQ_MAX_DELIVERIES = "dlq.max-deliveries";

    /** Every shared setting. */
    private static final Set<String> IDS = Set.of(CATAPONTE_URL, CATAUDIT_URL, ALERTMANAGER_URL, GRAFANA_URL,
            REFRESH_INTERVAL_SECONDS, DLQ_MAX_DELIVERIES);

    /**
     * The settings of Catametricas and Catavigia, removed with them (orch.md decision 154): published as tombstones
     * at start-up, so the settings topic forgets them.
     */
    private static final Set<String> RETIRED = Set.of("catapulsar.catametricas-url", "catapulsar.catavigia-url",
            "catametricas.collect-interval-seconds", "alerts.check-interval", "alerts.debounce", "alerts.backlog-limit",
            "alerts.collection-stale-intervals");

    @Id
    private String id;

    private String value;

    private Instant updatedAt;

    /** Client IP address of whoever changed it (the application has no authentication yet). */
    private String updatedBy;

    /** For Spring Data. */
    public Setting() {
    }

    /**
     * Creates a setting.
     *
     * @param id setting id, e.g. {@link #CATAPONTE_URL}
     * @param value new value
     * @param updatedAt when it was changed
     * @param updatedBy who changed it
     */
    public Setting(String id, String value, Instant updatedAt, String updatedBy) {
        this.id = id;
        this.value = value;
        this.updatedAt = updatedAt;
        this.updatedBy = updatedBy;
    }

    /**
     * Returns the setting id.
     *
     * @return id
     */
    public String getId() {
        return id;
    }

    /**
     * Returns the value.
     *
     * @return value
     */
    public String getValue() {
        return value;
    }

    /**
     * Returns when the setting was changed.
     *
     * @return timestamp
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * Returns who changed the setting.
     *
     * @return client IP address
     */
    public String getUpdatedBy() {
        return updatedBy;
    }

    /**
     * Returns the id of every shared setting; each is published on the settings topic.
     *
     * @return the ids (= topic keys)
     */
    public static Set<String> ids() {
        return IDS;
    }

    /**
     * Returns the ids of the settings removed with Catametricas and Catavigia (orch.md decision 154).
     *
     * @return the ids (= topic keys), published as tombstones at start-up
     */
    public static Set<String> retired() {
        return RETIRED;
    }
}
