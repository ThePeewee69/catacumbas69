package com.catacumbas69.catarr.tasks;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RecyclarrSyncsTest {

    private static final Instant FIRST = Instant.parse("2026-12-27T23:33:48Z");

    private final TaskTracker tracker = mock(TaskTracker.class);
    private final Clock clock = mock(Clock.class);
    private final RecyclarrSyncs syncs = new RecyclarrSyncs(tracker, clock);

    @Test
    void aSync_endsAtItsLastRequest_andSaysWhatItChanged() {
        started();

        syncs.request("GET");
        syncs.request("PUT");
        syncs.stop();

        verify(tracker, times(1)).begin("recyclarr-sync", "Recyclarr sync", "recyclarr", "recyclarr",
                "api-key@recyclarr");
        verify(tracker).complete("run-1", "2 requests, 1 of them changes", FIRST.plusSeconds(2));
    }

    @Test
    void aSyncThatOnlyRead_changedNothing() {
        started();

        syncs.request("GET");
        syncs.request("GET");
        syncs.stop();

        verify(tracker).complete(eq("run-1"), eq("Nothing changed (2 requests)"), eq(FIRST.plusSeconds(2)));
    }

    private void started() {
        when(clock.instant()).thenReturn(FIRST, FIRST.plusSeconds(2));
        when(tracker.begin(anyString(), anyString(), anyString(), anyString(), anyString())).thenReturn("run-1");
    }
}
