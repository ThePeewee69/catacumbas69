package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.config.UpdatedAtConfig;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.tasks.TaskTracker;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoCursor;
import com.mongodb.client.model.ReplaceOptions;
import java.io.ByteArrayInputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.mongodb.core.MongoTemplate;

/**
 * Decision 171: loading a backup keeps what changed after it, makes the rest the backup's, creates what is only in
 * it and deletes nothing unless forced; the retention keeps the newest 20 and the first of each of 6 months.
 */
class CatasonarrBackupsTest {

    private static final Instant MADE = Instant.parse("2026-12-10T04:00:00Z");

    @TempDir
    Path dir;

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final TaskTracker tasks = mock(TaskTracker.class);
    @SuppressWarnings("unchecked")
    private final MongoCollection<Document> series = mock(MongoCollection.class);
    @SuppressWarnings("unchecked")
    private final FindIterable<Document> found = mock(FindIterable.class);
    private CatasonarrBackups backups;

    @BeforeEach
    void setUp() {
        backups = new CatasonarrBackups(mongo, events, mock(ApplicationEventPublisher.class), tasks,
                Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC), dir.toString());
        when(mongo.getCollection("catasonarr_series")).thenReturn(series);
        when(series.find(any(Bson.class))).thenReturn(found);
    }

    @Test
    void aRecordOnlyInTheBackup_isCreated() {
        when(found.first()).thenReturn(null);
        Document backup = new Document("_id", 1).append("title", "Silo");

        assertThat(backups.merge("catasonarr_series", backup, MADE, false)).isZero();

        verify(series).insertOne(backup);
    }

    @Test
    void theSameInBoth_isLeftAlone() {
        Document backup = new Document("_id", 1).append("title", "Silo");
        when(found.first()).thenReturn(new Document(backup));

        assertThat(backups.merge("catasonarr_series", backup, MADE, false)).isEqualTo(3);

        verify(series, never()).replaceOne(any(Bson.class), any(Document.class), any(ReplaceOptions.class));
    }

    @Test
    void aRecordChangedAfterTheBackup_staysAsItIs_unlessForced() {
        Document backup = new Document("_id", 1).append("title", "Silo");
        when(found.first()).thenReturn(new Document("_id", 1).append("title", "Silo (2023)")
                .append(UpdatedAtConfig.FIELD, Date.from(MADE.plusSeconds(60))));

        assertThat(backups.merge("catasonarr_series", backup, MADE, false)).isEqualTo(2);
        verify(series, never()).replaceOne(any(Bson.class), any(Document.class), any(ReplaceOptions.class));

        assertThat(backups.merge("catasonarr_series", backup, MADE, true)).isEqualTo(1);
        verify(series).replaceOne(any(Bson.class), eq(backup), any(ReplaceOptions.class));
    }

    @Test
    void aRecordOlderThanTheBackup_orWithoutUpdatedAt_becomesTheBackups() {
        Document backup = new Document("_id", 1).append("title", "Silo");
        when(found.first()).thenReturn(new Document("_id", 1).append("title", "Silo (2023)"));

        assertThat(backups.merge("catasonarr_series", backup, MADE, false)).isEqualTo(1);

        verify(series).replaceOne(any(Bson.class), eq(backup), any(ReplaceOptions.class));
    }

    @Test
    void aFileThatIsNotABackup_orIsCutShort_isRefused_beforeAnythingChanges() throws Exception {
        when(tasks.begin(eq("backup-load"), anyString(), anyString(), anyString(), anyString())).thenReturn("load-1");
        assertThatThrownBy(() -> backups.load(gz("{\"hello\": 1}\n"), "x", false, "peewee69"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> backups.load(gz(head() + "{\"c\": \"catasonarr_series\", \"d\": {\"_id\": 1}}\n"),
                "x", false, "peewee69")).isInstanceOf(BadRequestException.class).hasMessageContaining("cut short");

        // Only the last load's times are read: no collection of Catasonarr's is touched
        verify(mongo, never()).getCollection(argThat(c -> !CatasonarrBackups.LOAD_TIMES.equals(c)));
        verify(tasks, times(2)).fail(eq("load-1"), anyString());
        verify(events, never()).change(any(), any(), any(), any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aBackup_isABackgroundRun_thatSaysHowFarItIs() {
        MongoCollection<Document> each = mock(MongoCollection.class);
        FindIterable<Document> all = mock(FindIterable.class);
        when(mongo.getCollection(anyString())).thenReturn(each);
        when(each.estimatedDocumentCount()).thenReturn(1L);
        when(each.find()).thenReturn(all);
        when(all.iterator()).thenAnswer(i -> cursor(new Document("_id", 1)));
        when(tasks.begin("backup", "Backup", "internal", "manual", "peewee69")).thenReturn("run-1");

        CatasonarrBackups.Backup made = backups.create("by hand", "manual", "peewee69");

        assertThat(made.counts()).hasSize(CatasonarrBackups.COLLECTIONS.size()).containsEntry("catasonarr_series", 1);
        verify(tasks, atLeastOnce()).progress(eq("run-1"), anyInt(), anyString());
        verify(tasks).complete(eq("run-1"), contains("records"));
        assertThat(backups.making()).isNull();
    }

    @Test
    void theProgress_eachCollectionWeighsItsRecords_andNeverSays100() {
        List<CatasonarrBackups.Part> parts = List.of(
                new CatasonarrBackups.Part("catasonarr_series", "series", 100, 100, "done"),
                new CatasonarrBackups.Part("catasonarr_episodes", "episodes", 900, 350, "writing"));
        CatasonarrBackups.Making base = new CatasonarrBackups.Making("run-1", "by hand", "peewee69", MADE, 1, "", 0,
                1000, parts);

        CatasonarrBackups.Making now = CatasonarrBackups.progress(base, parts, 450);
        CatasonarrBackups.Making over = CatasonarrBackups.progress(base, parts, 5000);

        assertThat(now.percent()).isEqualTo(44);
        assertThat(now.now()).isEqualTo("episodes: 350 of 900 records");
        assertThat(over.percent()).isEqualTo(98);
        assertThat(CatasonarrBackups.label(CatasonarrBackups.SEQUENCES)).isEqualTo("sequences");
    }

    @Test
    void aLoadsPhases_weighAsLongAsTheyTookLastTime_equalTheFirstTime_andNoBackupWithoutTheFolder() {
        assertThat(CatasonarrBackups.weights(new double[] {1000, 3000, 6000}, true)).containsExactly(0.1, 0.3, 0.6);
        assertThat(CatasonarrBackups.weights(new double[] {0, 0, 0}, true)).containsExactly(1 / 3.0, 1 / 3.0,
                1 / 3.0);
        assertThat(CatasonarrBackups.weights(new double[] {0, 0, 0}, false)).containsExactly(0.5, 0.0, 0.5);
    }

    @Test
    void aLoad_saysItsPhase_whatItLoads_andEachCollectionsCountsSoFar() {
        CatasonarrBackups.LoadRun run = new CatasonarrBackups.LoadRun("run-1", "x.ndjson.gz", false, "peewee69",
                MADE, new double[] {0.1, 0.3, 0.6}, true);
        run.phase(0, "Reading the file");
        run.fraction(0.5, "Checking the file");
        assertThat(run.percent()).isEqualTo(5);

        run.plan(java.util.Map.of("catasonarr_series", 4));
        run.phase(2, "Loading the records");
        run.counted("catasonarr_series", 0);
        run.counted("catasonarr_series", 3);
        CatasonarrBackups.Loading now = run.snapshot();

        assertThat(now.percent()).isEqualTo(70);
        assertThat(now.now()).isEqualTo("series: 2 of 4 records");
        assertThat(now.phases()).extracting(CatasonarrBackups.LoadPhase::state)
                .containsExactly("done", "done", "running");
        CatasonarrBackups.LoadPart series = now.parts().get(0);
        assertThat(series.state()).isEqualTo("loading");
        assertThat(series.created()).isEqualTo(1);
        assertThat(series.unchanged()).isEqualTo(1);
    }

    @SuppressWarnings("unchecked")
    private static MongoCursor<Document> cursor(Document... docs) {
        MongoCursor<Document> c = mock(MongoCursor.class);
        Iterator<Document> it = List.of(docs).iterator();
        when(c.hasNext()).thenAnswer(x -> it.hasNext());
        when(c.next()).thenAnswer(x -> it.next());
        return c;
    }

    @Test
    void theRetention_keepsTheNewest20_andTheFirstOfEachOf6Months() throws Exception {
        for (int day = 1; day <= 25; day++) {
            write("catasonarr-2026-12-%02dT04-00-00Z.ndjson.gz".formatted(day));
        }
        for (int month = 5; month <= 11; month++) {
            write("catasonarr-2026-%02d-01T04-00-00Z.ndjson.gz".formatted(month));
        }

        backups.prune();

        List<String> left;
        try (var files = Files.list(dir)) {
            left = files.map(p -> p.getFileName().toString()).sorted().toList();
        }
        assertThat(left).hasSize(26)
                .contains("catasonarr-2026-12-01T04-00-00Z.ndjson.gz", "catasonarr-2026-12-06T04-00-00Z.ndjson.gz",
                        "catasonarr-2026-07-01T04-00-00Z.ndjson.gz")
                .doesNotContain("catasonarr-2026-12-05T04-00-00Z.ndjson.gz",
                        "catasonarr-2026-06-01T04-00-00Z.ndjson.gz", "catasonarr-2026-05-01T04-00-00Z.ndjson.gz");
        verify(events).action(eq("backup"), eq("pruned"), eq("catasonarr-2026-06-01T04-00-00Z.ndjson.gz"),
                eq(CatasonarrActor.SELF), anyMap());
    }

    private static String head() {
        return new Document(CatasonarrBackups.MARK, 1).append("createdAt", Date.from(MADE)).toJson() + "\n";
    }

    private static ByteArrayInputStream gz(String text) throws Exception {
        var bytes = new java.io.ByteArrayOutputStream();
        try (Writer w = new OutputStreamWriter(new GZIPOutputStream(bytes), StandardCharsets.UTF_8)) {
            w.write(text);
        }
        return new ByteArrayInputStream(bytes.toByteArray());
    }

    private void write(String name) throws Exception {
        Files.write(dir.resolve(name), gz(head() + "{\"end\": {}}\n").readAllBytes());
    }
}
