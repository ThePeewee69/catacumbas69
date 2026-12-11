package com.catacumbas69.catasonarr.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.NamingConfig;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.model.SeriesTitles;
import com.catacumbas69.catasonarr.quality.Qualities;
import com.catacumbas69.catasonarr.quality.QualityModel;
import com.catacumbas69.catasonarr.service.CatasonarrEvents;
import com.catacumbas69.catasonarr.service.EpisodeFileService;
import com.catacumbas69.catasonarr.service.NamingService;
import com.catacumbas69.catasonarr.service.QualityService;
import com.catacumbas69.catasonarr.service.SeriesService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

/** Decision 147: a rename previews first, then moves the folder and the files chosen, with their extras. */
class RenameServiceTest {

    @TempDir
    Path root;

    private final SeriesService seriesService = mock(SeriesService.class);
    private final Library library = mock(Library.class);
    private final EpisodeFileService files = mock(EpisodeFileService.class);
    private final NamingService naming = mock(NamingService.class);
    private final QualityService qualities = mock(QualityService.class);
    private final CustomFormatCalculator formats = mock(CustomFormatCalculator.class);
    private final PlexNotifier plex = mock(PlexNotifier.class);
    private final CatasonarrEvents events = mock(CatasonarrEvents.class);
    private final Episode pilot = new Episode(9, 7, 0, 1, 1, null, "Pilot", null, null, null, 0, true, List.of(),
            3);
    private Series heist;
    private EpisodeFile file;
    private RenameService rename;

    @BeforeEach
    void setUp() throws Exception {
        Path folder = Files.createDirectories(root.resolve("Money Heist/Season 1"));
        Files.writeString(folder.resolve("old name.mkv"), "video");
        Files.writeString(folder.resolve("old name.en.srt"), "subtitles");
        heist = series(root.resolve("Money Heist").toString());
        file = new EpisodeFile(3, 7, 1, List.of(9), "Season 1/old name.mkv", 5, null,
                "La.Casa.de.Papel.S01E01.1080p.WEB.x264-GRP", "GRP", new QualityModel(Qualities.WEBDL_1080P, null),
                List.of(), null, "La.Casa.de.Papel.S01E01.1080p.WEB.x264-GRP.mkv", 0, 0, false, 0);
        when(seriesService.get(7)).thenReturn(heist);
        when(naming.get()).thenReturn(new NamingConfig("naming", "{Series Title}", "Season {season}",
                "Specials", true, 4, "", true, "{Series Title} - S{season:00}E{episode:00} - {Episode Title}", "",
                "", 0));
        when(files.bySeries(7)).thenReturn(List.of(file));
        when(files.get(3)).thenReturn(file);
        when(library.episodes(anyCollection())).thenReturn(List.of(pilot));
        when(formats.forFile(any(), any())).thenReturn(List.of());
        when(qualities.definitions()).thenReturn(List.of());
        rename = new RenameService(seriesService, library, files, naming, qualities, formats, plex, events);
    }

    @Test
    void preview_showsTheNameChosen_itsFolder_andTheFilesThatChange() {
        RenameService.Preview p = rename.preview(7, null, "original");

        assertThat(p.title()).isEqualTo("La Casa de Papel");
        assertThat(p.folder().newPath()).isEqualTo(root.resolve("La Casa de Papel").toString());
        assertThat(p.files()).singleElement().satisfies(f -> {
            assertThat(f.existingPath()).isEqualTo("Season 1/old name.mkv");
            assertThat(f.newPath()).isEqualTo("Season 1/La Casa de Papel - S01E01 - Pilot.mkv");
        });
        assertThat(p.warnings()).isEmpty();
        assertThat(rename.preview(7, null, "portuguese").warnings()).singleElement().asString()
                .contains("No pt-PT name");
    }

