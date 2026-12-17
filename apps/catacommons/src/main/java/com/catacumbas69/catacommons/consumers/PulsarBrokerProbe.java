package com.catacumbas69.catacommons.consumers;

import java.util.concurrent.TimeUnit;
import org.apache.pulsar.client.api.PulsarClient;

/**
 * Checks the app's own connection to the Pulsar broker by looking its events topic up through the client (orch.md
 * decision 191), the way the app produces and consumes; {@link PulsarAdminProbe} checks the admin API.
 */
public class PulsarBrokerProbe implements ConnectionProbe {

    /** How long the broker has to answer. */
    static final long TIMEOUT_SECONDS = 5;

    private final PulsarClient client;
    private final String topic;

    /**
     * Creates the probe.
     *
     * @param client the app's Pulsar client
     * @param topic a topic of the app, e.g. its events topic
     */
    public PulsarBrokerProbe(PulsarClient client, String topic) {
        this.client = client;
        this.topic = topic;
    }

    @Override
    public String name() {
        return PULSAR_BROKER;
    }

    @Override
    public ProbeResult probe() {
        long start = System.nanoTime();
        try {
            client.getPartitionsForTopic(topic).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return ProbeResult.up(elapsed(start));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ProbeResult.down(elapsed(start), "interrupted");
        } catch (Exception e) {
            return ProbeResult.down(elapsed(start), e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private static long elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }
}
