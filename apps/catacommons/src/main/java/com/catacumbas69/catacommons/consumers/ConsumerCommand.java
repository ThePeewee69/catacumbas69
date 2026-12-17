package com.catacumbas69.catacommons.consumers;

/**
 * A command for an app's replicas, published by Catapulsar on {@code catacumbas69/<app>/commands} and read by every
 * replica of the app (orch.md decisions 67, 191): {@code pause} and {@code resume} are for its consumers,
 * {@code check} and {@code report} for its connections and its consumers.
 *
 * @param id command id
 * @param instance target replica, or {@code *} for all
 * @param consumer target consumer, or {@code *} for all
 * @param action {@code pause}, {@code resume}, {@code check} or {@code report}
 * @param actor who asked, e.g. the browser address
 * @param at when it was asked (ISO-8601)
 */
public record ConsumerCommand(String id, String instance, String consumer, String action, String actor, String at) {

    /** Every replica or every consumer. */
    public static final String ALL = "*";

    /** Pause the consumer by hand; only {@code resume} ends it. */
    public static final String PAUSE = "pause";

    /** Resume a paused consumer. */
    public static final String RESUME = "resume";

    /** Check the connections now; a dependency down pauses the consumers that need it. */
    public static final String CHECK = "check";

    /**
     * Publish the connections' and consumers' status now: Catapulsar asks when it starts and while its Consumers panel
     * is open, and a replica that does not answer is not shown (orch.md decisions 188, 191).
     */
    public static final String REPORT = "report";

    /**
     * Tells whether the command is meant for a replica.
     *
     * @param target the replica's instance id
     * @return {@code true} for that replica or all
     */
    public boolean forInstance(String target) {
        return ALL.equals(instance) || target.equals(instance);
    }

    /**
     * Tells whether the command is meant for a consumer.
     *
     * @param name the consumer's name
     * @return {@code true} for that consumer or all
     */
    public boolean forConsumer(String name) {
        return consumer == null || ALL.equals(consumer) || name.equals(consumer);
    }
}
