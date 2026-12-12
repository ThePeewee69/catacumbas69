package com.catacumbas69.catarr.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.model.TaskRun;
import com.catacumbas69.catarr.service.CatarrEvents;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

/** Decision 153: every background run kept and told. */
class TaskTrackerTest {

    /** A clock moved by hand. */
    static final class MovingClock extends Clock {
        private Instant now = Instant.parse("2026-12-06T04:17:00Z");

        void move(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /**
     * MongoDB kept in a map: save and findById of the runs.
     *
     * @param runs the map
     * @return the mock
     */
    static MongoTemplate memory(Map<String, TaskRun> runs) {
        MongoTemplate mongo = mock(MongoTemplate.class);
        when(mongo.save(any(TaskRun.class))).thenAnswer(a -> {
            TaskRun r = a.getArgument(0);
            runs.put(r.id(), r);
            return r;
        });
        when(mongo.findById(anyString(), eq(TaskRun.class))).thenAnswer(a -> runs.get(a.<String>getArgument(0)));
        return mongo;
    }

    private final Map<String, TaskRun> runs = new ConcurrentHashMap<>();
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final MovingClock clock = new MovingClock();
    private final TaskTracker tracker = new TaskTracker(memory(runs), events, clock, Duration.ofDays(7),
            new CatarrCollections("catasonarr_"), new CatarrApp("catasonarr", "Catasonarr"));

    @Test
    void run_keepsWhatItDidAndHowLongItTook() {
        String said = tracker.run("rss-sync", "RSS sync", "scheduled", "schedule", "catasonarr", () -> {
            clock.move(Duration.ofMillis(5230));
            return "48 releases read, none grabbed";
        });

        assertThat(said).isEqualTo("48 releases read, none grabbed");
        TaskRun run = runs.values().iterator().next();
        assertThat(run.status()).isEqualTo("completed");
        assertThat(run.durationMs()).isEqualTo(5230L);
        assertThat(run.message()).isEqualTo("48 releases read, none grabbed");
        assertThat(run.endedAt()).isEqualTo(clock.instant());
        verify(events).action(eq("task"), eq("started"), eq("RSS sync"), eq("catasonarr"), anyMap());
        verify(events).action(eq("task"), eq("completed"), eq("RSS sync"), eq("catasonarr"),
                argThat(d -> Long.valueOf(5230).equals(d.get("durationMs")) && "rss-sync".equals(d.get("task"))
                        && "scheduled".equals(d.get("kind"))));
    }

    @Test
    void progress_isWhatTheRunSays_cappedAt100_andForgottenWhenItEnds() {
        String id = tracker.begin("backup", "Backup", "internal", "manual", "peewee69");

        tracker.progress(id, 140, "episodes: 500 of 900 records");
        assertThat(tracker.progressOf(id)).isEqualTo(new TaskTracker.Progress(100, "episodes: 500 of 900 records"));

        tracker.complete(id, "made");
        assertThat(tracker.progressOf(id)).isNull();
        assertThat(tracker.progressOf(null)).isNull();
    }

    @Test
    void run_withNothingToSay_saysNothingToDo() {
        tracker.run("indexer-tests", "Test indexers", "scheduled", "schedule", "catasonarr", () -> null);

        assertThat(runs.values().iterator().next().message()).isEqualTo("Nothing to do");
    }

    @Test
    void run_thatFails_isKeptAsFailedAndThrowsAgain() {
        assertThatThrownBy(() -> tracker.run("series-refresh", "Refresh series", "scheduled", "schedule",
                "catasonarr", () -> {
                    throw new IllegalStateException("TVmaze answered HTTP 429");
                })).hasMessage("TVmaze answered HTTP 429");

        TaskRun run = runs.values().iterator().next();
        assertThat(run.status()).isEqualTo("failed");
        assertThat(run.message()).isEqualTo("TVmaze answered HTTP 429");
        verify(events).action(eq("task"), eq("failed"), eq("Refresh series"), eq("catasonarr"),
                argThat(d -> "TVmaze answered HTTP 429".equals(d.get("message"))));
    }

    @Test
    void queued_thenCancelled_neverRuns() {
        String id = tracker.queue("command:rescanseries", "RescanSeries", "command", "manual", "hugo", 42);

        assertThat(tracker.cancel(id, "hugo")).isTrue();
        AtomicBoolean ran = new AtomicBoolean();
        assertThat(tracker.runQueued(id, () -> {
            ran.set(true);
            return "done";
        })).isNull();

        assertThat(ran).isFalse();
        assertThat(runs.get(id).status()).isEqualTo("cancelled");
        assertThat(runs.get(id).message()).isEqualTo("Cancelled by hugo");
        assertThat(runs.get(id).commandId()).isEqualTo(42);
        verify(events).action(eq("task"), eq("cancelled"), eq("RescanSeries"), eq("hugo"),
                argThat(d -> Integer.valueOf(42).equals(d.get("commandId"))));
    }

    @Test
    void queued_waitsBeforeItStarts_andTheTimeIsCountedFromTheStart() {
        String id = tracker.queue("wanted-recalculation", "Wanted: grade again", "internal", "event", "hugo", null);
        clock.move(Duration.ofSeconds(30));

        tracker.runQueued(id, () -> {
            clock.move(Duration.ofSeconds(2));
            return "120 episodes graded";
        });

        TaskRun run = runs.get(id);
        assertThat(run.status()).isEqualTo("completed");
        assertThat(run.startedAt()).isEqualTo(run.queuedAt().plusSeconds(30));
        assertThat(run.durationMs()).isEqualTo(2000L);
    }

    @Test
    void started_cannotBeCancelled() {
        String id = tracker.begin("trash-guides", "Read the TRaSH Guides", "internal", "manual", "hugo");

        assertThat(tracker.cancel(id, "hugo")).isFalse();
        assertThat(runs.get(id).status()).isEqualTo("running");
    }

    @Test
    void mongoDbDown_theWorkStillRuns() {
        MongoTemplate down = mock(MongoTemplate.class);
        when(down.save(any(TaskRun.class))).thenThrow(new IllegalStateException("MongoDB down"));
        TaskTracker blind = new TaskTracker(down, events, clock, Duration.ofDays(7),
                new CatarrCollections("catasonarr_"), new CatarrApp("catasonarr", "Catasonarr"));

        assertThat(blind.run("series-list", "Series list", "scheduled", "schedule", "catasonarr", () -> "warm"))
                .isEqualTo("warm");
    }

    @Test
    void pulsarDown_theWorkStillRuns() {
        org.mockito.Mockito.doThrow(new IllegalStateException("Pulsar down")).when(events)
                .action(anyString(), anyString(), anyString(), anyString(), anyMap());

        assertThat(tracker.run("jackett-sync", "Jackett sync", "scheduled", "schedule", "catasonarr", () -> "ok"))
                .isEqualTo("ok");
        assertThat(runs.values().iterator().next().status()).isEqualTo("completed");
    }
}
