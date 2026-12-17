package com.catacumbas69.catasonarr.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catasonarr.model.Episode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EpisodeImporterTest {

    @TempDir
    Path dir;

    @Test
    void videoFiles_skipsSonarrsExcludedFoldersAndFiles() throws Exception {
        Path release = Files.createDirectories(dir.resolve("Show.S01.1080p.WEB-DL-GRP"));
        Files.writeString(release.resolve("Show.S01E01.mkv"), "x");
        Files.writeString(release.resolve("Show.S01E02.mp4"), "x");
        Files.writeString(release.resolve("Show.S01E01.srt"), "x");
        Files.writeString(release.resolve("._Show.S01E03.mkv"), "x");
        Files.writeString(release.resolve("Show-Trailer.mkv"), "x");
        Files.writeString(Files.createDirectories(release.resolve("extras")).resolve("Bonus.mkv"), "x");
        Files.writeString(Files.createDirectories(release.resolve(".hidden")).resolve("Show.S01E04.mkv"), "x");
        Files.writeString(Files.createDirectories(release.resolve("Sub")).resolve("Show.S01E05.mkv"), "x");

        assertThat(EpisodeImporter.videoFiles(release)).extracting(p -> release.relativize(p).toString())
                .containsExactly("Show.S01E01.mkv", "Show.S01E02.mp4", "Sub/Show.S01E05.mkv");
    }

    @Test
    void videoFiles_ofOneFile_isThatFile_whenItIsAVideo() throws Exception {
        Path video = Files.writeString(dir.resolve("Show.S01E01.mkv"), "x");
        Path text = Files.writeString(dir.resolve("Show.S01E01.nfo"), "x");

        assertThat(EpisodeImporter.videoFiles(video)).containsExactly(video);
        assertThat(EpisodeImporter.videoFiles(text)).isEmpty();
        assertThat(EpisodeImporter.videoFiles(dir.resolve("missing"))).isEmpty();
    }

    @Test
    void importAnyway_namesEachFileInsideItsDownload_andItsEpisodes() throws Exception {
        // Decision 193: the Import anyway window lists the files by their path inside the download
        Path release = Files.createDirectories(dir.resolve("Show.S02.1080p"));
        Path inSub = Files.writeString(Files.createDirectories(release.resolve("Sub")).resolve("Show.S02E05.mkv"), "x");
        Path single = Files.writeString(dir.resolve("Show.S02E06.mkv"), "x");

        assertThat(EpisodeImporter.inside(release, inSub)).isEqualTo("Sub/Show.S02E05.mkv");
        assertThat(EpisodeImporter.inside(single, single)).isEqualTo("Show.S02E06.mkv");
        assertThat(EpisodeImporter.labels(List.of(episode(2, 1)))).isEqualTo("S02E01");
        assertThat(EpisodeImporter.labels(List.of(episode(2, 1), episode(2, 2)))).isEqualTo("S02E01-E02");
        assertThat(EpisodeImporter.labels(List.of())).isEmpty();
    }

    private static Episode episode(int season, int number) {
        return new Episode(season * 100 + number, 7, 0, season, number, null, "Episode", null, null, null, 0, true,
                List.of(), null);
    }
}