    @Test
    void rename_movesTheFolder_thenTheFileWithItsSubtitles_andKeepsTheReleaseName() throws Exception {
        Path moved = root.resolve("La Casa de Papel");
        Series after = series(moved.toString());
        when(seriesService.update(eq(7), any(), anyString())).thenReturn(after);

        String done = rename.rename(7, "original", true, null, "peewee69");

        assertThat(done).isEqualTo("Renamed 1 file and the folder");
        assertThat(moved.resolve("Season 1/La Casa de Papel - S01E01 - Pilot.mkv")).hasContent("video");
        assertThat(moved.resolve("Season 1/La Casa de Papel - S01E01 - Pilot.en.srt")).hasContent("subtitles");
        assertThat(root.resolve("Money Heist")).doesNotExist();
        ArgumentCaptor<SeriesService.Change> change = ArgumentCaptor.forClass(SeriesService.Change.class);
        verify(seriesService).update(eq(7), change.capture(), anyString());
        assertThat(change.getValue().titleChoice()).isEqualTo("original");
        assertThat(change.getValue().path()).isEqualTo(moved.toString());
        ArgumentCaptor<EpisodeFile> saved = ArgumentCaptor.forClass(EpisodeFile.class);
        verify(files).save(saved.capture());
        assertThat(saved.getValue().relativePath()).isEqualTo("Season 1/La Casa de Papel - S01E01 - Pilot.mkv");
        assertThat(saved.getValue().sceneName()).isEqualTo(file.sceneName());
        assertThat(saved.getValue().originalFilePath()).isEqualTo(file.originalFilePath());
        verify(events).action(eq("series"), eq("folderMoved"), anyString(), anyString(), anyMap());
        verify(events).action(eq("episodefile"), eq("renamed"), anyString(), anyString(), anyMap());
        verify(events).action(eq("rename"), eq("finished"), anyString(), anyString(), anyMap());
        verify(plex).pathsUpdated(any(), anyString(), eq(List.of(root.resolve("Money Heist").toString(),
                moved.toString())));
    }

    @Test
    void keepNames_onlyMovesEachFileToItsSeasonFolder_andSaysItsOriginalName() throws Exception {
        Path folder = root.resolve("Money Heist");
        Files.move(folder.resolve("Season 1/old name.mkv"), folder.resolve("old name.mkv"));
        EpisodeFile loose = new EpisodeFile(3, 7, 1, List.of(9), "old name.mkv", 5, null, null, null,
                new QualityModel(Qualities.WEBDL_1080P, null), List.of(), null, null, 0, 0, false, 0);
        when(files.bySeries(7)).thenReturn(List.of(loose));
        when(files.get(3)).thenReturn(loose);

        RenameService.Preview p = rename.preview(7, null, null, true);

        assertThat(p.folder()).isNull();
        assertThat(p.files()).singleElement().satisfies(f -> {
            assertThat(f.newPath()).isEqualTo("Season 1/old name.mkv");
            assertThat(f.originalName()).isNull();
        });

        rename.rename(7, null, false, null, true, "peewee69");

        assertThat(folder.resolve("Season 1/old name.mkv")).hasContent("video");
        ArgumentCaptor<EpisodeFile> saved = ArgumentCaptor.forClass(EpisodeFile.class);
        verify(files).save(saved.capture());
        assertThat(saved.getValue().originalFilePath()).isEqualTo(folder.resolve("old name.mkv").toString());
        assertThat(RenameService.originalName(saved.getValue())).isEqualTo("old name.mkv");
    }

    @Test
    void theOriginalName_isTheFirstOne_elseTheRelease() {
        assertThat(RenameService.originalName(file)).isEqualTo("La.Casa.de.Papel.S01E01.1080p.WEB.x264-GRP.mkv");
        EpisodeFile release = new EpisodeFile(3, 7, 1, List.of(9), "a.mkv", 5, null, "Release.Name", null, null,
                List.of(), null, null, 0, 0, false, 0);
        assertThat(RenameService.originalName(release)).isEqualTo("Release.Name");
    }

    private Series series(String path) {
        Series s = mock(Series.class);
        when(s.id()).thenReturn(7);
        when(s.title()).thenReturn("Money Heist");
        when(s.year()).thenReturn(2017);
        when(s.path()).thenReturn(path);
        when(s.seasonFolder()).thenReturn(true);
        when(s.seriesType()).thenReturn("standard");
        when(s.titles()).thenReturn(new SeriesTitles("Money Heist", "La Casa de Papel", null, "Money Heist"));
        return s;
    }
}
