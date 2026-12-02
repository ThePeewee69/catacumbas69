package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.Series;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/** Decision 145: what is missing, and in which order. */
class WantedServiceTest {

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final Library library = mock(Library.class);
    private final Series andor = series(1, "Andor", true);
    private final Series ark = series(2, "The Ark", false);
    private WantedService wanted;

    @BeforeEach
    void setUp() {
        when(library.allSeries()).thenReturn(List.of(andor, ark));
        wanted = new WantedService(mongo, library, mock(CustomFormatCalculator.class),
                Clock.fixed(Instant.parse("2026-12-02T20:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void missing_isWhatAiredWithoutAFile_ofMonitoredSeries_newestFirst() {
        Episode older = episode(10, 1, 1, 1, "2026-01-01T00:00:00Z");
        Episode newer = episode(11, 1, 1, 2, "2026-02-01T00:00:00Z");
        Episode ofUnmonitoredSeries = episode(20, 2, 1, 1, "2026-03-01T00:00:00Z");
        // Only ids are read for all: the files' episodes, and each aired episode's series
        when(mongo.find(any(Query.class), eq(Document.class), eq("catasonarr_episodefiles")))
                .thenReturn(List.of(new Document("_id", 1).append("episodeIds", List.of(12))));
        when(mongo.find(any(Query.class), eq(Document.class), eq("catasonarr_episodes"))).thenReturn(List.of(
                new Document("_id", 10).append("seriesId", 1), new Document("_id", 11).append("seriesId", 1),
                new Document("_id", 12).append("seriesId", 1), new Document("_id", 20).append("seriesId", 2)));
        when(mongo.find(any(Query.class), eq(Episode.class))).thenAnswer(i -> {
            String asked = i.getArgument(0, Query.class).toString();
            return List.of(older, newer, ofUnmonitoredSeries).stream()
                    .filter(e -> asked.contains(String.valueOf(e.id()))).toList();
        });

        assertThat(wanted.missing(true)).extracting(w -> w.episode().id()).containsExactly(11, 10);
        assertThat(wanted.missing(false)).extracting(w -> w.episode().id()).containsExactly(20, 11, 10);
    }

    @Test
    void order_bySeries_thenEpisode_andTiesNewestFirst() {
        List<WantedService.Wanted> list = List.of(
                new WantedService.Wanted(episode(1, 2, 1, 2, "2026-01-02T00:00:00Z"), ark, null, 0),
                new WantedService.Wanted(episode(2, 1, 2, 1, "2026-01-03T00:00:00Z"), andor, null, 0),
                new WantedService.Wanted(episode(3, 1, 1, 5, "2026-01-01T00:00:00Z"), andor, null, 0));

        assertThat(list.stream().sorted(WantedService.order("series.sortTitle", true)))
                .extracting(w -> w.episode().id()).containsExactly(2, 3, 1);
        assertThat(list.stream().sorted(WantedService.order("episode", true)))
                .extracting(w -> w.episode().id()).containsExactly(3, 2, 1);
        assertThat(list.stream().sorted(WantedService.order("episodes.airDateUtc", false)))
                .extracting(w -> w.episode().id()).containsExactly(2, 1, 3);
    }

    private static Series series(int id, String title, boolean monitored) {
        Series s = mock(Series.class);
        when(s.id()).thenReturn(id);
        when(s.title()).thenReturn(title);
        when(s.sortTitle()).thenReturn(title.toLowerCase().replace("the ", ""));
        when(s.monitored()).thenReturn(monitored);
        return s;
    }

    private static Episode episode(int id, int seriesId, int season, int number, String aired) {
        return new Episode(id, seriesId, 0, season, number, null, "Episode " + number, null, null,
                Instant.parse(aired), 0, true, List.of());
    }
}
