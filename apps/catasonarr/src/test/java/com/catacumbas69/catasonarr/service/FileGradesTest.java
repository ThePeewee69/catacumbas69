package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.model.CustomFormat;
import com.catacumbas69.catarr.model.FormatItem;
import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.quality.Qualities;
import com.catacumbas69.catarr.quality.Quality;
import com.catacumbas69.catarr.quality.QualityModel;
import com.catacumbas69.catarr.service.QualityService;
import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Series;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Decision 149: a file's cutoff and score, worked out when it is written. */
class FileGradesTest {

    private final Library library = mock(Library.class);
    private final CustomFormatCalculator formats = mock(CustomFormatCalculator.class);
    private final FileGrades grades = new FileGrades(library, formats);
    private final Series series = mock(Series.class);
    private final QualityProfile ultraHd = QualityService.defaultProfiles().stream()
            .filter(p -> p.name().equals("Ultra-HD")).findFirst().orElseThrow();

    @Test
    void belowTheProfilesQuality_isBelowTheCutoff() {
        when(formats.forFile(any(), any())).thenReturn(List.of());

        assertThat(grades.grade(file(Qualities.WEBDL_1080P), series, ultraHd).cutoffNotMet()).isTrue();
        assertThat(grades.grade(file(Qualities.WEBDL_2160P), series, ultraHd).cutoffNotMet()).isFalse();
    }

    @Test
    void theFormatsScore_isKept_andBelowTheProfilesMinimumIsBelowTheCutoff() {
        CustomFormat x265 = new CustomFormat(7, "x265", false, List.of());
        when(formats.forFile(any(), any())).thenReturn(List.of(x265));
        QualityProfile scoring = new QualityProfile(ultraHd.id(), ultraHd.name(), false, ultraHd.cutoff(),
                ultraHd.items(), 30, 0, 0, List.of(new FormatItem(7, 25)));

        FileGrades.Grade g = grades.grade(file(Qualities.WEBDL_2160P), series, scoring);

        assertThat(g.score()).isEqualTo(25);
        assertThat(g.cutoffNotMet()).isTrue();
    }

    @Test
    void withoutAProfile_isNotBelowAnything() {
        when(library.series(1)).thenReturn(Optional.empty());

        EpisodeFile graded = grades.graded(file(Qualities.SDTV));

        assertThat(graded.cutoffNotMet()).isFalse();
        assertThat(graded.customFormatScore()).isZero();
    }

    @Test
    void theSameGrade_keepsTheSameFile() {
        EpisodeFile f = file(Qualities.SDTV);

        assertThat(FileGrades.with(f, new FileGrades.Grade(false, 0))).isSameAs(f);
        assertThat(FileGrades.with(f, new FileGrades.Grade(true, 5))).satisfies(c -> {
            assertThat(c.cutoffNotMet()).isTrue();
            assertThat(c.customFormatScore()).isEqualTo(5);
            assertThat(c.relativePath()).isEqualTo(f.relativePath());
        });
    }

    @Test
    void writtenBeforeTheGrade_readsAsNotBelowAndNoScore_untilTheBackfill() {
        EpisodeFile old = new EpisodeFile(3, 1, 1, List.of(9), "Season 1/x.mkv", 1, null, null, null,
                new QualityModel(Qualities.SDTV, null), List.of(), null, null, 0, 0, null, null);
        Episode episode = new Episode(9, 1, 0, 1, 1, null, "Pilot", null, null, null, 0, true, List.of(), null);

        assertThat(old.cutoffNotMet()).isFalse();
        assertThat(old.customFormatScore()).isZero();
        assertThat(episode.episodeFileId()).isZero();
    }

    private static EpisodeFile file(Quality quality) {
        return new EpisodeFile(3, 1, 1, List.of(9), "Season 1/x.mkv", 1, null, null, null,
                new QualityModel(quality, null), List.of(), null, null, 0, 0, false, 0);
    }
}
