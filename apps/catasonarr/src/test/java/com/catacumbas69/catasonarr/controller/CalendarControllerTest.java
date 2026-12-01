package com.catacumbas69.catasonarr.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.catacumbas69.catasonarr.service.BadRequestException;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class CalendarControllerTest {

    @Test
    void moment_takesWhatSonarrsClientsSend() {
        assertThat(CalendarController.moment("2026-12-01T10:00:00Z", "start"))
                .isEqualTo(Instant.parse("2026-12-01T10:00:00Z"));
        assertThat(CalendarController.moment("2026-12-01T10:00:00.000+01:00", "start"))
                .isEqualTo(Instant.parse("2026-12-01T09:00:00Z"));
        assertThat(CalendarController.moment("2026-12-01", "start")).isEqualTo(Instant.parse("2026-12-01T00:00:00Z"));
    }

    @Test
    void moment_notADate_isRefused() {
        assertThatThrownBy(() -> CalendarController.moment("soon", "end")).isInstanceOf(BadRequestException.class);
    }
}
