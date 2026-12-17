package com.catacumbas69.catapulsar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catacommons.CatacommonsScheduler;
import com.catacumbas69.catacommons.consumers.ConnectionStatus;
import com.catacumbas69.catacommons.consumers.ConsumerStatus;
import com.catacumbas69.catacommons.consumers.InstanceId;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.pulsar.client.admin.PulsarAdmin;
import org.apache.pulsar.client.api.Message;
import org.apache.pulsar.client.api.PulsarClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ConsumerStatusServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-06T22:00:00Z");

    private final AuditService audit = mock(AuditService.class);
    private final PulsarAdmin admin = mock(PulsarAdmin.class, RETURNS_DEEP_STUBS);
    private final ConsumerStatusService service = new ConsumerStatusService(mock(PulsarClient.class),
            admin, mock(CatacommonsScheduler.class, RETURNS_DEEP_STUBS), audit, Clock.fixed(NOW, ZoneOffset.UTC),
            new InstanceId("catapulsar"));

    @BeforeEach
    void cataudit_isFound() throws Exception {
        when(admin.namespaces().getNamespaces("catacumbas69")).thenReturn(List.of("catacumbas69/cataudit"));
        when(admin.topics().getList("catacumbas69/cataudit"))
                .thenReturn(List.of("persistent://catacumbas69/cataudit/commands"));
        service.discover();
    }

    @Test
    void aReplicaThatAnsweredNeitherTheLastReportNorTheOneBefore_isGone() {
        // Decision 188: the replicas no longer repeat their state; one that does not answer is not shown
        Instant since = NOW.minus(ConsumerStatusService.REPORT_EVERY);
        assertThat(ConsumerStatusService.isGone(new ConsumerStatusService.Heard(status(NOW), NOW.minusSeconds(5)),
                since)).isFalse();
        assertThat(ConsumerStatusService.isGone(new ConsumerStatusService.Heard(status(NOW), NOW.minusSeconds(60)),
                since)).isTrue();
    }

    @Test
    void asksForTheState_atMostEveryTenSeconds() {
        Instant first = service.reportIfDue();
        assertThat(service.reportIfDue()).isEqualTo(first);
    }

    @Test
    void anAppIsKnown_onlyOnceFound() throws Exception {
        assertThatThrownBy(() -> service.send("catasonarr", "*", "*", "pause", "10.0.0.1"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Unknown app");
        when(admin.namespaces().getNamespaces("catacumbas69"))
                .thenReturn(List.of("catacumbas69/cataudit", "catacumbas69/catasonarr"));
        when(admin.topics().getList("catacumbas69/catasonarr"))
                .thenReturn(List.of("persistent://catacumbas69/catasonarr/commands"));
        service.discover();
        assertThatThrownBy(() -> service.send("catasonarr", "*", "pages", "pause", "10.0.0.1"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Command not sent");
    }

    @Test
    void refusesAnUnknownAppOrAction() {
        assertThatThrownBy(() -> service.send("cataponte", "*", "*", "pause", "10.0.0.1"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Unknown app");
        assertThatThrownBy(() -> service.send("cataudit", "*", "*", "explode", "10.0.0.1"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Unknown action");
        verify(audit, never()).record(anyString(), any(), anyString(), anyMap());
    }

    @Test
    void answers503_whenTheCommandCannotBeSent() {
        assertThatThrownBy(() -> service.send("cataudit", "*", "audit", "pause", "10.0.0.1"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Command not sent");
        verify(audit, never()).record(eq("10.0.0.1"), any(), anyString(), anyMap());
    }

    @Test
    void aReplicaThatSaysGoodbye_isForgottenAtOnce() {
        Map<String, ConsumerStatusService.Heard> replicas = new HashMap<>();
        ConsumerStatus running = status(NOW);

        ConsumerStatusService.remember(replicas, message("pod-1/audit", running), NOW);
        assertThat(replicas).containsEntry("pod-1/audit", new ConsumerStatusService.Heard(running, NOW));
        ConsumerStatusService.remember(replicas, message("pod-1/audit", null), NOW);
        assertThat(replicas).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aConnectionGone_isForgottenAtOnce() {
        // Decision 191: each replica's connections, with a tombstone for one gone
        Map<String, ConsumerStatusService.HeardConnection> replicas = new HashMap<>();
        ConnectionStatus mongo = new ConnectionStatus("cataudit", "pod-1", "mongodb", false, true, NOW.toString(),
                NOW.toString(), "cataudit", 3, null);
        Message<ConnectionStatus> up = mock(Message.class);
        when(up.getKey()).thenReturn("pod-1/mongodb");
        when(up.getValue()).thenReturn(mongo);
        Message<ConnectionStatus> gone = mock(Message.class);
        when(gone.getKey()).thenReturn("pod-1/mongodb");

        ConsumerStatusService.rememberConnection(replicas, up, NOW);
        assertThat(replicas.get("pod-1/mongodb").status()).isEqualTo(mongo);
        ConsumerStatusService.rememberConnection(replicas, gone, NOW);
        assertThat(replicas).isEmpty();
    }

    @Test
    void readsUnderANameThatSaysItIsCatapulsar() {
        // Decision 187: Pulsar's statistics show who reads the consumers topics
        assertThat(service.readerName()).startsWith("catapulsar-consumers-");
    }

    @Test
    void listsNothing_beforeAnyTopicWasRead() {
        assertThat(service.list()).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static Message<ConsumerStatus> message(String key, ConsumerStatus value) {
        Message<ConsumerStatus> message = mock(Message.class);
        when(message.getKey()).thenReturn(key);
        when(message.getValue()).thenReturn(value);
        return message;
    }

    private static ConsumerStatus status(Instant updatedAt) {
        return new ConsumerStatus("cataudit", "pod-1", "audit", "t", "s", "RUNNING", null, "cataudit",
                NOW.toString(), updatedAt == null ? null : updatedAt.toString(), null, 10, null);
    }
}
