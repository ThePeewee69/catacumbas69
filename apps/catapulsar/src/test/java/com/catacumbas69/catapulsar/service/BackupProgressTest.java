package com.catacumbas69.catapulsar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.catacumbas69.catapulsar.service.BackupRuns.Run;
import com.catacumbas69.catapulsar.service.BackupRuns.Step;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Decision 172: how far a backup of meloes is, from its progress.json and the last completed run's sizes. */
class BackupProgressTest {

    private static final List<String> PLAN = List.of("start", "mongodb", "secrets", "host", "finish");
    private static final Run RUN = new Run("2026-12-11T04-00-03Z", "meloes-backup-manual-1", "manual", "peewee69",
            Instant.parse("2026-12-11T04:00:03Z"), null, "running", 0, List.of(), true);

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void weights_startAndFinishOnePercent_theRestByLastRunsSizes_noneBelowOnePercent() {
        double[] w = BackupProgress.weights(PLAN, Map.of("mongodb", 900L, "secrets", 1L, "host", 99L));

        assertThat(Arrays.stream(w).sum()).isCloseTo(1.0, within(1e-9));
        assertThat(w[0]).isEqualTo(0.01);
        assertThat(w[4]).isEqualTo(0.01);
        assertThat(w[2]).isGreaterThanOrEqualTo(0.0095);
        assertThat(w[1]).isGreaterThan(w[3]).isGreaterThan(w[2]);
    }

    @Test
    void weights_withoutACompletedRun_equalParts() {
        double[] w = BackupProgress.weights(PLAN, Map.of());

        assertThat(w[1]).isCloseTo(0.98 / 3, within(1e-9));
        assertThat(w[2]).isCloseTo(w[3], within(1e-9));
    }

    @Test
    void running_movesInsideAPartBySize_andNeverSays100() throws Exception {
        Map<String, Long> previous = Map.of("mongodb", 1000L, "secrets", 0L, "host", 0L);

        BackupProgress.Progress half = BackupProgress.running(RUN, progress("mongodb", 500, "[]"), previous, "job");
        BackupProgress.Progress over = BackupProgress.running(RUN, progress("mongodb", 5000, "[]"), previous, "job");

        assertThat(half.state()).isEqualTo("running");
        assertThat(half.label()).isEqualTo("MongoDB");
        assertThat(half.expected()).isEqualTo(1000);
        assertThat(half.percent()).isBetween(45, 50);
        assertThat(over.percent()).isLessThan(99);
        assertThat(half.parts()).extracting(BackupProgress.Part::state)
                .containsExactly("done", "running", "waiting", "waiting", "waiting");
    }

    @Test
    void running_theDonePartsCarryTheirResult() throws Exception {
        JsonNode p = progress("host", 10, "[{\"name\":\"secrets\",\"status\":\"failed\",\"bytes\":0,"
                + "\"message\":\"forbidden\"}]");

        BackupProgress.Progress now = BackupProgress.running(RUN, p, Map.of(), "job");

        BackupProgress.Part secrets = now.parts().get(2);
        assertThat(secrets.state()).isEqualTo("done");
        assertThat(secrets.status()).isEqualTo("failed");
        assertThat(secrets.message()).isEqualTo("forbidden");
        assertThat(now.parts().get(1).status()).isEmpty();
        assertThat(now.percent()).isEqualTo(66);
    }

    @Test
    void running_withoutProgressYet_isPreparing() {
        BackupProgress.Progress now = BackupProgress.running(RUN, json.missingNode(), Map.of(), "job");

        assertThat(now.percent()).isZero();
        assertThat(now.label()).isEqualTo("Preparing the run");
        assertThat(now.parts()).isEmpty();
    }

    @Test
    void previous_isTheNewestCompletedRunButThisOne() {
        Run failed = new Run("c", "", "schedule", "schedule", null, null, "failed", 0,
                List.of(new Step("mongodb", "failed", "", 1, "")), true);
        Run done = new Run("b", "", "schedule", "schedule", null, null, "completed", 0,
                List.of(new Step("mongodb", "ok", "mongodb.archive.gz", 777, "")), true);

        assertThat(BackupProgress.previous(List.of(failed, done), "d")).containsEntry("mongodb", 777L);
        assertThat(BackupProgress.previous(List.of(done), "b")).isEmpty();
    }

    private JsonNode progress(String item, long bytes, String done) throws Exception {
        return json.readTree("{\"item\":\"" + item + "\",\"bytes\":" + bytes + ",\"since\":\"2026-12-11T04:00:10Z\","
                + "\"updated\":\"2026-12-11T04:00:12Z\",\"plan\":[{\"name\":\"start\",\"label\":\"Preparing\"},"
                + "{\"name\":\"mongodb\",\"label\":\"MongoDB\"},{\"name\":\"secrets\",\"label\":\"Secrets\"},"
                + "{\"name\":\"host\",\"label\":\"Host\"},{\"name\":\"finish\",\"label\":\"Finish\"}],"
                + "\"done\":" + done + "}");
    }
}
