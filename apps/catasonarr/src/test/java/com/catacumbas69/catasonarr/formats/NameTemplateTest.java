package com.catacumbas69.catasonarr.formats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class NameTemplateTest {

    @Test
    void theSeasonAndTheNumberInTheWholeSeries_areRead_asCarnivalesFilesWriteThem() {
        NameTemplate t = NameTemplate.compile("{series} - {season}x{absolute} - {title}");

        NameTemplate.Reading r = t.read("Carnivale - 2x19 - Damascus, NE").orElseThrow();

        assertThat(r.series()).isEqualTo("Carnivale");
        assertThat(r.season()).isEqualTo(2);
        assertThat(r.absolutes()).containsExactly(19);
        assertThat(r.episodes()).isEmpty();
        assertThat(r.title()).isEqualTo("Damascus, NE");
    }

    @Test
    void separatorsMatchAnySeparators_lettersAnyCase_andAnythingMayFollowTheLastNumber() {
        NameTemplate t = NameTemplate.compile("{series} - S{season}E{episode}");

        NameTemplate.Reading r = t.read("marvels.daredevil.s02e09.720p.webrip.x264-skgtv[ettv]").orElseThrow();

        assertThat(r.series()).isEqualTo("marvels.daredevil");
        assertThat(r.season()).isEqualTo(2);
        assertThat(r.episodes()).containsExactly(9);
        assertThat(t.read("Show S01E01")).isPresent();
        assertThat(t.read("Show S01E01x")).isEmpty();
    }

    @Test
    void aRangeOfEpisodes_andDates_inAnyOrder_areRead_andAnImpossibleDateIsNot() {
        assertThat(NameTemplate.compile("{series} S{season}E{episode}-E{lastepisode}").read("Show S01E01-E03")
                .orElseThrow().episodes()).containsExactly(1, 2, 3);
        assertThat(NameTemplate.compile("{series} {date} {any}").read("The Daily Show 2005.02.20 720p")
                .orElseThrow().airDate()).isEqualTo("2005-02-20");
        NameTemplate dayFirst = NameTemplate.compile("{series} {airday}.{airmonth}.{airyear}");
        assertThat(dayFirst.read("Jornal 20.02.2005").orElseThrow().airDate()).isEqualTo("2005-02-20");
        assertThat(dayFirst.read("Jornal 31.02.2005")).isEmpty();
    }

    @Test
    void aFormatThatCannotFindAnEpisode_orIsWrittenWrong_isRefused_withWhy() {
        assertThatThrownBy(() -> NameTemplate.compile("{series} - {title}")).hasMessageContaining("{episode}");
        assertThatThrownBy(() -> NameTemplate.compile("{foo} {episode}")).hasMessageContaining("{foo} is no tag");
        assertThatThrownBy(() -> NameTemplate.compile("{episode} {episode}")).hasMessageContaining("more than once");
        assertThatThrownBy(() -> NameTemplate.compile("{series}{title} {episode}"))
                .hasMessageContaining("two text tags");
        assertThatThrownBy(() -> NameTemplate.compile("{lastepisode} {absolute}"))
                .hasMessageContaining("{lastepisode} goes with {episode}");
        assertThatThrownBy(() -> NameTemplate.compile("{airyear} {episode}")).hasMessageContaining("{airmonth}");
        assertThatThrownBy(() -> NameTemplate.compile("S{season E{episode}")).hasMessageContaining("brace");
        assertThatThrownBy(() -> NameTemplate.compile("{episode} {absolute}")).hasMessageContaining("one number");
    }
}
