package com.catacumbas69.catarr.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.model.TaskRun;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.NotFoundException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

/** Decision 153: the scheduled tasks, run now, switched off, and Recyclarr's beside them. */
class ScheduledTasksTest {

    private final Map<String, TaskRun> runs = new ConcurrentHashMap<>();
    private final MongoTemplate mongo = TaskTrackerTest.memory(runs);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final RecyclarrClient recyclarr = mock(RecyclarrClient.class);
    private final AtomicInteger rss = new AtomicInteger();
    private ScheduledTasks tasks;

    private ScheduledTasks tasks(Duration firstAfter) {
        TaskTracker tracker = new TaskTracker(mongo, events, Clock.systemUTC(), Duration.ofDays(7),
                new CatarrCollections("catasonarr_"), new CatarrApp("catasonarr", "Catasonarr"));
        ScheduledJob job = new ScheduledJob("rss-sync", "RSS sync", "Reads the RSS feeds", Duration.ofMinutes(1),
                firstAfter, () -> {
                    rss.incrementAndGet();
                    return "48 releases read";
                });
        tasks = new ScheduledTasks(new Jobs(List.of(job)), tracker, recyclarr, mongo, events,
                Clock.systemUTC(), new CatarrCollections("catasonarr_"), new CatarrApp("catasonarr", "Catasonarr"));
        return tasks;
    }

    @AfterEach
    void tearDown() {
        if (tasks != null) {
            tasks.stop();
        }
    }

    @Test
    void started_runsEachTaskAfterItsFirstWait_andKeepsTheRun() throws InterruptedException {
        tasks(Duration.ZERO).started(null);

        verify(events, timeout(2000)).action(eq("task"), eq("completed"), eq("RSS sync"),
                eq("catasonarr"), anyMap());
        TaskRun run = runs.values().iterator().next();
        assertThat(run.kind()).isEqualTo("scheduled");
        assertThat(run.trigger()).isEqualTo("schedule");
        assertThat(run.message()).isEqualTo("48 releases read");
        // The next run is counted from the end of this one, a moment after the event
        ScheduledTasks.Scheduled shown = tasks.list().get(0);
        for (int i = 0; i < 40 && !shown.next().isAfter(Instant.now().plusSeconds(50)); i++) {
            Thread.sleep(50);
            shown = tasks.list().get(0);
        }
        assertThat(shown.schedule()).isEqualTo("every minute");
        assertThat(shown.enabled()).isTrue();
        assertThat(shown.next()).isAfter(Instant.now().plusSeconds(50));
    }

    @Test
    void runNow_runsAtOnce_askedByWho() {
        tasks(Duration.ofHours(1)).started(null);

        String id = tasks.runNow("rss-sync", "hugo");

        verify(events, timeout(2000)).action(eq("task"), eq("completed"), eq("RSS sync"), eq("hugo"), anyMap());
        assertThat(runs.get(id).trigger()).isEqualTo("manual");
        assertThat(runs.get(id).actor()).isEqualTo("hugo");
    }

    @Test
    void switchedOff_isSkipped_butRunNowStillRuns() throws InterruptedException {
        when(mongo.findById("scheduledTasks", Document.class, "catasonarr_config"))
                .thenReturn(new Document("disabled", List.of("rss-sync")));
        tasks(Duration.ZERO).started(null);
        Thread.sleep(300);

        assertThat(rss).hasValue(0);
        assertThat(tasks.list().get(0).enabled()).isFalse();

        tasks.runNow("rss-sync", "hugo");
        verify(events, timeout(2000)).action(eq("task"), eq("completed"), eq("RSS sync"), eq("hugo"), anyMap());
        assertThat(rss).hasValue(1);
    }

    @Test
    void enable_keepsTheTasksSwitchedOffAndTellsIt() {
        tasks(Duration.ofHours(1));

        tasks.enable("rss-sync", false, "hugo");

        verify(mongo).save(argThat((Document d) -> "scheduledTasks".equals(d.get("_id"))
                && List.of("rss-sync").equals(d.get("disabled"))), eq("catasonarr_config"));
        verify(events).action(eq("task"), eq("disabled"), eq("RSS sync"), eq("hugo"), anyMap());
    }

    @Test
    void enable_whatIsAlreadyOn_changesNothing() {
        tasks(Duration.ofHours(1));

        tasks.enable("rss-sync", true, "hugo");

        verify(mongo, never()).save(any(Document.class), anyString());
        verify(events, never()).action(anyString(), anyString(), anyString(), anyString(), anyMap());
    }

    @Test
    void unknownTask_isNotFound() {
        tasks(Duration.ofHours(1));

        assertThatThrownBy(() -> tasks.runNow("nope", "hugo")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void recyclarr_isShownWithItsSchedule_andCannotBeSwitchedHere() {
        when(recyclarr.configured()).thenReturn(true);
        Instant next = Instant.parse("2026-12-07T04:17:00Z");
        when(recyclarr.schedule()).thenReturn(new RecyclarrClient.Schedule(true, "17 4 * * *", "Europe/Lisbon",
                null, next));
        tasks(Duration.ofHours(1));

        ScheduledTasks.Scheduled r = tasks.list().get(1);
        assertThat(r.key()).isEqualTo("recyclarr-sync");
        assertThat(r.schedule()).isEqualTo("17 4 * * * (Europe/Lisbon)");
        assertThat(r.next()).isEqualTo(next);
        assertThat(r.external()).isTrue();
        assertThat(r.canSwitch()).isFalse();
    }

    @Test
    void recyclarr_notAnswering_isSaid() {
        when(recyclarr.configured()).thenReturn(true);
        tasks(Duration.ofHours(1));

        ScheduledTasks.Scheduled r = tasks.list().get(1);
        assertThat(r.schedule()).isEqualTo("Recyclarr does not answer");
        assertThat(r.next()).isNull();
    }

    @Test
    void words_sayTheScheduleAsAPersonWould() {
        assertThat(ScheduledTasks.words(Duration.ofMinutes(1))).isEqualTo("every minute");
        assertThat(ScheduledTasks.words(Duration.ofMinutes(10))).isEqualTo("every 10 minutes");
        assertThat(ScheduledTasks.words(Duration.ofHours(12))).isEqualTo("every 12 hours");
        assertThat(ScheduledTasks.words(Duration.ofDays(1))).isEqualTo("every day");
        assertThat(ScheduledTasks.words(Duration.ofSeconds(30))).isEqualTo("every 30 s");
    }
}
