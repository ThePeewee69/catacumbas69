package com.catacumbas69.catarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.catacumbas69.catacommons.events.EventData;
import com.catacumbas69.catacommons.events.EventPublisher;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/** Rule EVT-9, decision 138: the flow a thread works for. */
class FlowTest {

    @Test
    void with_setsTheFlow_andGoesBackToTheOneBefore_alsoWhenTheWorkFails() {
        assertThat(Flow.current()).isNull();
        Flow.run("outer", () -> {
            assertThat(Flow.with("inner", Flow::current)).isEqualTo("inner");
            assertThat(Flow.current()).isEqualTo("outer");
            assertThat(Flow.with(null, Flow::current)).isNull();
            assertThatThrownBy(() -> Flow.run("failing", () -> {
                throw new IllegalStateException("boom");
            })).hasMessage("boom");
            assertThat(Flow.current()).isEqualTo("outer");
        });
        assertThat(Flow.current()).isNull();
    }

    @Test
    void newId_isAUuid() {
        assertThat(UUID.fromString(Flow.newId()).version()).isEqualTo(4);
    }

    @Test
    void events_carryTheCurrentFlow_andNoneOutsideOne() {
        EventPublisher publisher = mock(EventPublisher.class);
        CatarrEvents events = new CatarrEvents(publisher, mock(ApplicationEventPublisher.class));

        Flow.run("flow-1", () -> events.action("download", "completed", "Animal Control S05E09",
                "catasonarr", Map.of("downloadId", "ABC")));
        events.action("series", "refreshed", "Andor (12)", "catasonarr", Map.of());

        verify(publisher).publish(eq("download"), eq("completed"), eq("Animal Control S05E09"), any(EventData.class),
                eq("flow-1"));
        verify(publisher).publish(eq("series"), eq("refreshed"), eq("Andor (12)"), any(EventData.class),
                isNull());
    }
}
