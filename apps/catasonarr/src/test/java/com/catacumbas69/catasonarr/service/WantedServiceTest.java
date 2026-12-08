package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.quality.Qualities;
import com.catacumbas69.catasonarr.quality.QualityModel;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/** Decisions 145 and 149: the Wanted read from what is stored, paged by MongoDB. */
class WantedServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-02T20:00:00Z");

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final Series andor = series(1, "Andor");
    private final Series ark = series(2, "The Ark");
    private WantedService wanted;

    @BeforeEach
    void setUp() {
        wanted = new WantedService(mongo, Clock.fixed(NOW, ZoneOffset.UTC));
        when(mongo.find(any(Query.class), eq(Document.class), eq(WantedService.SERIES))).thenReturn(List.of(
                new Document("_id", 1).append("sortTitle", "andor").append("title", "Andor"),
                new Document("_id", 2).append("sortTitle", "ark").append("title", "The Ark")));
        when(mongo.find(any(Query.class), eq(Series.class))).thenReturn(List.of(andor, ark));
    }

    @Test
    void missing_isOneQuery_withoutAFile_aired_monitored_newestFirst_pagedByMongo() {
        Episode newer = episode(11, 1, 1, 2, "2026-02-01T00:00:00Z", 0);
        when(mongo.count(any(Query.class), eq(WantedService.EPISODES))).thenReturn(51L);
        when(mongo.find(any(Query.class), eq(Episode.class))).thenReturn(List.of(newer));

        WantedService.Page page = wanted.missing(true, "episodes.airDateUtc", false, 2, 50);

        ArgumentCaptor<Query> asked = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(asked.capture(), eq(Episode.class));
        Document q = asked.getValue().getQueryObject();
        assertThat(q.get("episodeFileId")).isEqualTo(0);
        assertThat(q.get("airDateUtc", Document.class).get("$lt")).isEqualTo(NOW);
        assertThat(q.get("monitored")).isEqualTo(true);
        assertThat(q.get("seriesId", Document.class)).containsKey("$in");
        assertThat(asked.getValue().getSkip()).isEqualTo(50);
        assertThat(asked.getValue().getLimit()).isEqualTo(50);
        assertThat(asked.getValue().getSortObject()).containsEntry("airDateUtc", -1).containsEntry("id", -1);
        assertThat(page.total()).isEqualTo(51);
        assertThat(page.records()).extracting(w -> w.episode().id()).containsExactly(11);
        assertThat(page.records().get(0).series()).isSameAs(andor);
        assertThat(page.records().get(0).file()).isNull();
    }

    @Test
    void missing_unmonitoredToo_dropsTheMonitoredConditions() {
        when(mongo.count(any(Query.class), eq(WantedService.EPISODES))).thenReturn(0L);

        wanted.missing(false, null, false, 1, 50);

        ArgumentCaptor<Query> asked = ArgumentCaptor.forClass(Query.class);
        verify(mongo).count(asked.capture(), eq(WantedService.EPISODES));
        assertThat(asked.getValue().getQueryObject()).doesNotContainKeys("monitored", "seriesId");
        verify(mongo, never()).find(any(Query.class), eq(Episode.class));
    }

    @Test
    void missing_ofSomeSeries_keepsOnlyThoseThatAreAlsoMonitored() {
        when(mongo.count(any(Query.class), eq(WantedService.EPISODES))).thenReturn(0L);

        // Decision 158: the page's filter by name; 3 is not monitored (not in the series' query)
        wanted.missing(true, List.of(2, 3), "episodes.airDateUtc", false, 1, 50);

        ArgumentCaptor<Query> asked = ArgumentCaptor.forClass(Query.class);
        verify(mongo).count(asked.capture(), eq(WantedService.EPISODES));
        assertThat(asked.getValue().getQueryObject().get("seriesId", Document.class).get("$in"))
                .isEqualTo(List.of(2));
    }

    @Test
    void counts_ofSomeSeries_unmonitoredToo_narrowBothLists() {
        when(mongo.find(any(Query.class), eq(Document.class), eq(WantedService.FILES))).thenReturn(List.of());

        wanted.counts(false, List.of(1));

        ArgumentCaptor<Query> missing = ArgumentCaptor.forClass(Query.class);
        verify(mongo).count(missing.capture(), eq(WantedService.EPISODES));
        assertThat(missing.getValue().getQueryObject().get("seriesId", Document.class).get("$in"))
                .isEqualTo(List.of(1));
        assertThat(missing.getValue().getQueryObject()).doesNotContainKey("monitored");
        ArgumentCaptor<Query> files = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(files.capture(), eq(Document.class), eq(WantedService.FILES));
        assertThat(files.getValue().getQueryObject().get("seriesId", Document.class).get("$in"))
                .isEqualTo(List.of(1));
    }

    @Test
    void cutoffUnmet_isTheEpisodesOfTheFilesBelowIt_withTheirStoredScore() {
        when(mongo.find(any(Query.class), eq(Document.class), eq(WantedService.FILES)))
                .thenReturn(List.of(new Document("_id", 5)));
        when(mongo.count(any(Query.class), eq(WantedService.EPISODES))).thenReturn(1L);
        when(mongo.find(any(Query.class), eq(Episode.class)))
                .thenReturn(List.of(episode(12, 1, 1, 3, "2026-01-05T00:00:00Z", 5)));
        EpisodeFile file = file(5, Qualities.HDTV_720P, 30);
        when(mongo.find(any(Query.class), eq(EpisodeFile.class))).thenReturn(List.of(file));

        WantedService.Page page = wanted.cutoffUnmet(true, "episodes.airDateUtc", false, 1, 50);

        ArgumentCaptor<Query> files = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(files.capture(), eq(Document.class), eq(WantedService.FILES));
        assertThat(files.getValue().getQueryObject().get("cutoffNotMet")).isEqualTo(true);
        ArgumentCaptor<Query> episodes = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(episodes.capture(), eq(Episode.class));
        assertThat(episodes.getValue().getQueryObject().get("episodeFileId", Document.class).get("$in"))
                .isEqualTo(List.of(5));
        assertThat(page.records()).singleElement().satisfies(w -> {
            assertThat(w.file()).isSameAs(file);
            assertThat(w.score()).isEqualTo(30);
        });
    }

    @Test
    void cutoffUnmet_withNoFileBelowIt_readsNoEpisode() {
        when(mongo.find(any(Query.class), eq(Document.class), eq(WantedService.FILES))).thenReturn(List.of());

        assertThat(wanted.cutoffUnmet(true, null, false, 1, 50).total()).isZero();
        verify(mongo, never()).count(any(Query.class), eq(WantedService.EPISODES));
    }

    @Test
    void bySeries_sortsOnlyIdsHere_andReadsThePageWhole() {
        when(mongo.count(any(Query.class), eq(WantedService.EPISODES))).thenReturn(3L);
        when(mongo.find(any(Query.class), eq(Document.class), eq(WantedService.EPISODES))).thenReturn(List.of(
                light(1, 2, 1, 2, "2026-01-02T00:00:00Z"), light(2, 1, 2, 1, "2026-01-03T00:00:00Z"),
                light(3, 1, 1, 5, "2026-01-01T00:00:00Z")));
        when(mongo.find(any(Query.class), eq(Episode.class))).thenReturn(List.of(
                episode(1, 2, 1, 2, "2026-01-02T00:00:00Z", 0), episode(3, 1, 1, 5, "2026-01-01T00:00:00Z", 0)));

        WantedService.Page page = wanted.missing(true, "series.sortTitle", true, 1, 2);

        // Andor's two, newest first among equals; The Ark (sorted as "ark") is on the next page
        ArgumentCaptor<Query> whole = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(whole.capture(), eq(Episode.class));
        assertThat(whole.getValue().getQueryObject().get("id", Document.class).get("$in")).isEqualTo(List.of(2, 3));
        assertThat(page.total()).isEqualTo(3);
    }

    @Test
    void order_byEpisode_isSeriesSeasonNumber_andByQualityTheFilesRank() {
        Map<Integer, String> titles = Map.of(1, "andor", 2, "ark");
        List<WantedService.Light> list = List.of(
                new WantedService.Light(1, 2, 1, 2, Instant.parse("2026-01-02T00:00:00Z"), 8),
                new WantedService.Light(2, 1, 2, 1, Instant.parse("2026-01-03T00:00:00Z"), 7),
                new WantedService.Light(3, 1, 1, 5, Instant.parse("2026-01-01T00:00:00Z"), 9));

        assertThat(list.stream().sorted(WantedService.order(WantedService.SortBy.EPISODE, titles, Map.of())))
                .extracting(WantedService.Light::id).containsExactly(3, 2, 1);
        assertThat(list.stream().sorted(WantedService.order(WantedService.SortBy.QUALITY, titles,
                Map.of(7, 2, 8, 0, 9, 1)))).extracting(WantedService.Light::id).containsExactly(1, 3, 2);
    }

    @Test
    void fileRanks_lowestQualityFirst_thenLowestScore() {
        Document hd = qualityDoc(10, Qualities.WEBDL_1080P.id(), 0);
        Document sd = qualityDoc(11, Qualities.SDTV.id(), 50);
        Document hdBetter = qualityDoc(12, Qualities.WEBDL_1080P.id(), 20);

        assertThat(WantedService.fileRanks(List.of(hd, sd, hdBetter))).containsEntry(11, 0).containsEntry(10, 1)
                .containsEntry(12, 2);
    }

    @Test
    void sortKeys_asSonarrSendsThem() {
        assertThat(WantedService.SortBy.of("episodes.airDateUtc")).isEqualTo(WantedService.SortBy.AIRED);
        assertThat(WantedService.SortBy.of("series.sortTitle")).isEqualTo(WantedService.SortBy.SERIES);
        assertThat(WantedService.SortBy.of("episodes.title")).isEqualTo(WantedService.SortBy.TITLE);
        assertThat(WantedService.SortBy.of("episode")).isEqualTo(WantedService.SortBy.EPISODE);
        assertThat(WantedService.SortBy.of("quality")).isEqualTo(WantedService.SortBy.QUALITY);
        assertThat(WantedService.SortBy.of(null)).isEqualTo(WantedService.SortBy.AIRED);
    }

    private static Document qualityDoc(int id, int quality, int score) {
        return new Document("_id", id).append("customFormatScore", score)
                .append("quality", new Document("quality", new Document("_id", quality)));
    }

    private static Document light(int id, int seriesId, int season, int number, String aired) {
        return new Document("_id", id).append("seriesId", seriesId).append("seasonNumber", season)
                .append("episodeNumber", number).append("airDateUtc", Date.from(Instant.parse(aired)))
                .append("episodeFileId", 0);
    }

    private static Series series(int id, String title) {
        Series s = mock(Series.class);
        when(s.id()).thenReturn(id);
        when(s.title()).thenReturn(title);
        return s;
    }

    private static EpisodeFile file(int id, com.catacumbas69.catasonarr.quality.Quality quality, int score) {
        return new EpisodeFile(id, 1, 1, List.of(12), "Season 1/x.mkv", 1, null, null, null,
                new QualityModel(quality, null), List.of(), null, null, 0, 0, true, score);
    }

    private static Episode episode(int id, int seriesId, int season, int number, String aired, int fileId) {
        return new Episode(id, seriesId, 0, season, number, null, "Episode " + number, null, null,
                Instant.parse(aired), 0, true, List.of(), fileId);
    }
}
