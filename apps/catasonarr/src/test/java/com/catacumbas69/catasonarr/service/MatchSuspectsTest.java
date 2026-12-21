package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catasonarr.model.Season;
import com.catacumbas69.catasonarr.model.Series;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/** Decision 176: a series whose folder has seasons or files that are not its own is suspect. */
class MatchSuspectsTest {

    @TempDir
    Path root;

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final MatchSuspects suspects = new MatchSuspects(mongo,
            Clock.fixed(Instant.parse("2026-12-11T21:00:00Z"), ZoneOffset.UTC));

    @Test
    void seasonFolders_areReadInTheirUsualNames() {
        assertThat(MatchSuspects.seasonNumber("Season #22")).isEqualTo(22);
        assertThat(MatchSuspects.seasonNumber("Season 01")).isEqualTo(1);
        assertThat(MatchSuspects.seasonNumber("Temporada 3")).isEqualTo(3);
        assertThat(MatchSuspects.seasonNumber("S04")).isEqualTo(4);
        assertThat(MatchSuspects.seasonNumber("Specials")).isZero();
        assertThat(MatchSuspects.seasonNumber("Extras")).isNull();
    }

    @Test
    void aFolderWithSeasonsTheSeriesHasNot_isSuspect() throws Exception {
        Series liveAction = series(Files.createDirectories(root.resolve("One Piece")), 1, 2);
        for (String s : List.of("Season #01", "Season #02", "Season #21", "Season #22", "Extras")) {
            Files.createDirectories(root.resolve("One Piece").resolve(s));
        }

        suspects.seen(liveAction, 40, List.of());

        ArgumentCaptor<Document> kept = ArgumentCaptor.forClass(Document.class);
        verify(mongo).save(kept.capture(), eq(MatchSuspects.COLLECTION));
        assertThat(kept.getValue().get("seasonsNotInSeries")).isEqualTo(List.of(21, 22));
    }

    @Test
    void manyFilesFittingNoEpisode_isSuspect_aFewIsNot() throws Exception {
        Series s = series(Files.createDirectories(root.resolve("Silo")), 1);

        suspects.seen(s, 100, List.of("a.mkv", "b.mkv"));
        verify(mongo, never()).save(any(Document.class), eq(MatchSuspects.COLLECTION));
        verify(mongo).remove(any(Query.class), eq(MatchSuspects.COLLECTION));

        suspects.seen(s, 10, List.of("a.mkv", "b.mkv", "c.mkv"));
        verify(mongo).save(any(Document.class), eq(MatchSuspects.COLLECTION));
    }

    @Test
    void filesBearingTheSeriesName_areNotRecognised_notAnotherSeriesFolder() {
        MatchSuspects.Suspect s = new MatchSuspects.Suspect(1, "'Allo 'Allo!", "/tv/'Allo 'Allo!", List.of(), 23, 86,
                List.of("Season #1/Allo Allo - 101 - The Fallen Madonna.avi", "The Return Of 'Allo 'Allo.avi",
                        "Season #3/Allo Allo - 301 - The Nicked Knockwurst.avi"), null);
        MatchSuspects.Suspect other = new MatchSuspects.Suspect(2, "Daredevil", "/tv/Daredevil", List.of(), 5, 10,
                List.of("Daredevil Born Again S01E01.mkv", "The Punisher S01E01.mkv", "The Punisher S01E02.mkv"), null);

        assertThat(s.unrecognised()).isTrue();
        assertThat(s.why()).startsWith("23 of 86 files not recognised");
        assertThat(other.unrecognised()).isFalse();
    }

    @Test
    void why_saysItInWords() {
        MatchSuspects.Suspect s = new MatchSuspects.Suspect(1, "One Piece", "/tv/One Piece", List.of(21, 22), 3, 10,
                List.of(), null);

        assertThat(s.why()).isEqualTo("season folders 21, 22, which the series does not have; 3 of 10 files fit none "
                + "of its episodes");
    }

    private static Series series(Path path, int... seasons) {
        Series s = mock(Series.class);
        when(s.id()).thenReturn(1);
        when(s.title()).thenReturn(String.valueOf(path.getFileName()));
        when(s.path()).thenReturn(path.toString());
        when(s.seasons()).thenReturn(java.util.Arrays.stream(seasons).mapToObj(n -> new Season(n, true)).toList());
        return s;
    }
}
