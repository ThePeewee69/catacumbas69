package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catasonarr.quality.Qualities;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Decision 151: each series' scores and qualities, from MongoDB's groups. */
class SeriesScoresTest {

    private final List<SeriesScores.Light> series = List.of(
            new SeriesScores.Light(1, "Andor", "andor", 4),
            new SeriesScores.Light(2, "The Ark", "ark", 4));
    private final int webdl = Qualities.WEBDL_1080P.id();
    private final int hdtv = Qualities.HDTV_720P.id();

    @Test
    void lowestAndAverage_filesByScoreAndQuality_andBelowTheCutoff() {
        List<SeriesScores.SeriesScore> found = SeriesScores.summarize(series, List.of(
                new SeriesScores.Group(1, 50, webdl, false, 3),
                new SeriesScores.Group(1, -100, webdl, true, 1),
                new SeriesScores.Group(1, 0, hdtv, true, 2)), null);

        SeriesScores.SeriesScore andor = found.get(0);
        assertThat(andor.files()).isEqualTo(6);
        assertThat(andor.minScore()).isEqualTo(-100);
        assertThat(andor.averageScore()).isEqualTo(8.3);
        assertThat(andor.cutoffUnmet()).isEqualTo(3);
        assertThat(andor.scores()).extracting(SeriesScores.ScoreCount::score).containsExactly(50, 0, -100);
        assertThat(andor.qualities()).extracting(SeriesScores.QualityCount::files).containsExactly(4, 2);
        // A series without files is listed, with no score
        assertThat(found.get(1).files()).isZero();
        assertThat(found.get(1).minScore()).isNull();
    }

    @Test
    void byQuality_onlyTheSeriesWithAFileOfIt() {
        List<SeriesScores.SeriesScore> found = SeriesScores.summarize(series, List.of(
                new SeriesScores.Group(1, 0, hdtv, false, 2),
                new SeriesScores.Group(2, 0, webdl, false, 1)), hdtv);

        assertThat(found).extracting(SeriesScores.SeriesScore::seriesId).containsExactly(1);
    }
}
