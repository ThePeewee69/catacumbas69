package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.model.ReleaseInfo;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catarr.service.Sequences;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.PendingRelease;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/** Decision 156: a held-back release keeps its flow, is told when held and when it goes, once. */
class PendingReleaseServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");
    private static final ReleaseInfo RELEASE = new ReleaseInfo("guid", "Show.S04E03.720p.HDTV", 737, "http://x",
            null, null, "http://info", 3, "TheRARBG (Jackett)", 25, 0, null, NOW, 10, 2, 0);

    /** One event told, with the flow it was told in. */
    private record Told(String type, String trackingId, Map<String, Object> details) {
    }

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final Sequences sequences = mock(Sequences.class);
    private final Library library = mock(Library.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final List<Told> told = new ArrayList<>();
    private PendingReleaseService service;

    @BeforeEach
    void setUp() {
        when(sequences.next(PendingReleaseService.SEQUENCE)).thenReturn(41, 42);
        when(library.series(7)).thenReturn(Optional.empty());
        doAnswer(i -> told.add(new Told(i.getArgument(0) + "." + i.getArgument(1), Flow.current(),
                i.getArgument(4)))).when(events).action(anyString(), anyString(), anyString(), anyString(), anyMap());
        service = new PendingReleaseService(mongo, sequences, library, events, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void aReleaseHeldInASearch_keepsItsFlow_andIsToldAdded() {
        boolean held = Flow.with("flow-1", () -> service.add(7, List.of(9), RELEASE, "delay", "hugo"));

        assertThat(held).isTrue();
        ArgumentCaptor<PendingRelease> saved = ArgumentCaptor.forClass(PendingRelease.class);
        verify(mongo).insert(saved.capture());
        assertThat(saved.getValue().trackingId()).isEqualTo("flow-1");
        assertThat(told).extracting(Told::type).containsExactly("pendingrelease.added");
        assertThat(told.get(0).trackingId()).isEqualTo("flow-1");
        assertThat(told.get(0).details()).containsEntry("release", RELEASE.title())
                .containsEntry("indexer", "TheRARBG (Jackett)").containsEntry("heldBecause", "delay");
    }

    @Test
    void heldAgainByTheRssSync_keepsItsFlowAndTime_andIsNotToldAgain() {
        PendingRelease before = new PendingRelease(5, 7, List.of(9), RELEASE.title(),
                Instant.parse("2026-12-07T10:00:00Z"), RELEASE, "delay", "flow-2");

        service.carry(List.of(before));
        assertThat(service.flowOf(7, RELEASE.title(), 3)).contains("flow-2");
        service.add(7, List.of(9), RELEASE, "delay", "catasonarr");
        service.endCarry("catasonarr");

        ArgumentCaptor<PendingRelease> saved = ArgumentCaptor.forClass(PendingRelease.class);
        verify(mongo).insert(saved.capture());
        assertThat(saved.getValue().trackingId()).isEqualTo("flow-2");
        assertThat(saved.getValue().added()).isEqualTo(before.added());
        assertThat(told).isEmpty();
    }

    @Test
    void notHeldAgainByTheRssSync_isToldRemoved_inItsFlow() {
        service.carry(List.of(new PendingRelease(5, 7, List.of(9), RELEASE.title(), NOW, RELEASE, "delay",
                "flow-3")));

        service.endCarry("catasonarr");

        assertThat(told).extracting(Told::type).containsExactly("pendingrelease.removed");
        assertThat(told.get(0).trackingId()).isEqualTo("flow-3");
        assertThat(told.get(0).details()).containsEntry("reason", "notHeldAgain");
    }

    @Test
    void removedFromTheQueue_isToldRemoved_withWhy() {
        when(mongo.find(any(Query.class), eq(PendingRelease.class))).thenReturn(new ArrayList<>(List.of(
                new PendingRelease(5, 7, List.of(9), RELEASE.title(), NOW, RELEASE, "delay", "flow-4"))));

        service.remove(List.of(5), PendingReleaseService.REMOVED_MANUAL, "hugo");

        assertThat(told).extracting(Told::type).containsExactly("pendingrelease.removed");
        assertThat(told.get(0).trackingId()).isEqualTo("flow-4");
        assertThat(told.get(0).details()).containsEntry("reason", "removed").containsEntry("pendingId", 5);
    }
}
