package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.catacumbas69.catarr.service.BadRequestException;
import org.junit.jupiter.api.Test;

/** Decision 181: what is saved of an interactive search, to search the series by. */
class SearchTitleTest {

    @Test
    void aSeasonOrEpisodeAtTheEnd_isLeftOut() {
        assertThat(SeriesService.searchTitle("Bishoujo Senshi Sailor Moon S01"))
                .isEqualTo("Bishoujo Senshi Sailor Moon");
        assertThat(SeriesService.searchTitle("Andor S02E01E02")).isEqualTo("Andor");
        assertThat(SeriesService.searchTitle(" The Office 3x05 ")).isEqualTo("The Office");
        assertThat(SeriesService.searchTitle("One Piece Season 2")).isEqualTo("One Piece");
    }

    @Test
    void anythingElse_isKeptAsWritten() {
        assertThat(SeriesService.searchTitle("Andor 2022")).isEqualTo("Andor 2022");
        assertThat(SeriesService.searchTitle("Sailor Moon Crystal")).isEqualTo("Sailor Moon Crystal");
    }

    @Test
    void nothingLeft_isRefused() {
        assertThatThrownBy(() -> SeriesService.searchTitle(" S01")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> SeriesService.searchTitle("")).isInstanceOf(BadRequestException.class);
    }
}
