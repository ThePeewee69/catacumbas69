package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.model.CustomFormat;
import com.catacumbas69.catarr.model.FormatItem;
import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.quality.Qualities;
import com.catacumbas69.catarr.quality.QualityModel;
import com.catacumbas69.catarr.service.QualityService;
import com.catacumbas69.catasonarr.decision.CustomFormatCalculator.ConditionCheck;
import com.catacumbas69.catasonarr.decision.CustomFormatCalculator.FormatCheck;
import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Series;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Decision 152: what a file's score is made of. */
class FileScoresTest {

    private final EpisodeFileService files = mock(EpisodeFileService.class);
    private final Library library = mock(Library.class);
    private final CustomFormatCalculator calculator = mock(CustomFormatCalculator.class);
    private final FileScores scores = new FileScores(files, library, calculator);
    private final Series series = mock(Series.class);
    private final CustomFormat web = new CustomFormat(2, "WEB", false, List.of());
    private final CustomFormat tier = new CustomFormat(3, "WEB Tier 01", false, List.of());
    private final CustomFormat x265 = new CustomFormat(4, "x265", false, List.of());

    @Test
    void theScore_itsPieces_andWhatItLacks() {
        QualityProfile hd = QualityService.defaultProfiles().stream().filter(p -> p.name().equals("HD-1080p"))
                .findFirst().orElseThrow();
        QualityProfile profile = new QualityProfile(7, "Séries", true, hd.cutoff(), hd.items(), 0, 100, 1,
                List.of(new FormatItem(2, 10), new FormatItem(3, 1750), new FormatItem(4, -10000)));
        EpisodeFile file = new EpisodeFile(5, 1, 1, List.of(9), "Season 1/x.mkv", 1, null, "x.WEB-DL", "FLUX",
                new QualityModel(Qualities.WEBDL_1080P, null), List.of(), null, null, 0, 0, false, 10);
        when(files.get(5)).thenReturn(file);
        when(library.series(1)).thenReturn(Optional.of(series));
        when(library.profile(series)).thenReturn(profile);
        when(calculator.explain(file, series)).thenReturn(List.of(
                new FormatCheck(web, true, List.of(new ConditionCheck("WEBDL", "SourceSpecification", false, false,
                        true))),
                new FormatCheck(tier, false, List.of()),
                new FormatCheck(x265, false, List.of())));

        FileScores.FileScore s = scores.score(5);

        assertThat(s.score()).isEqualTo(10);
        assertThat(s.untilScore()).isEqualTo(100);
        assertThat(s.missingPoints()).isEqualTo(90);
        assertThat(s.maxScore()).isEqualTo(1760);
        assertThat(s.qualityMet()).isTrue();
        assertThat(s.cutoffMet()).isFalse();
        assertThat(s.upgradable()).isTrue();
        assertThat(s.formats()).extracting(FileScores.FormatPart::points).containsExactly(10, 1750, -10000);
        assertThat(s.formats().get(0).conditions()).hasSize(1);
    }
}
