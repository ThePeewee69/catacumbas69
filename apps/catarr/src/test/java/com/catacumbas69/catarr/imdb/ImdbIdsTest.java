package com.catacumbas69.catarr.imdb;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ImdbIdsTest {

    @Test
    void ids_goBothWays_withSevenDigitsAtLeast() {
        assertThat(ImdbIds.number("tt0944947")).isEqualTo(944947);
        assertThat(ImdbIds.id(944947)).isEqualTo("tt0944947");
        assertThat(ImdbIds.id(12345678)).isEqualTo("tt12345678");
        assertThat(ImdbIds.number("nm0000001")).isEqualTo(-1);
        assertThat(ImdbIds.number(null)).isEqualTo(-1);
    }

    @Test
    void searchText_isLowerCase_withoutAccents_wordsApartByOneSpace() {
        assertThat(ImdbIds.searchText("Amélie:  Le Film!")).isEqualTo("amelie le film");
    }

    @Test
    void aTsvLine_givesNullForTheMissing_andKeepsTheLastValueWhole() {
        assertThat(TsvReader.split("tt1\ttvSeries\t\\N", 4)).containsExactly("tt1", "tvSeries", null, null);
        assertThat(TsvReader.split("a\tb\tc\td", 3)).containsExactly("a", "b", "c\td");
    }
}
