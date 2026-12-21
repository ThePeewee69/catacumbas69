package com.catacumbas69.catasonarr.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Decision 196: files moved in chunks between volumes, telling how far they got, the original kept until the end. */
class FileMoverTest {

    @TempDir
    Path dir;

    private final FileMover mover = new FileMover();

    @AfterEach
    void stop() {
        mover.destroy();
    }

    @Test
    void copy_isInChunks_toldAsTheyGo_andKeepsTheTime() throws Exception {
        byte[] data = new byte[(int) (FileMover.CHUNK * 2 + 123)];
        new Random(7).nextBytes(data);
        Path from = Files.write(dir.resolve("Show.S01E01.mkv"), data);
        Path to = dir.resolve(".Show - S01E01.mkv.partial");
        List<Long> told = new ArrayList<>();

        mover.copy(from, to, told::add);

        assertThat(Files.readAllBytes(to)).isEqualTo(data);
        assertThat(told).containsExactly(FileMover.CHUNK, FileMover.CHUNK, 123L);
        assertThat(Files.getLastModifiedTime(to)).isEqualTo(Files.getLastModifiedTime(from));
        assertThat(from).exists();
    }

    @Test
    void stage_onTheSameVolume_renames_andUndoPutsItBack() throws Exception {
        Path from = Files.writeString(dir.resolve("a.mkv"), "video");
        Path to = dir.resolve(".b.mkv.partial");
        List<Long> told = new ArrayList<>();

        FileMover.Staged staged = mover.stage(from, to, told::add);

        assertThat(staged.renamed()).isTrue();
        assertThat(from).doesNotExist();
        assertThat(told).containsExactly(5L);
        staged.undo();
        assertThat(from).hasContent("video");
        assertThat(to).doesNotExist();
    }

    @Test
    void aCopyThatFails_leavesNothingBehind() throws Exception {
        Path missing = dir.resolve("gone.mkv");
        Path to = dir.resolve(".gone.mkv.partial");

        assertThatThrownBy(() -> mover.copy(missing, to, n -> { })).isInstanceOf(IOException.class);
        assertThat(to).doesNotExist();
    }

    @Test
    void finish_ofACopy_deletesTheOriginal() throws Exception {
        Path from = Files.writeString(dir.resolve("a.mkv"), "video");
        Path to = dir.resolve("b.mkv");
        mover.copy(from, to, n -> { });

        new FileMover.Staged(from, to, false).finish();

        assertThat(from).doesNotExist();
        assertThat(to).hasContent("video");
    }

    @Test
    void progress_saysTheFile_andThePercentOfAllTheBytes() {
        ImportProgress progress = new ImportProgress();
        progress.start("H", 12, 1000);
        progress.file("H", 3, "S02E03.mkv");
        progress.moved("H", 450);

        assertThat(progress.of("H")).get().satisfies(p -> {
            assertThat(p.percent()).isEqualTo(45);
            assertThat(p.file()).isEqualTo(3);
            assertThat(p.files()).isEqualTo(12);
            assertThat(p.name()).isEqualTo("S02E03.mkv");
        });
        progress.finish("H");
        assertThat(progress.of("H")).isEmpty();
    }
}
