package com.catacumbas69.catasonarr.statistics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.catacumbas69.catarr.model.Viewing;
import com.catacumbas69.catarr.service.BadRequestException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;

class StatisticsTest {

    private static final ZoneId LISBON = ZoneId.of("Europe/Lisbon");
    private static final Instant NOW = Instant.parse("2026-12-27T21:00:00Z");
    private static final Map<String, Set<Integer>> TITLES = Map.of("Andor", Set.of(1), "Star Wars: Andor", Set.of(1),
            "Ghosts", Set.of(2, 3));

    @Test
    void theYear_isTwelveMonths_orFiftyTwoWeeks_andThirtyDaysAreDays() {
        Period months = Period.named("12m", false, null, NOW, LISBON);
        assertThat(months.buckets()).hasSize(12).startsWith(LocalDate.of(2026, 1, 1))
                .endsWith(LocalDate.of(2026, 12, 1));
        Period weeks = Period.named("12m", true, null, NOW, LISBON);
        assertThat(weeks.buckets()).hasSize(52).endsWith(LocalDate.of(2026, 12, 21));
        assertThat(Period.named("30d", false, null, NOW, LISBON).buckets()).hasSize(30)
                .endsWith(LocalDate.of(2026, 12, 27));
        assertThat(Period.named("all", false, Instant.parse("2024-03-05T00:00:00Z"), NOW, LISBON).buckets())
                .hasSize(34);
        assertThat(Period.named("all", false, Instant.parse("0001-01-01T00:00:00Z"), NOW, LISBON).buckets())
                .as("a file's date that is nonsense").hasSize(241);
    }

