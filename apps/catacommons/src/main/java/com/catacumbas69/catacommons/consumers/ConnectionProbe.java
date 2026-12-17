package com.catacumbas69.catacommons.consumers;

/**
 * Checks one connection of the app now, e.g. MongoDB, Pulsar or a service outside (orch.md decision 191). Apps
 * declare their probes as beans, or as {@link ConnectionProbes} when they change at run time;
 * {@link ConnectionMonitor} runs them at start, at every full hour and when asked, and {@link ConsumerControl} before
 * an automatic resume.
 */
public interface ConnectionProbe {

    /** Name of the MongoDB probe. */
    String MONGODB = "mongodb";

    /** Name of the Pulsar admin API probe. */
    String PULSAR = "pulsar-admin";

    /** Name of the Pulsar broker probe: the client's own connection (orch.md decision 191). */
    String PULSAR_BROKER = "pulsar-broker";

    /**
     * Returns the dependency's name.
     *
     * @return e.g. {@link #MONGODB}
     */
    String name();

    /**
     * Checks the dependency; never throws.
     *
     * @return the result
     */
    ProbeResult probe();

    /**
     * Tells whether the connection is to a service outside the platform (a download client, Plex, Grafana): one that
     * is down is shown, recorded and alerted on, but pauses nothing (orch.md decision 191).
     *
     * @return {@code false} for MongoDB and Pulsar
     */
    default boolean external() {
        return false;
    }
}
