package com.catacumbas69.catasonarr.metadata;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catarr.imdb.OmdbEpisode;
import com.catacumbas69.catarr.model.ImdbTitle;
import com.catacumbas69.catasonarr.model.Ratings;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ImdbMergeTest {

    @Test
    void imdbWins_whereItSays_butAPlaceholderNeverReplacesATitle_andTheTimeOfDayStaysTvmazes() {
        SeriesInfo tv = series(List.of(tv(11, 1, 1, "Pilot", "2026-01-05", "2026-01-06T02:00:00Z"),
                tv(12, 1, 2, "TBA", "2026-01-12", "2026-01-13T02:00:00Z")));
        List<ImdbTitle> imdb = List.of(imdb("tt0000101", 1, 1, "Episode #1.1", 8.1),
                imdb("tt0000102", 1, 2, "The Second One", 7.9));
        Map<Integer, List<OmdbEpisode>> omdb = Map.of(1, List.of(
                new OmdbEpisode("tt0000101", 1, "Episode #1.1", LocalDate.parse("2026-01-05"), 8.1),
                new OmdbEpisode("tt0000102", 2, "The Second One", LocalDate.parse("2026-01-13"), 7.9)));

        ImdbMerge.Merged m = ImdbMerge.merge(tv, seriesRow(), imdb, omdb, false);

        EpisodeInfo first = m.info().episodes().get(0);
        EpisodeInfo second = m.info().episodes().get(1);
        assertThat(first.title()).isEqualTo("Pilot");
        assertThat(second.title()).isEqualTo("The Second One");
        assertThat(second.airDate()).isEqualTo("2026-01-13");
        assertThat(second.airDateUtc()).isEqualTo(Instant.parse("2026-01-14T02:00:00Z"));
        assertThat(m.info().ratings()).isEqualTo(new Ratings(5000, 8.4));
        assertThat(m.info().status()).isEqualTo("ended");
        assertThat(m.seriesFields()).contains("rating", "status");
        assertThat(m.episodes()).extracting(n -> n.fields()).containsExactly(List.of(), List.of("title", "airDate"));
        assertThat(m.differingSeasons()).isEmpty();
    }

    @Test
    void anEpisodeIsPairedByItsTitle_soOneMoreOnOneSide_shiftsNothing() {
        SeriesInfo tv = series(List.of(tv(11, 1, 1, "The British Are Coming", null, null),
                tv(12, 1, 2, "The Fallen Madonna", null, null), tv(21, 2, 1, "Six Big Boobies", null, null)));
        List<ImdbTitle> imdb = List.of(imdb("tt0000101", 1, 1, "The Fallen Madonna", 7.5),
                imdb("tt0000201", 2, 1, "Six Big Boobies", 7.9));

        ImdbMerge.Merged asTvmaze = ImdbMerge.merge(tv, null, imdb, Map.of(), false);
        ImdbMerge.Merged asImdb = ImdbMerge.merge(tv, null, imdb, Map.of(), true);

        assertThat(asTvmaze.episodes()).extracting(n -> n.imdbId() + "@" + n.season() + "x" + n.episode())
                .containsExactlyInAnyOrder("tt0000101@1x2", "tt0000201@2x1");
        assertThat(asTvmaze.differingSeasons()).containsExactly(1);
        assertThat(asImdb.info().episodes()).extracting(e -> e.title() + ":" + e.seasonNumber() + "x"
                + e.episodeNumber()).contains("The Fallen Madonna:1x1", "Six Big Boobies:2x1");
    }

    @Test
    void aSeasonWithFewerEpisodesOnImdb_keepsTvmazes_whileAnEpisodeOnlyImdbHasIsAdded() {
        SeriesInfo tv = series(List.of(tv(11, 1, 1, "A", "2025-01-01", null), tv(12, 1, 2, "B", "2025-01-08", null),
                tv(13, 1, 3, "C", "2025-01-15", null), tv(21, 2, 1, "D", "2026-01-01", null)));
        List<ImdbTitle> imdb = List.of(imdb("tt0000101", 1, 1, "A", null), imdb("tt0000102", 1, 2, "B", null),
                imdb("tt0000201", 2, 1, "D", null), imdb("tt0000202", 2, 2, "E", null));

        ImdbMerge.Merged m = ImdbMerge.merge(tv, null, imdb, Map.of(), false);

        assertThat(m.differingSeasons()).isEmpty();
        assertThat(m.info().episodes()).extracting(EpisodeInfo::tvMazeId).containsExactly(11, 12, 13, 21, -202);
        assertThat(m.info().episodes().get(4).title()).isEqualTo("E");
    }

    @Test
    void numberedAsImdb_theEpisodesAreTakenInOrder_withTheirIdsAndFilesKept() {
        SeriesInfo tv = series(List.of(tv(11, 1, 1, "A", null, null), tv(12, 1, 2, "B", null, null),
                tv(13, 1, 3, "C", null, null), tv(14, 1, 4, "D", null, null)));
        List<ImdbTitle> imdb = List.of(imdb("tt0000101", 1, 1, "A", null), imdb("tt0000102", 1, 2, "B", null),
                imdb("tt0000201", 2, 1, "C", null));

        ImdbMerge.Merged m = ImdbMerge.merge(tv, null, imdb, Map.of(), true);

        assertThat(m.info().episodes()).extracting(e -> e.tvMazeId() + ":" + e.seasonNumber() + "x"
                + e.episodeNumber()).containsExactly("11:1x1", "12:1x2", "13:2x1", "14:2x2");
    }

    @Test
    void placeholders_areKnown() {
        assertThat(ImdbMerge.placeholder("Episode #3.1")).isTrue();
        assertThat(ImdbMerge.placeholder("Episode 12")).isTrue();
        assertThat(ImdbMerge.placeholder("TBA")).isTrue();
        assertThat(ImdbMerge.placeholder("Episode of the Year")).isFalse();
    }

    private static SeriesInfo series(List<EpisodeInfo> episodes) {
        return new SeriesInfo(1, 2, 3, 0, "tt0000100", "Show", "continuing", "", "HBO", "21:00", 50, 2026, null,
                null, List.of("Drama"), new Ratings(0, 7.0), null, List.of(), List.of(), episodes, null);
    }

    private static ImdbTitle seriesRow() {
        return new ImdbTitle("tt0000100", "tvSeries", "Show", "Show", 2026, 2026, 50, List.of("Drama"), 8.4, 5000,
                null, null, null, "show", null, 1L);
    }

    private static EpisodeInfo tv(int id, int season, int number, String title, String day, String utc) {
        return new EpisodeInfo(id, season, number, null, title, null, day, utc == null ? null : Instant.parse(utc),
                50, List.of());
    }

    private static ImdbTitle imdb(String id, int season, int number, String title, Double rating) {
        return new ImdbTitle(id, "tvEpisode", title, title, 2026, null, null, List.of(), rating, null, "tt0000100",
                season, number, null, null, 1L);
    }
}
