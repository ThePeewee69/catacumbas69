package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.model.CalendarFeed;
import com.catacumbas69.catarr.service.CatarrEvents;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

class CalendarServiceTest {

    @Test
    void text_isEscapedAsRfc5545Asks() {
        assertThat(CalendarService.text("A; B, C\\D\nE")).isEqualTo("A\\; B\\, C\\\\D\\nE");
    }

    @Test
    void line_longerThan75Octets_isFolded_andEveryPartFits() {
        StringBuilder out = new StringBuilder();
        CalendarService.line(out, "DESCRIPTION:" + "é".repeat(80));

        String[] parts = out.toString().split("\r\n");
        assertThat(parts.length).isGreaterThan(1);
        for (String part : parts) {
            assertThat(part.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(75);
        }
        assertThat(out.toString().replace("\r\n ", "")).isEqualTo("DESCRIPTION:" + "é".repeat(80) + "\r\n");
    }

    @Test
    void feedToken_isMadeOnce_andOnlyItOpensTheFeed() {
        MongoTemplate mongo = mock(MongoTemplate.class);
        AtomicReference<CalendarFeed> kept = new AtomicReference<>();
        when(mongo.findById(eq(CalendarFeed.ID), eq(CalendarFeed.class))).thenAnswer(i -> kept.get());
        when(mongo.save(any(CalendarFeed.class))).thenAnswer(i -> {
            kept.set(i.getArgument(0));
            return i.getArgument(0);
        });
        CalendarService calendar = new CalendarService(mongo, mock(EpisodeFileService.class),
                mock(CatarrEvents.class));

        String token = calendar.feedToken();

        assertThat(calendar.feedToken()).isEqualTo(token);
        assertThat(token).hasSizeGreaterThanOrEqualTo(32);
        assertThat(calendar.opens(token)).isTrue();
        assertThat(calendar.opens("not-it")).isFalse();
        assertThat(calendar.opens(null)).isFalse();
        assertThat(calendar.renewFeedToken("peewee69")).isNotEqualTo(token);
        assertThat(calendar.opens(token)).isFalse();
    }
}
