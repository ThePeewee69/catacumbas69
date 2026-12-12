package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.quality.Qualities;
import com.catacumbas69.catarr.quality.QualityModel;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Series;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** Decision 149: the stored fields filled in at start and graded again when a profile changes. */
class WantedRecalculatorTest {

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final FileGrades grades = mock(FileGrades.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final BulkOperations fileWrites = mock(BulkOperations.class);
    private final BulkOperations episodeWrites = mock(BulkOperations.class);
    private final Series andor = series(1, "Andor", 4);
    private final EpisodeFile wasMet = file(10, List.of(100), false, 0);
    private final EpisodeFile same = file(11, List.of(101, 102), false, 10);
    private WantedRecalculator recalculator;

    @BeforeEach
    void setUp() {
        recalculator = new WantedRecalculator(mongo, grades, events, mock(CatasonarrSetup.class),
                Clock.fixed(Instant.parse("2026-12-04T10:00:00Z"), ZoneOffset.UTC),
                // A real tracker on its own mocks: it runs the work it is given (orch.md decision 153)
                new com.catacumbas69.catarr.tasks.TaskTracker(mock(MongoTemplate.class),
                        mock(CatarrEvents.class), Clock.systemUTC(), java.time.Duration.ofDays(7),
                                new CatarrCollections("catasonarr_"), new CatarrApp("catasonarr", "Catasonarr")));
        when(mongo.bulkOps(any(BulkOperations.BulkMode.class), eq(EpisodeFile.class))).thenReturn(fileWrites);
        when(mongo.bulkOps(any(BulkOperations.BulkMode.class), eq(Episode.class))).thenReturn(episodeWrites);
        when(mongo.find(any(Query.class), eq(EpisodeFile.class))).thenReturn(List.of(wasMet, same));
        when(grades.grade(eq(wasMet), any(), any())).thenReturn(new FileGrades.Grade(true, 0));
        when(grades.grade(eq(same), any(), any())).thenReturn(new FileGrades.Grade(false, 10));
    }

    @Test
    void recalculating_writesOnlyTheFilesWhoseGradeChanged_andCountsTheFlips() {
        WantedRecalculator.SeriesCount c = recalculator.recalculate(andor, mock(QualityProfile.class), false);

        verify(fileWrites, times(1)).updateOne(any(Query.class), any(Update.class));
        verify(fileWrites).execute();
        verify(mongo, never()).bulkOps(any(BulkOperations.BulkMode.class), eq(Episode.class));
        assertThat(c.files()).isEqualTo(2);
        assertThat(c.cutoffUnmet()).isEqualTo(1);
        assertThat(c.changed()).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aProfileChange_recalculatesItsSeries_andSendsOneSummaryWithTheCountsOfEach() {
        when(mongo.find(any(Query.class), eq(Series.class))).thenReturn(List.of(andor));

        recalculator.recalculate(WantedStale.profiles("qualityprofile", Set.of(4), "HD-1080p (4)", "hugo"));

        ArgumentCaptor<Query> which = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(which.capture(), eq(Series.class));
        assertThat(which.getValue().getQueryObject().toJson()).contains("qualityProfileId");
        ArgumentCaptor<Map<String, Object>> details = ArgumentCaptor.forClass(Map.class);
        verify(events).action(eq("wanted"), eq("recalculated"), eq("qualityprofile HD-1080p (4)"), eq("hugo"),
                details.capture());
        assertThat(details.getValue()).containsEntry("series", 1).containsEntry("changed", 1)
                .containsEntry("cutoffUnmet", 1);
        assertThat((List<Map<String, Object>>) details.getValue().get("bySeries")).singleElement()
                .satisfies(m -> assertThat(m).containsEntry("seriesId", 1).containsEntry("title", "Andor")
                        .containsEntry("cutoffUnmet", 1));
    }

    @Test
    void theBackfill_writesEveryGrade_linksTheEpisodes_betweenAStartAndAnEnd() {
        when(mongo.find(any(Query.class), eq(Series.class))).thenReturn(List.of(andor));
        when(mongo.find(any(Query.class), eq(Document.class), eq("catasonarr_episodes"))).thenReturn(List.of(
                new Document("_id", 100), new Document("_id", 101).append("episodeFileId", 11),
                new Document("_id", 102).append("episodeFileId", 0), new Document("_id", 103)));

        recalculator.backfill();

        verify(fileWrites, times(2)).updateOne(any(Query.class), any(Update.class));
        // 100 and 103 had no field, 102 pointed at no file: three written, 101 was right
        verify(episodeWrites, times(3)).updateOne(any(Query.class), any(Update.class));
        verify(events).action(eq("wanted"), eq("backfillStarted"), anyString(), eq(CatasonarrActor.SELF),
                anyMap());
        verify(events).action(eq("wanted"), eq("backfillFinished"), anyString(), eq(CatasonarrActor.SELF),
                anyMap());
        assertThat(recalculator.status().done()).isEqualTo(1);
    }

    @Test
    void nothingLacking_noBackfill() {
        when(mongo.exists(any(Query.class), eq("catasonarr_episodes"))).thenReturn(false);
        when(mongo.exists(any(Query.class), eq("catasonarr_episodefiles"))).thenReturn(false);

        recalculator.backfillIfNeeded();

        verify(events, never()).action(eq("wanted"), eq("backfillStarted"), anyString(), anyString(), anyMap());
        assertThat(recalculator.status().calculating()).isFalse();
    }

    private static Series series(int id, String title, int profileId) {
        Series s = mock(Series.class);
        when(s.id()).thenReturn(id);
        when(s.title()).thenReturn(title);
        when(s.qualityProfileId()).thenReturn(profileId);
        return s;
    }

    private static EpisodeFile file(int id, List<Integer> episodes, boolean cutoffNotMet, int score) {
        return new EpisodeFile(id, 1, 1, episodes, "Season 1/x.mkv", 1, null, null, null,
                new QualityModel(Qualities.HDTV_720P, null), List.of(), null, null, 0, 0, cutoffNotMet, score);
    }
}
