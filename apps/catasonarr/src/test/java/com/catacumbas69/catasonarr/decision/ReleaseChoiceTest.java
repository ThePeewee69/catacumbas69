package com.catacumbas69.catasonarr.decision;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catarr.model.Languages;
import com.catacumbas69.catarr.model.ReleaseInfo;
import com.catacumbas69.catarr.quality.Qualities;
import com.catacumbas69.catarr.quality.QualityModel;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.parser.ParsedEpisodeInfo;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Decision 183: a release with its episodes, quality and languages chosen by hand. */
class ReleaseChoiceTest {

    private static final ReleaseInfo RELEASE = new ReleaseInfo("guid", "Sailor Moon - A Navegante da Lua - S01",
            21_000_000_000L, null, "magnet:?xt=urn:btih:x", "x", null, 3, "Magnet Cat", 25, 0, null, null, 1, 0,
            0);

    @Test
    void theWholeSeason_isASeasonPack_withTheQualityAndLanguagesChosen() {
        List<Episode> season = List.of(episode(1, 1), episode(1, 2), episode(1, 3));
        RemoteEpisode r = ReleaseChoice.chosen(found(), series(), season, season,
                new QualityModel(Qualities.WEBDL_1080P, null), List.of(Languages.UNKNOWN));

        assertThat(r.chosen).isTrue();
        assertThat(r.series.id()).isEqualTo(7);
        assertThat(r.episodeIds()).hasSize(3);
        assertThat(r.parsed.fullSeason).isTrue();
        assertThat(r.parsed.seasonNumber).isEqualTo(1);
        assertThat(r.parsed.episodeNumbers).isEmpty();
        assertThat(r.parsed.quality.quality).isEqualTo(Qualities.WEBDL_1080P);
        assertThat(r.languages).containsExactly(Languages.UNKNOWN);
        assertThat(r.releaseSource).isEqualTo("InteractiveSearch");
        assertThat(ReleaseChoice.criteria(r).kind()).isEqualTo("season");
    }

    @Test
    void someEpisodes_areThoseEpisodes_andWhatTheNameSaid_staysUnlessChosen() {
        RemoteEpisode found = found();
        found.parsed.quality = new QualityModel(Qualities.HDTV_720P, null);
        List<Episode> season = List.of(episode(1, 1), episode(1, 2), episode(1, 3));

        RemoteEpisode r = ReleaseChoice.chosen(found, series(), List.of(season.get(1)), season, null, null);

        assertThat(r.parsed.fullSeason).isFalse();
        assertThat(r.parsed.episodeNumbers).containsExactly(2);
        assertThat(r.parsed.quality.quality).isEqualTo(Qualities.HDTV_720P);
        assertThat(ReleaseChoice.criteria(r).kind()).isEqualTo("single");
        assertThat(ReleaseChoice.criteria(r).episodeNumber()).isEqualTo(2);
        assertThat(found.parsed.seriesTitle).as("the release found is left as it was").isNull();
    }

    private static RemoteEpisode found() {
        RemoteEpisode r = new RemoteEpisode();
        r.release = RELEASE;
        r.parsed = new ParsedEpisodeInfo();
        return r;
    }

    private static Episode episode(int season, int number) {
        return new Episode(season * 100 + number, 7, 0, season, number, null, "Episode", null, null, null, 0, true,
                List.of(), null);
    }

    private static Series series() {
        return new Series(7, 0, 0, 0, 0, null, "Bishoujo Senshi Sailor Moon", null, null, null, null, null, null,
                null, 0, 0, null, null, List.of(), null, null, null, List.of(), List.of(), List.of(), null, 0, true,
                true, "all", false, "standard", null, null, null, null, null, null, null, null, null);
    }
}
