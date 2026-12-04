package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catasonarr.model.Episode;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.Test;

/** Decision 139: the history sorts by any column, over the whole history. */
class HistoryOrderTest {

    private static final Map<Integer, String> TITLES = Map.of(1, "andor", 2, "animal control");
    private static final Map<Integer, Episode> EPISODES = Map.of(
            10, episode(10, 2, 5, 9), 11, episode(11, 2, 5, 10), 12, episode(12, 1, 1, 1));

    @Test
    void key_readsSonarrsNamesAndThePages() {
        assertThat(HistoryOrder.key("series.sortTitle")).isEqualTo("series");
        assertThat(HistoryOrder.key("episode.airDateUtc")).isEqualTo("episode");
        assertThat(HistoryOrder.key("sourceTitle")).isEqualTo("sourceTitle");
        assertThat(HistoryOrder.key("eventType")).isEqualTo("eventType");
        assertThat(HistoryOrder.key("quality")).isEqualTo("quality");
        assertThat(HistoryOrder.key("nonsense")).isEqualTo("date");
        assertThat(HistoryOrder.key(null)).isEqualTo("date");
    }

    @Test
    void series_byItsSortTitle_thenNewestFirst() {
        List<HistoryOrder.Keys> keys = List.of(keys(1, 2, 10, "2026-12-01T10:00:00Z", 3),
                keys(2, 1, 12, "2026-12-01T09:00:00Z", 3), keys(3, 2, 11, "2026-12-01T11:00:00Z", 3));

        assertThat(sorted(keys, "series", true)).containsExactly(2, 3, 1);
        assertThat(sorted(keys, "series", false)).containsExactly(3, 1, 2);
    }

    @Test
    void episode_byItsSeries_thenSeasonAndNumber() {
        List<HistoryOrder.Keys> keys = List.of(keys(1, 2, 11, "2026-12-01T10:00:00Z", 3),
                keys(2, 2, 10, "2026-12-01T09:00:00Z", 3), keys(3, 1, 12, "2026-12-01T11:00:00Z", 3));

        assertThat(sorted(keys, "episode", true)).containsExactly(3, 2, 1);
    }

    @Test
    void quality_byItsWeight() {
        List<HistoryOrder.Keys> keys = List.of(keys(1, 1, 12, "2026-12-01T10:00:00Z", 7),
                keys(2, 1, 12, "2026-12-01T09:00:00Z", 1), keys(3, 1, 12, "2026-12-01T11:00:00Z", 19));

        assertThat(sorted(keys, "quality", false)).containsExactly(3, 1, 2);
    }

    @Test
    void keys_readTheQualityWhereMongoDbKeepsIt_asUnderscoreId() {
        Document stored = new Document("_id", 5).append("seriesId", 7).append("episodeId", 9)
                .append("date", Date.from(Instant.parse("2026-12-01T21:07:07Z")))
                .append("quality", new Document("quality", new Document("_id", 9).append("name", "HDTV-1080p"))
                        .append("revision", new Document("version", 2).append("real", 0)));

        assertThat(HistoryService.keys(stored)).isEqualTo(new HistoryOrder.Keys(5, 7, 9,
                Instant.parse("2026-12-01T21:07:07Z"), 9, 2, 0));
    }

    private static List<Integer> sorted(List<HistoryOrder.Keys> keys, String key, boolean ascending) {
        return keys.stream().sorted(HistoryOrder.comparator(key, TITLES, EPISODES, ascending))
                .map(HistoryOrder.Keys::id).toList();
    }

    private static HistoryOrder.Keys keys(int id, int seriesId, int episodeId, String date, int qualityId) {
        return new HistoryOrder.Keys(id, seriesId, episodeId, Instant.parse(date), qualityId, 1, 0);
    }

    private static Episode episode(int id, int seriesId, int season, int number) {
        return new Episode(id, seriesId, 0, season, number, null, null, null, null, null, 0, true, List.of(), 0);
    }
}
