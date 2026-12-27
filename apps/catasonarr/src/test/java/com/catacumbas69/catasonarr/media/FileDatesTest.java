package com.catacumbas69.catasonarr.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileDatesTest {

    private static final Instant FOUND = Instant.parse("2026-11-20T10:00:00Z");

    @TempDir
    private Path folder;

    @Test
    void aFileFound_arrivedOnItsOwnDate() throws IOException {
        assertThat(FileDates.arrived(file("2023-04-05T06:07:08Z"), FOUND))
                .isEqualTo(Instant.parse("2023-04-05T06:07:08Z"));
    }

    @Test
    void aDateThatIsNonsense_orLater_orNotThere_isTheDayItWasFound() throws IOException {
        assertThat(FileDates.arrived(file("1970-01-01T00:00:00Z"), FOUND)).isEqualTo(FOUND);
        assertThat(FileDates.arrived(file("2031-01-01T00:00:00Z"), FOUND)).isEqualTo(FOUND);
        assertThat(FileDates.arrived(folder.resolve("gone.mkv"), FOUND)).isEqualTo(FOUND);
    }

    private Path file(String date) throws IOException {
        Path file = Files.createTempFile(folder, "episode", ".mkv");
        Files.setLastModifiedTime(file, FileTime.from(Instant.parse(date)));
        return file;
    }
}
