package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catasonarr.model.Episode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Decision 138: the subject of a download flow's events. */
class FlowSubjectsTest {

    @Test
    void subject_namesTheSeriesAndItsEpisodes() {
        assertThat(FlowSubjects.subject("Animal Control", List.of(episode(5, 9)))).isEqualTo("Animal Control S05E09");
        assertThat(FlowSubjects.subject("Animal Control", List.of(episode(5, 10), episode(5, 9))))
                .isEqualTo("Animal Control S05E09-E10");
        assertThat(FlowSubjects.subject("Animal Control", List.of(episode(5, 1), episode(4, 12))))
                .isEqualTo("Animal Control S04-S05");
        assertThat(FlowSubjects.subject("Animal Control", List.of())).isEqualTo("Animal Control");
    }

    private static Episode episode(int season, int number) {
        return new Episode(season * 100 + number, 7, 0, season, number, null, null, null, null, null, 0, true,
                List.of(), 0);
    }
}
