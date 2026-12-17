package com.catacumbas69.catacommons;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * The background threads of catacommons: {@link #executor()} for provisioning, registrations and the readers'
 * retries, whose work may wait on Pulsar or HTTP for a few seconds (provisioning at start does); and
 * {@link #retries()}, only for the retries of the messages sent, which never wait, so a message is retried on time
 * even while provisioning runs.
 *
 * <p>Wrapped in its own type on purpose: a {@link ScheduledExecutorService} bean would stop Spring Boot from
 * creating the app's own task scheduler, and {@code @Scheduled} methods would then run on this thread.
 */
public class CatacommonsScheduler implements AutoCloseable {

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("catacommons").daemon(true).factory());
    private final ScheduledExecutorService retries = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("catacommons-retries").daemon(true).factory());

    /**
     * Returns the executor.
     *
     * @return the scheduled executor
     */
    public ScheduledExecutorService executor() {
        return executor;
    }

    /**
     * Returns the executor of the messages' retries: only work that never waits.
     *
     * @return the scheduled executor
     */
    public ScheduledExecutorService retries() {
        return retries;
    }

    /** Stops the threads; retries not yet started are dropped. */
    @Override
    public void close() {
        executor.shutdownNow();
        retries.shutdownNow();
    }
}