    @Test
    void anInstant_isInTheDayOfTheReader() {
        Period days = Period.between(Instant.parse("2026-06-30T23:00:00Z"), Instant.parse("2026-07-02T23:00:00Z"),
                LISBON);

        assertThat(days.bucket()).isEqualTo(Period.DAY);
        assertThat(days.buckets()).containsExactly(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 2));
        assertThat(days.bucketOf(Instant.parse("2026-07-01T23:30:00Z"))).isEqualTo(LocalDate.of(2026, 7, 2));
    }

    @Test
    void theGrowth_isWhatWasKeptEachDay_andBeforeThatTheFilesStillHere() {
        List<SpaceUse.FileUse> files = List.of(file(1, 100, "2026-09-10T10:00:00Z"),
                file(1, 50, "2026-10-10T10:00:00Z"), file(2, 30, "2026-12-20T10:00:00Z"));
        TreeMap<LocalDate, Long> kept = new TreeMap<>(Map.of(LocalDate.of(2026, 11, 28), 400L,
                LocalDate.of(2026, 11, 30), 390L));

        List<SpaceUse.Point> growth = SpaceUse.growth(files, kept, Period.named("12m", false, null, NOW, LISBON));

        assertThat(growth.subList(7, 12)).containsExactly(new SpaceUse.Point(LocalDate.of(2026, 8, 1), 0, false),
                new SpaceUse.Point(LocalDate.of(2026, 9, 1), 100, false),
                new SpaceUse.Point(LocalDate.of(2026, 10, 1), 150, false),
                new SpaceUse.Point(LocalDate.of(2026, 11, 1), 390, true),
                new SpaceUse.Point(LocalDate.of(2026, 12, 1), 180, true));
    }

    @Test
    void theSpace_isAddedUp_theLargestFirst_byNamesPeopleKnow() {
        List<SpaceUse.FileUse> files = List.of(file(1, 100, null), file(2, 300, null), file(1, 50, null));

        assertThat(SpaceUse.by(files, f -> String.valueOf(f.seriesId()))).containsExactly(
                new SpaceUse.Use("2", 300, 1), new SpaceUse.Use("1", 150, 2));
        assertThat(SpaceUse.codecName("hevc")).isEqualTo("HEVC (x265)");
        assertThat(SpaceUse.codecName(null)).isEqualTo("Not read");
    }

    @Test
    void whatWasWatched_isBySeries_whateverItsTitle_andByPerson() {
        List<Viewing> viewings = List.of(viewing(1, 3, "Ana", "Andor", "2026-12-01T20:00:00Z", 2400),
                viewing(2, 4, "Rui", "Star Wars: Andor", "2026-11-01T20:00:00Z", 2400),
                viewing(3, 3, "Ana", "Not here", "2026-12-02T20:00:00Z", 1000),
                viewing(4, 3, "Ana", "Andor", "2024-01-01T20:00:00Z", 9999));

        WatchedUse.Watched watched = WatchedUse.watched(viewings, Period.named("12m", false, null, NOW, LISBON),
                StatisticsTest::find);

        assertThat(watched.seconds()).isEqualTo(5800);
        assertThat(watched.viewings()).isEqualTo(3);
        assertThat(watched.series()).containsExactly(new WatchedUse.Tally(1, "Andor", 4800, 2, 2),
                new WatchedUse.Tally(null, "Not here", 1000, 1, 1));
        assertThat(watched.people()).containsExactly(
                new WatchedUse.Person("id:3", "Ana", 3400, 2, 2, List.of(
                        new WatchedUse.Show(1, "Andor", 2400, 1, Instant.parse("2026-12-01T20:00:00Z")),
                        new WatchedUse.Show(null, "Not here", 1000, 1, Instant.parse("2026-12-02T20:00:00Z")))),
                new WatchedUse.Person("id:4", "Rui", 2400, 1, 1, List.of(
                        new WatchedUse.Show(1, "Andor", 2400, 1, Instant.parse("2026-11-01T20:00:00Z")))));
        assertThat(watched.parts()).hasSize(12)
                .endsWith(new WatchedUse.Part(LocalDate.of(2026, 12, 1), 3400, 2));
    }

    @Test
    void aPersonsViewings_areFoundByTautullisId_orByTheNameWhenThereIsNone() {
        assertThat(WatchedUse.person(viewing(1, 3, "Ana", "Andor", "2026-12-01T20:00:00Z", 1))).isEqualTo("id:3");
        assertThat(WatchedUse.person(viewing(1, 0, "Ana", "Andor", "2026-12-01T20:00:00Z", 1))).isEqualTo("name:Ana");
        assertThat(LibraryStatistics.by(new Criteria(), "id:3").getCriteriaObject())
                .isEqualTo(new Document("userId", 3L));
        assertThat(LibraryStatistics.by(new Criteria(), "name:Ana").getCriteriaObject())
                .isEqualTo(new Document("person", "Ana").append("userId",
                        new Document("$in", Arrays.asList(null, 0L))));
        assertThatThrownBy(() -> LibraryStatistics.by(new Criteria(), "id:Ana"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void whatNobodyWatches_waitsSinceItsLastViewing_orItsLastFile_andADoubtIsNotCounted() {
        List<SpaceUse.FileUse> files = List.of(file(1, 100, "2023-01-01T00:00:00Z"),
                file(2, 300, "2023-01-01T00:00:00Z"), file(4, 50, "2023-01-01T00:00:00Z"),
                file(5, 70, "2023-01-01T00:00:00Z"), file(5, 70, "2026-12-01T00:00:00Z"));
        List<Viewing> viewings = List.of(viewing(1, 3, "Ana", "Andor", "2024-05-01T20:00:00Z", 2400),
                viewing(2, 4, "Rui", "Andor", "2025-05-01T20:00:00Z", 2400),
                viewing(3, 4, "Rui", "Ghosts", "2026-12-01T20:00:00Z", 1200));

        List<WatchedUse.Waiting> waiting = WatchedUse.waiting(files, WatchedUse.last(viewings, StatisticsTest::find),
                Instant.parse("2025-12-27T00:00:00Z"));

        assertThat(waiting).containsExactly(
                new WatchedUse.Waiting(1, 100, 1, Instant.parse("2025-05-01T20:00:00Z"), "Rui",
                        Instant.parse("2025-05-01T20:00:00Z")),
                new WatchedUse.Waiting(4, 50, 1, null, null, Instant.parse("2023-01-01T00:00:00Z")));
    }

    @Test
    void aSeasonPack_isOneDownload_andGrabbedAgainItIsAnother() {
        Instant first = Instant.parse("2026-12-22T10:00:00Z");
        List<DownloadUse.Entry> entries = List.of(new DownloadUse.Entry(1, "AA", false, "Knaben", first),
                new DownloadUse.Entry(2, "AA", false, "Knaben", first),
                new DownloadUse.Entry(3, "AA", false, "Knaben", first.plusSeconds(60)),
                new DownloadUse.Entry(4, "AA", true, "Knaben", first.plusSeconds(90)),
                new DownloadUse.Entry(5, null, false, null, first));

        DownloadUse.Downloads downloads = DownloadUse.downloads(entries, Period.named("12m", true, null, NOW, LISBON));

        assertThat(downloads.grabbed()).isEqualTo(3);
        assertThat(downloads.failed()).isEqualTo(1);
        assertThat(downloads.parts()).endsWith(new DownloadUse.Part(LocalDate.of(2026, 12, 21), 3, 1));
        assertThat(downloads.indexers()).containsExactly(new DownloadUse.Indexer("Knaben", 2, 1),
                new DownloadUse.Indexer("Unknown", 1, 0));
    }

    private static Set<Integer> find(String title) {
        return TITLES.getOrDefault(title, Set.of());
    }

    private static SpaceUse.FileUse file(int seriesId, long size, String added) {
        return new SpaceUse.FileUse(seriesId, size, "WEBDL-1080p", "hevc", added == null ? null : Instant.parse(added));
    }

    private static Viewing viewing(long id, long userId, String person, String title, String at, long seconds) {
        return new Viewing(id, userId, person, title, 1, 1, "", Instant.parse(at), seconds);
    }
}
