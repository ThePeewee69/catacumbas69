package com.catacumbas69.catacommons.consumers;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Waits, on shutdown, for the tombstones that take a replica out of Catapulsar's panels. */
final class Tombstones {

    private static final Logger LOG = LoggerFactory.getLogger(Tombstones.class);

    private Tombstones() {
    }

    /**
     * Waits for every tombstone together, at most {@code seconds} in all, and says how many were not written.
     *
     * @param sent the tombstones being sent
     * @param seconds how long to wait for all of them
     * @param panel where the replica stays if they are not written, for the log
     */
    static void await(List<CompletableFuture<?>> sent, long seconds, String panel) {
        if (sent.isEmpty()) {
            return;
        }
        try {
            CompletableFuture.allOf(sent.toArray(CompletableFuture[]::new)).get(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Replica not cleared from the {}: interrupted", panel);
        } catch (TimeoutException e) {
            long left = sent.stream().filter(f -> !f.isDone()).count();
            LOG.warn("Replica not cleared from the {}: {} of {} not written within {} s", panel, left, sent.size(),
                    seconds);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            LOG.warn("Replica not cleared from the {}: {}", panel, cause.getMessage());
        }
    }
}
