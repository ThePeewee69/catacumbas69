package com.catacumbas69.catarr.tasks;

import com.catacumbas69.catarr.config.ApiKeyAuthenticationFilter;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Service;

/**
 * A Recyclarr sync, as Catasonarr sees it (orch.md decision 153): the requests through {@code /recyclarr} that come
 * close together are one run in System → Tasks, from the first to the last before 30 seconds without one, with how
 * many requests and changes it made.
 */
@Service
public class RecyclarrSyncs {

    private static final long QUIET_SECONDS = 30;

    private final TaskTracker tracker;
    private final Clock clock;
    private final ScheduledExecutorService closer = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual()
            .name("recyclarr-sync").factory());
    private String run;
    private int requests;
    private int changes;
    private Instant last;
    private ScheduledFuture<?> closing;

    /**
     * Creates the service.
     *
     * @param tracker the runs
     * @param clock the time
     */
    public RecyclarrSyncs(TaskTracker tracker, Clock clock) {
        this.tracker = tracker;
        this.clock = clock;
    }

    /**
     * A request through {@code /recyclarr}.
     *
     * @param method its method: anything but GET changes something
     */
    public synchronized void request(String method) {
        if (run == null) {
            run = tracker.begin("recyclarr-sync", "Recyclarr sync", "recyclarr", "recyclarr",
                    ApiKeyAuthenticationFilter.RECYCLARR);
            requests = 0;
            changes = 0;
        }
        requests++;
        last = clock.instant();
        if (!"GET".equalsIgnoreCase(method)) {
            changes++;
        }
        if (closing != null) {
            closing.cancel(false);
        }
        closing = closer.schedule(this::close, QUIET_SECONDS, TimeUnit.SECONDS);
    }

    private synchronized void close() {
        if (run != null) {
            tracker.complete(run, changes == 0
                    ? "Nothing changed (" + requests + " requests)"
                    : requests + " requests, " + changes + " of them changes", last);
            run = null;
        }
    }

    /** Ends what is open, and the thread. */
    @PreDestroy
    public void stop() {
        close();
        closer.shutdownNow();
    }
}
