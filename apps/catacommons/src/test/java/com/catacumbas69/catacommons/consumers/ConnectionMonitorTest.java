package com.catacumbas69.catacommons.consumers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.catacumbas69.catacommons.events.EventPublisher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.pulsar.client.api.PulsarClient;
import org.junit.jupiter.api.Test;

/** Decision 191: each replica's connections. */
class ConnectionMonitorTest {

    private final AtomicBoolean mongoUp = new AtomicBoolean(true);
    private final List<ConnectionProbe> clients = new ArrayList<>();
    private final EventPublisher events = mock(EventPublisher.class);
    private final ConnectionMonitor monitor = new ConnectionMonitor(mock(PulsarClient.class), "catasonarr",
            new InstanceId("catasonarr"), List.of(probe(ConnectionProbe.MONGODB, false, mongoUp)),
            List.<ConnectionProbes>of(() -> List.copyOf(clients)), events, mock(ScheduledExecutorService.class),
            Duration.ofSeconds(10), Clock.systemUTC());

    private static ConnectionProbe probe(String name, boolean external, AtomicBoolean up) {
        return new ConnectionProbe() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public ProbeResult probe() {
                return up.get() ? ProbeResult.up(2) : ProbeResult.down(5000, "timeout");
            }

            @Override
            public boolean external() {
                return external;
            }
        };
    }

    @Test
    void theNextHour_afterATimerThatFiredEarly_isTheOneAfter() {
        assertThat(ConnectionMonitor.untilNextHour(Instant.parse("2026-12-28T09:20:00Z")))
                .isEqualTo(Duration.ofMinutes(40));
        assertThat(ConnectionMonitor.untilNextHour(Instant.parse("2026-12-28T10:00:00Z")))
                .isEqualTo(Duration.ofHours(1));
        assertThat(ConnectionMonitor.untilNextHour(Instant.parse("2026-12-28T09:59:59.999Z")))
                .isEqualTo(Duration.ofHours(1).plusMillis(1));
    }

    @Test
    void aCheck_recordsEachConnection_andAChange_isAnEvent() {
        clients.add(probe("download-client:qbit", true, new AtomicBoolean(true)));
        monitor.check("catasonarr");

        assertThat(monitor.statuses()).extracting(ConnectionStatus::connection)
                .containsExactly("download-client:qbit", "mongodb");
        assertThat(monitor.statuses().get(0).external()).isTrue();
        verify(events, never()).publish(eq(ConnectionMonitor.ENTITY), eq("lost"), any(), any());

        mongoUp.set(false);
        monitor.check("10.0.0.1");
        verify(events).publish(eq(ConnectionMonitor.ENTITY), eq("lost"), eq(monitor.instance() + "/mongodb"), any());

        mongoUp.set(true);
        monitor.check("catasonarr");
        verify(events).publish(eq(ConnectionMonitor.ENTITY), eq("restored"), eq(monitor.instance() + "/mongodb"),
                any());
    }

    @Test
    void aFailureWhileWorking_marksTheConnectionDown_untilSomethingWorks() {
        monitor.check("catasonarr");
        String since = monitor.statuses().get(0).since();

        monitor.failed(ConnectionProbe.MONGODB, "Timed out while waiting for a server");
        ConnectionStatus down = monitor.statuses().get(0);
        assertThat(down.up()).isFalse();
        assertThat(down.checkedBy()).isEqualTo(ConnectionMonitor.OPERATION);
        assertThat(down.error()).contains("Timed out");

        monitor.failed(ConnectionProbe.MONGODB, "again"); // already down: not recorded again
        monitor.succeeded(ConnectionProbe.MONGODB);
        assertThat(monitor.statuses().get(0).up()).isTrue();
        assertThat(monitor.statuses().get(0).since()).isNotEqualTo(since);
        verify(events).publish(eq(ConnectionMonitor.ENTITY), eq("lost"), any(), any());
        verify(events).publish(eq(ConnectionMonitor.ENTITY), eq("restored"), any(), any());
    }

    @Test
    void aConnectionTheAppNoLongerHas_isForgotten() {
        clients.add(probe("download-client:old", true, new AtomicBoolean(true)));
        monitor.check("catasonarr");
        clients.clear();

        monitor.check("catasonarr");

        assertThat(monitor.statuses()).extracting(ConnectionStatus::connection).containsExactly("mongodb");
    }

    @Test
    void eachConnection_isAGauge_oneWhileUp() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        monitor.bindMeters(registry);
        monitor.check("catasonarr");
        assertThat(registry.get("catacumbas69.connection.up").tags("app", "catasonarr", "connection", "mongodb",
                "external", "false").gauge().value()).isEqualTo(1.0);

        mongoUp.set(false);
        monitor.check("catasonarr");
        assertThat(registry.get("catacumbas69.connection.up").tags("connection", "mongodb").gauge().value())
                .isZero();
    }

    @Test
    void probe_checksOneConnection_andAnUnknownOneIsDown() {
        assertThat(monitor.probe(ConnectionProbe.MONGODB).up()).isTrue();
        assertThat(monitor.probe("plex").error()).isEqualTo("no such connection: plex");
    }

    @Test
    void aCommandForAnotherReplica_isIgnored_andOthersArePassedOn() {
        List<String> heard = new ArrayList<>();
        monitor.listen(new ConnectionMonitor.Listener() {
            @Override
            public void onCommand(ConsumerCommand command) {
                heard.add(command.action());
            }

            @Override
            public void onCheck(ConnectionCheck check) {
            }
        });

        monitor.handle(new ConsumerCommand("c1", "someone-else", "*", ConsumerCommand.PAUSE, "x", null));
        monitor.handle(new ConsumerCommand("c2", "*", "audit", ConsumerCommand.PAUSE, "x", null));

        assertThat(heard).containsExactly(ConsumerCommand.PAUSE);
    }

    @Test
    void anErrorMessage_neverCarriesAKeyATokenOrAPassword() {
        assertThat(ConnectionMonitor.masked("GET \"http://jackett:9117/api?apikey=abc123&t=caps\": refused"))
                .isEqualTo("GET \"http://jackett:9117/api?apikey=********&t=caps\": refused");
        assertThat(ConnectionMonitor.masked("http://admin:secret@qbit:8080/api failed"))
                .isEqualTo("http://********@qbit:8080/api failed");
        assertThat(ConnectionMonitor.masked("X-Plex-Token=zzz&x=1")).isEqualTo("X-Plex-Token=********&x=1");
        assertThat(ConnectionMonitor.masked(null)).isNull();
    }

    @Test
    void closing_beforeTheTopicsOpened_isQuiet() {
        monitor.close();
        monitor.close();
    }
}
