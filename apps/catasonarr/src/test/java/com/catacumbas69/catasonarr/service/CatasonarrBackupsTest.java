package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catasonarr.config.UpdatedAtConfig;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCollection;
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
 * Decision 170: loading a backup keeps what changed after it, makes the rest the backup's, creates what is only in
 * it and deletes nothing unless forced; the retention keeps the newest 20 and the first of each of 6 months.
 */
class CatasonarrBackupsTest {

    private static final Instant MADE = Instant.parse("2026-12-10T04:00:00Z");

    @TempDir
    Path dir;

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final CatasonarrEvents events = mock(CatasonarrEvents.class);
    @SuppressWarnings("unchecked")
    private final MongoCollection<Document> series = mock(MongoCollection.class);
    @SuppressWarnings("unchecked")
    private final FindIterable<Document> found = mock(FindIterable.class);
    private CatasonarrBackups backups;

    @BeforeEach
    void setUp() {
        backups = new CatasonarrBackups(mongo, events, mock(ApplicationEventPublisher.class),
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
        assertThatThrownBy(() -> backups.load(gz("{\"hello\": 1}\n"), "x", false, "peewee69"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> backups.load(gz(head() + "{\"c\": \"catasonarr_series\", \"d\": {\"_id\": 1}}\n"),
                "x", false, "peewee69")).isInstanceOf(BadRequestException.class).hasMessageContaining("cut short");

        verify(mongo, never()).getCollection(any());
        verify(events, never()).change(any(), any(), any(), any(), any(), any());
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
                eq(CatasonarrEvents.SELF), anyMap());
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
