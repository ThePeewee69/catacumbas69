package com.catacumbas69.catasonarr.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catasonarr.model.Episode;
import java.util.List;
import org.junit.jupiter.api.Test;

class NameFallbackTest {

    @Test
    void theSeasonAndEpisodeWrittenTogether_afterTheSeriesName_areRead() {
        assertThat(NameFallback.numberInName("Allo Allo - 101 - The Fallen Madonna", 1)).contains(1);
        assertThat(NameFallback.numberInName("Allo Allo - 306 - The Great Un-Escape", 3)).contains(6);
        assertThat(NameFallback.numberInName("Allo Allo - 306 - The Great Un-Escape", 2)).isEmpty();
        assertThat(NameFallback.numberInName("Show 2010 Pilot", 2)).isEmpty();
    }

    @Test
    void theEpisodesTitle_inTheName_tellsIt_theFoldersSeasonFirst_theLongestWinning() {
        List<Episode> episodes = List.of(episode(1, 0, 3, "The Gateau from the Chateau"),
                episode(2, 2, 7, "The Gateau"), episode(3, 1, 1, "The Fallen Madonna"), episode(4, 0, 9, "Pilot"));

        assertThat(NameFallback.byTitle(episodes,
                "Allo Allo Season 2 Xmas special The Gateau from the Chateau (Klinkerhoffen in Control)", 2))
                .map(Episode::id).contains(2);
        assertThat(NameFallback.byTitle(episodes,
                "Allo Allo Xmas special The Gateau from the Chateau (Klinkerhoffen in Control)", null))
                .map(Episode::id).contains(1);
        assertThat(NameFallback.byTitle(episodes, "Allo Allo - 100 - Pilot", 1)).map(Episode::id).contains(4);
        assertThat(NameFallback.byTitle(episodes, "Allo Allo - 999 - Nothing Known", 1)).isEmpty();
    }

    private static Episode episode(int id, int season, int number, String title) {
        return new Episode(id, 1, id, season, number, null, title, null, null, null, 30, true, List.of(), null);
    }
}
