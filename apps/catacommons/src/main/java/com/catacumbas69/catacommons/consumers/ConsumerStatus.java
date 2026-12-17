package com.catacumbas69.catacommons.consumers;

/**
 * State of one consumer in one replica, published on the non-persistent topic {@code catacumbas69/<app>/consumers}
 * with the key {@code <instance>/<consumer>} when it changes, at every check and when asked (orch.md decisions 67,
 * 187, 188). A tombstone (no value) is written on shutdown.
 *
 * @param app app name
 * @param instance replica, host name plus a random suffix
 * @param consumer consumer name inside the app, e.g. {@code audit}
 * @param topic topic consumed
 * @param subscription subscription name
 * @param state {@code STARTING}, {@code RUNNING}, {@code PAUSED_AUTO} or {@code PAUSED_MANUAL}
 * @param reason why it is paused, or {@code null}
 * @param changedBy who made the last change: a browser address, or the app
 * @param since when the state began (ISO-8601)
 * @param updatedAt when this status was written (ISO-8601)
 * @param deadLetterTopic where poison messages go, or {@code null}
 * @param maxDeliveries deliveries before a message goes to the dead-letter topic
 * @param lastCheck the last connection check, or {@code null}
 */
public record ConsumerStatus(String app, String instance, String consumer, String topic, String subscription,
                             String state, String reason, String changedBy, String since, String updatedAt,
                             String deadLetterTopic, int maxDeliveries, ConnectionCheck lastCheck) {
}
