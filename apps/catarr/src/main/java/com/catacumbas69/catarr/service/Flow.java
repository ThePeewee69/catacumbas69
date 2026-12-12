package com.catacumbas69.catarr.service;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * The flow the current thread works for (orch.md rule EVT-9, decision 138): one search request and everything it
 * leads to (the grab, the download, the import, the removal from the client, Plex's scan and the end of each
 * episode's download) share one id, the {@code trackingid} of every event they publish, so Catapulsar's audit can
 * show the whole flow. A grab keeps the id in its history, which is how the download's later events find it.
 */
public final class Flow {

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private Flow() {
    }

    /**
     * The current thread's flow.
     *
     * @return its id, or {@code null} outside a flow
     */
    public static String current() {
        return CURRENT.get();
    }

    /**
     * A new flow's id.
     *
     * @return a random UUID
     */
    public static String newId() {
        return UUID.randomUUID().toString();
    }

    /**
     * Does some work in a flow, then goes back to the flow before.
     *
     * @param id the flow, or {@code null} for none
     * @param work the work
     * @param <T> what it gives
     * @return what it gave
     */
    public static <T> T with(String id, Supplier<T> work) {
        String before = CURRENT.get();
        set(id);
        try {
            return work.get();
        } finally {
            set(before);
        }
    }

    /**
     * Does some work in a flow, then goes back to the flow before.
     *
     * @param id the flow, or {@code null} for none
     * @param work the work
     */
    public static void run(String id, Runnable work) {
        with(id, () -> {
            work.run();
            return null;
        });
    }

    private static void set(String id) {
        if (id == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(id);
        }
    }
}
