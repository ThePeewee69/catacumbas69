package com.catacumbas69.catasonarr.indexers;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.Series;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Decision 181: what the interactive search's field shows at first, as each kind of series is searched. */
class DefaultTermTest {

    @Test
    void aSeason_isTheTitleAndTheSeason() {
        assertThat(ReleaseSearchService.defaultTerm(series("Sailor Moon", "standard"), null, 1))
                .isEqualTo("Sailor Moon S01");
    }

    @Test
    void anEpisode_isTheTitleAndItsCode_withoutMarks() {
        assertThat(ReleaseSearchService.defaultTerm(series("'Allo 'Allo!", "standard"), episode(9, 6, null, null), 9))
                .isEqualTo("Allo Allo S09E06");
    }

    @Test
    void dailyAndAnimeAndSpecials_areSearchedAsTheirKind() {
        assertThat(ReleaseSearchService.defaultTerm(series("The Daily Show", "daily"),
                episode(2026, 1, null, "2026-12-10"), 2026)).isEqualTo("The Daily Show 2026 12 10");
        assertThat(ReleaseSearchService.defaultTerm(series("One Piece", "anime"), episode(22, 5, 1100, null), 22))
                .isEqualTo("One Piece 1100");
        Episode special = new Episode(1, 7, 0, 0, 1, null, "The Making Of", null, null, null, 0, true, List.of(), null);
        assertThat(ReleaseSearchService.defaultTerm(series("Andor", "standard"), special, 0))
                .isEqualTo("Andor The Making Of");
    }

    private static Episode episode(int season, int number, Integer absolute, String airDate) {
        return new Episode(1, 7, 0, season, number, absolute, "Episode", null, airDate, null, 0, true, List.of(),
                null);
    }

    private static Series series(String title, String type) {
        return new Series(7, 0, 0, 0, 0, null, title, null, null, null, null, null, null, null, 0, 0, null,
                null, List.of(), null, null, null, List.of(), List.of(), List.of(), null, 0, true, true, "all", false,
                type, null, null, null, null, null, null, null, null, null);
    }
}
