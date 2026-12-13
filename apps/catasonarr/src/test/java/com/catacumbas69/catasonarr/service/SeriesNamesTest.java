package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.model.SeriesTitles;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Decision 146: the name a series goes by, and every name it is found by. */
class SeriesNamesTest {

    private static final SeriesTitles HEIST = new SeriesTitles("Money Heist", "La Casa de Papel", null, "Money Heist");

    @Test
    void title_isTheChosenName_orTvmazesWhenNotKnown() {
        assertThat(SeriesNames.title(HEIST, SeriesNames.ORIGINAL, "x")).isEqualTo("La Casa de Papel");
        assertThat(SeriesNames.title(HEIST, SeriesNames.PORTUGUESE, "x")).isEqualTo("Money Heist");
        assertThat(SeriesNames.title(null, SeriesNames.ORIGINAL, "Before")).isEqualTo("Before");
    }

    @Test
    void choice_ofASeriesFromBeforeChoices_isTvmazes() {
        Series s = mock(Series.class);
        assertThat(SeriesNames.choice(s)).isEqualTo(SeriesNames.TVMAZE);
        when(s.titleChoice()).thenReturn(SeriesNames.ORIGINAL);
        assertThat(SeriesNames.choice(s)).isEqualTo(SeriesNames.ORIGINAL);
    }

    @Test
    void searchTitles_startWithTheNameItGoesBy_withoutRepeats() {
        Series s = mock(Series.class);
        when(s.title()).thenReturn("A Casa de Papel");
        when(s.titles()).thenReturn(new SeriesTitles("Money Heist", "La Casa de Papel", "A Casa de Papel",
                "money heist"));

        assertThat(SeriesNames.searchTitles(s)).containsExactly("A Casa de Papel", "La Casa de Papel", "money heist");
        assertThat(SeriesNames.allTitles(s)).contains("A Casa de Papel", "La Casa de Papel", "money heist");
    }

    @Test
    void savedSearchTerms_areSearchedFirst_butNeverRecogniseAReleasesSeries() {
        Series s = mock(Series.class);
        when(s.title()).thenReturn("Bishoujo Senshi Sailor Moon");
        when(s.searchTerms()).thenReturn(List.of("Sailor Moon", "bishoujo senshi sailor moon"));

        assertThat(SeriesNames.searchTitles(s)).containsExactly("Sailor Moon", "bishoujo senshi sailor moon");
        assertThat(SeriesNames.allTitles(s)).containsExactly("Bishoujo Senshi Sailor Moon");
    }

    @Test
    void latin_tellsAlphabets() {
        assertThat(SeriesNames.latin("Shangri-La Frontier: Kusoge Hunter")).isTrue();
        assertThat(SeriesNames.latin("Ação 2.0")).isTrue();
        assertThat(SeriesNames.latin("シャングリラ・フロンティア")).isFalse();
        assertThat(SeriesNames.latin("오징어 게임")).isFalse();
    }

    @Test
    void merge_keepsWhatWasKnown_whenTmdbDidNotAnswer() {
        SeriesTitles now = new SeriesTitles("Money Heist", null, null, null);

        assertThat(SeriesNames.merge(now, HEIST)).isEqualTo(HEIST);
        assertThat(SeriesNames.merge(now, null)).isEqualTo(now);
    }
}
