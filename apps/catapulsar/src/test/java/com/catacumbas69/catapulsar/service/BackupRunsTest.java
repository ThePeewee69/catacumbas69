package com.catacumbas69.catapulsar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catapulsar.config.BackupProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;

/** Decision 169: the backups of meloes read from the NAS, kept, and each end and removal audited once. */
class BackupRunsTest {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");

    @TempDir
    Path dir;

    private final AuditService audit = mock(AuditService.class);
    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final BackupJobs jobs = mock(BackupJobs.class);
    private final List<Document> stored = new ArrayList<>();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private BackupRuns backups;

    @BeforeEach
    void setUp() {
        backups = new BackupRuns(new BackupProperties(dir.toString(), "backup", "meloes-backup",
                "https://kubernetes.default.svc", Duration.ofHours(3)), jobs, audit, mongo, new ObjectMapper(),
                Clock.fixed(NOW, ZoneOffset.UTC), registry);
        when(mongo.findAll(Document.class, BackupRuns.COLLECTION)).thenAnswer(i -> new ArrayList<>(stored));
        when(mongo.save(any(Document.class), eq(BackupRuns.COLLECTION))).thenAnswer(i -> {
            Document d = i.getArgument(0);
            stored.removeIf(s -> s.get("_id").equals(d.get("_id")));
            stored.add(d);
            return d;
        });
    }

    @Test
    void aRunThatEnds_isAuditedOnce_asWhoAskedForIt() throws Exception {
        run("2026-12-11T09-30-00Z", "running", "manual", "peewee69", "2026-12-11T09:30:00Z", null, "ok");
        backups.scan();
        verify(audit, never()).record(anyString(), any(), anyString(), any());

        run("2026-12-11T09-30-00Z", "completed", "manual", "peewee69", "2026-12-11T09:30:00Z",
                "2026-12-11T09:33:00Z", "ok");
        backups.scan();
        backups.scan();

        ArgumentCaptor<Map<String, Object>> details = detailsCaptor();
        verify(audit, times(1)).record(eq("peewee69"), eq(AuditAction.BACKUP_COMPLETED),
                eq("2026-12-11T09-30-00Z"), details.capture());
        assertThat(details.getValue()).containsEntry("seconds", 180L).containsEntry("trigger", "manual");
        assertThat(registry.get("catapulsar.backup.last.success").gauge().value())
                .isEqualTo(Instant.parse("2026-12-11T09:33:00Z").getEpochSecond());
        assertThat(registry.get("catapulsar.backup.last.failed").gauge().value()).isZero();
    }

    @Test
    void aScheduledRunWithAStepFailed_isAFailure_byTheBackupItself() throws Exception {
        run("2026-12-11T04-00-00Z", "failed", "schedule", "schedule", "2026-12-11T04:00:00Z",
                "2026-12-11T04:01:00Z", "failed");

        backups.scan();

        ArgumentCaptor<Map<String, Object>> details = detailsCaptor();
        verify(audit).record(eq(BackupRuns.SELF), eq(AuditAction.BACKUP_FAILED), eq("2026-12-11T04-00-00Z"),
                details.capture());
        assertThat(details.getValue()).containsEntry("failedSteps", List.of("mongodb: boom"));
        assertThat(registry.get("catapulsar.backup.last.failed").gauge().value()).isEqualTo(1);
    }

    @Test
    void aRunStillRunningAfterThreeHours_neverEnded_andIsAFailure() throws Exception {
        run("2026-12-11T04-00-00Z", "running", "schedule", "schedule", "2026-12-11T04:00:00Z", null, "ok");

        backups.scan();

        verify(audit).record(eq(BackupRuns.SELF), eq(AuditAction.BACKUP_FAILED), eq("2026-12-11T04-00-00Z"), any());
        assertThat(stored.get(0).getString("status")).isEqualTo("failed");
    }

    @Test
    void aRunTheRetentionRemoved_isKeptAsGone_andAuditedOnce() throws Exception {
        run("2026-12-10T04-00-00Z", "completed", "schedule", "schedule", "2026-12-10T04:00:00Z",
                "2026-12-10T04:02:00Z", "ok");
        backups.scan();
        deleteRun("2026-12-10T04-00-00Z");

        backups.scan();
        backups.scan();

        verify(audit, times(1)).record(BackupRuns.SELF, AuditAction.BACKUP_PRUNED, "2026-12-10T04-00-00Z",
                Map.of("reason", "retention"));
        assertThat(stored.get(0).getBoolean("onDisk")).isFalse();
    }

    @Test
    void backupNow_makesAJob_andAuditsWhoAsked() {
        when(jobs.create("peewee69")).thenReturn("meloes-backup-manual-20261211100000");

        assertThat(backups.requestNow("peewee69")).isEqualTo("meloes-backup-manual-20261211100000");

        verify(audit).record("peewee69", AuditAction.REQUEST_BACKUP, "meloes-backup-manual-20261211100000",
                Map.of("job", "meloes-backup-manual-20261211100000"));
    }

    @Test
    void withoutTheFolder_nothingIsRead() {
        BackupRuns none = new BackupRuns(new BackupProperties(dir.resolve("missing").toString(), "backup",
                "meloes-backup", "https://kubernetes.default.svc", Duration.ofHours(3)), jobs, audit, mongo,
                new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC), new SimpleMeterRegistry());

        none.scan();

        verify(mongo, never()).findAll(Document.class, BackupRuns.COLLECTION);
        assertThat(none.list().available()).isFalse();
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Map<String, Object>> detailsCaptor() {
        return ArgumentCaptor.forClass(Map.class);
    }

    private void run(String id, String status, String trigger, String by, String started, String ended,
                     String mongodb) throws Exception {
        Path folder = Files.createDirectories(dir.resolve("runs").resolve(id));
        String message = "failed".equals(mongodb) ? "boom" : "";
        Files.writeString(folder.resolve("run.json"), """
                {"id": "%s", "job": "j", "trigger": "%s", "requestedBy": "%s", "started": "%s", %s
                 "status": "%s", "bytes": 1024,
                 "steps": [{"name": "mongodb", "status": "%s", "file": "mongodb.archive.gz", "bytes": 1000,
                            "message": "%s"}]}
                """.formatted(id, trigger, by, started, ended == null ? "" : "\"ended\": \"" + ended + "\",",
                status, mongodb, message));
    }

    private void deleteRun(String id) throws Exception {
        Path folder = dir.resolve("runs").resolve(id);
        Files.delete(folder.resolve("run.json"));
        Files.delete(folder);
    }
}
