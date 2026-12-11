package com.catacumbas69.catasonarr.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catasonarr.decision.ReleaseMatcher;
import com.catacumbas69.catasonarr.metadata.MetadataService;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.BadRequestException;
import com.catacumbas69.catasonarr.service.CatasonarrEvents;
import com.catacumbas69.catasonarr.service.EpisodeFileService;
import com.catacumbas69.catasonarr.service.MatchSuspects;
import com.catacumbas69.catasonarr.service.SeriesService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

/** Decision 176: Fix match swaps two series' folders and links the files again, moving nothing on the NAS. */
class FixMatchTest {

    @TempDir
    Path root;

    private final SeriesService series = mock(SeriesService.class);
    private final EpisodeFileService files = mock(EpisodeFileService.class);
    private final ReleaseMatcher matcher = mock(ReleaseMatcher.class);
    private final EpisodeImporter importer = mock(EpisodeImporter.class);
    private final RecycleBin recycleBin = mock(RecycleBin.class);
    private final CatasonarrEvents events = mock(CatasonarrEvents.class);
    private final MatchSuspects suspects = mock(MatchSuspects.class);
    private final FixMatch fix = new FixMatch(series, files, matcher, importer, recycleBin,
            mock(MetadataService.class), events, suspects);

    @Test
    void aSeriesInTheLibrary_swapsFolders_andTheFilesAreLinkedToItsEpisodes() throws Exception {
        Path anime = Files.createDirectories(root.resolve("One Piece/Season #01"));
        Files.writeString(anime.resolve("One Piece - S01E01.mkv"), "video");
        Path live = Files.createDirectories(root.resolve("One Piece (2023)"));
        Series liveAction = series(2, 392276, "One Piece", root.resolve("One Piece").toString());
        Series theAnime = series(5, 81797, "One Piece", live.toString());
        EpisodeFile wrong = new EpisodeFile(40, 2, 1, List.of(200), "Season #01/One Piece - S01E01.mkv", 5, null,
                null, null, null, List.of(), null, null, 0, 0, false, 0);
        when(series.get(2)).thenReturn(liveAction);
        when(series.byTvdb(81797)).thenReturn(Optional.of(theAnime));
        when(files.bySeries(2)).thenReturn(List.of(wrong));
        when(files.bySeries(5)).thenReturn(List.of());
        Series animeNow = series(5, 81797, "One Piece", root.resolve("One Piece").toString());
        Series liveNow = series(2, 392276, "One Piece", live.toString());
        when(series.repoint(5, root.resolve("One Piece").toString(), "peewee69")).thenReturn(animeNow);
        when(series.repoint(2, live.toString(), "peewee69")).thenReturn(liveNow);
        Episode first = mock(Episode.class);
        when(first.id()).thenReturn(9001);
        when(first.seasonNumber()).thenReturn(1);
        when(matcher.episodesFor(any(), eq(animeNow))).thenReturn(List.of(first));

        List<FixMatch.Outcome> done = fix.fix(2, 81797, "peewee69");

        assertThat(done).extracting(FixMatch.Outcome::seriesId).containsExactly(5, 2);
        assertThat(done.get(0).relinked()).isEqualTo(1);
        ArgumentCaptor<EpisodeFile> saved = ArgumentCaptor.forClass(EpisodeFile.class);
        verify(files).save(saved.capture());
        assertThat(saved.getValue().seriesId()).isEqualTo(5);
        assertThat(saved.getValue().episodeIds()).containsExactly(9001);
        assertThat(saved.getValue().relativePath()).isEqualTo(wrong.relativePath());
        assertThat(anime.resolve("One Piece - S01E01.mkv")).exists();
        verify(events, org.mockito.Mockito.times(2)).action(eq("series"), eq("matchfixed"), anyString(),
                anyString(), anyMap());
        verify(series, never()).delete(org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyBoolean(), anyString());
        assertThat(FixMatch.message(done.get(0))).startsWith("One Piece (One Piece): 1 linked again");
    }

    @Test
    void theSameSeries_orOneWithoutATheTvdbId_isRefused() {
        Series s = series(2, 392276, "One Piece", root.toString());
        when(series.get(2)).thenReturn(s);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> fix.fix(2, 392276, "peewee69"))
                .isInstanceOf(BadRequestException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> fix.fix(2, 0, "peewee69"))
                .isInstanceOf(BadRequestException.class);
    }

    private static Series series(int id, int tvdbId, String title, String path) {
        Series s = mock(Series.class);
        when(s.id()).thenReturn(id);
        when(s.tvdbId()).thenReturn(tvdbId);
        when(s.title()).thenReturn(title);
        when(s.path()).thenReturn(path);
        return s;
    }
}
