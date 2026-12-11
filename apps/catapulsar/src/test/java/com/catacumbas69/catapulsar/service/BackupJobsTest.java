package com.catacumbas69.catapulsar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.catacumbas69.catapulsar.config.BackupProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

/** Decision 169: Backup now makes the Job as {@code oc create job --from=cronjob/…} does, saying who asked. */
class BackupJobsTest {

    @TempDir
    Path account;

    private final ObjectMapper json = new ObjectMapper();

    private BackupJobs jobs() {
        return new BackupJobs(new BackupProperties("/backups", "backup", "meloes-backup",
                "https://kubernetes.default.svc", Duration.ofHours(3)), json,
                Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC), account);
    }

    @Test
    void theJob_isTheTemplate_manual_ownedByTheCronJob_withWhoAsked() throws Exception {
        JsonNode cronJob = json.readTree("""
                {"metadata": {"name": "meloes-backup", "uid": "u-1"},
                 "spec": {"jobTemplate": {"metadata": {"labels": {"app.kubernetes.io/name": "meloes-backup"}},
                                          "spec": {"backoffLimit": 0, "template": {"spec": {}}}}}}
                """);

        ObjectNode job = jobs().job(cronJob, "meloes-backup-manual-20261211100000", "peewee69");

        assertThat(job.at("/metadata/name").asText()).isEqualTo("meloes-backup-manual-20261211100000");
        assertThat(job.at("/metadata/annotations/cronjob.kubernetes.io~1instantiate").asText()).isEqualTo("manual");
        assertThat(job.at("/metadata/annotations/catacumbas69.com~1requested-by").asText()).isEqualTo("peewee69");
        assertThat(job.at("/metadata/labels/app.kubernetes.io~1name").asText()).isEqualTo("meloes-backup");
        assertThat(job.at("/metadata/ownerReferences/0/uid").asText()).isEqualTo("u-1");
        assertThat(job.at("/spec/backoffLimit").asInt()).isZero();
    }

    @Test
    void aJobWithAPodActive_isARunningBackup() throws Exception {
        assertThat(BackupJobs.running(json.readTree("{\"items\": [{\"status\": {\"succeeded\": 1}}]}"))).isFalse();
        assertThat(BackupJobs.running(json.readTree("{\"items\": [{\"status\": {\"active\": 1}}]}"))).isTrue();
    }

    @Test
    void outsideTheCluster_itSaysSo() {
        assertThatThrownBy(() -> jobs().create("peewee69")).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Not in the cluster");
    }
}
