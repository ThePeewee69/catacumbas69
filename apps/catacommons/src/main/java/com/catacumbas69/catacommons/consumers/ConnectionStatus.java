package com.catacumbas69.catacommons.consumers;

/**
 * State of one connection of one replica (orch.md decision 191), published on the non-persistent topic
 * {@code catacumbas69/<app>/connections} with the key {@code <instance>/<connection>} when it changes, at every check
 * and when asked. A tombstone (no value) is written on shutdown, and for a connection the app no longer has.
 *
 * @param app app name
 * @param instance replica, host name plus a random suffix
 * @param connection what it connects to, e.g. {@code mongodb}, {@code pulsar-broker}, {@code download-client:qbit}
 * @param external {@code true} for a service outside the platform: shown, recorded and alerted on, never pausing
 * @param up whether it answered at the last check, or worked at the last operation
 * @param since when it went up or down (ISO-8601)
 * @param checkedAt when it was last checked or used (ISO-8601)
 * @param checkedBy who checked: a browser address, the app for its own checks, {@code operation} for a failure or a
 *        success seen while working
 * @param millis how long the last check took
 * @param error why it is down, or {@code null}
 */
public record ConnectionStatus(String app, String instance, String connection, boolean external, boolean up,
                               String since, String checkedAt, String checkedBy, long millis, String error) {
}
