package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.quality.Qualities;
import com.catacumbas69.catarr.quality.QualityModel;
import com.catacumbas69.catarr.service.Sequences;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** Decision 149: a file's writes grade it and point its episodes at it. */
class EpisodeFileServiceTest {

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final FileGrades grades = mock(FileGrades.class);
    private final EpisodeFileService files = new EpisodeFileService(mongo, mock(Sequences.class), grades);
    private final EpisodeFile file = new EpisodeFile(5, 1, 1, List.of(9, 10), "Season 1/x.mkv", 1, null, null, null,
            new QualityModel(Qualities.HDTV_720P, null), List.of(), null, null, 0, 0, false, 0);

    @Test
    void saving_keepsTheFileGraded_andPointsItsEpisodesAtIt() {
        EpisodeFile graded = FileGrades.with(file, new FileGrades.Grade(true, 15));
        when(grades.graded(file)).thenReturn(graded);

        assertThat(files.save(file)).isSameAs(graded);

        verify(mongo).save(graded);
        ArgumentCaptor<Query> which = ArgumentCaptor.forClass(Query.class);
        ArgumentCaptor<Update> what = ArgumentCaptor.forClass(Update.class);
        verify(mongo, times(2)).updateMulti(which.capture(), what.capture(), eq(Episode.class));
        // First those it no longer holds go to no file, then its own point at it
        assertThat(which.getAllValues().get(0).getQueryObject().toJson()).contains("\"episodeFileId\": 5", "$nin");
        assertThat(what.getAllValues().get(0).getUpdateObject().toJson()).contains("\"episodeFileId\": 0");
        assertThat(which.getAllValues().get(1).getQueryObject().toJson()).contains("$in");
        assertThat(what.getAllValues().get(1).getUpdateObject().toJson()).contains("\"episodeFileId\": 5");
    }

    @Test
    void deleting_leavesItsEpisodesWithoutAFile() {
        files.delete(5);

        ArgumentCaptor<Update> what = ArgumentCaptor.forClass(Update.class);
        verify(mongo).updateMulti(any(Query.class), what.capture(), eq(Episode.class));
        assertThat(what.getValue().getUpdateObject().toJson()).contains("\"episodeFileId\": 0");
    }
}
