package com.catacumbas69.catacommons.consumers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.catacumbas69.catacommons.CatacommonsProperties;
import com.catacumbas69.catacommons.events.EventPublisher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.pulsar.client.api.PulsarClient;
import org.junit.jupiter.api.Test;

class ConsumerControlTest {

    private final AtomicBoolean mongoUp = new AtomicBoolean(false);
    private final ConnectionProbe mongo = new ConnectionProbe() {
        @Override
        public String name() {
            return ConnectionProbe.MONGODB;
        }

        @Override
        public ProbeResult probe() {
            return mongoUp.get() ? ProbeResult.up(3) : ProbeResult.down(5000, "timeout");
        }
    };
    private final EventPublisher events = mock(EventPublisher.class);
    private final InstanceId instance = new InstanceId("cataudit");
    private final ConnectionMonitor monitor = new ConnectionMonitor(mock(PulsarClient.class), "cataudit", instance,
            List.of(mongo), List.of(), events, mock(ScheduledExecutorService.class), Duration.ofSeconds(10),
            Clock.systemUTC());
    private final ConsumerControl control = new ConsumerControl(mock(PulsarClient.class), "cataudit", instance,
            monitor, events, mock(ScheduledExecutorService.class),
            new CatacommonsProperties.Consumers(true, Duration.ofSeconds(10), Duration.ofSeconds(5), 10),
            Clock.systemUTC());
    private final ConsumerGate gate = control.register("audit", "persistent://catacumbas69/cataudit/audit",
            "cataudit", Set.of(ConnectionProbe.MONGODB));

    @Test
    void eachGate_isAGauge_oneWhilePaused() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        control.bindMeters(registry);
        ConsumerGate later = control.register("tasks", "persistent://catacumbas69/cataudit/tasks", "cataudit",
                Set.of());

        assertThat(registry.get("catacumbas69.consumer.paused").tags("app", "cataudit", "consumer", "audit").gauge()
                .value()).isZero();
        gate.pauseAutomatically("MongoDB unavailable");
        later.pauseManually("hugo");

        // Decision 154: Prometheus' alert reads them, the gates registered before and after the registry
        assertThat(registry.get("catacumbas69.consumer.paused").tags("consumer", "audit").gauge().value())
                .isEqualTo(1.0);
        assertThat(registry.get("catacumbas69.consumer.paused").tags("consumer", "tasks").gauge().value())
                .isEqualTo(1.0);
    }

    @Test
    void resumesAutomatically_onlyOnceTheDependencyAnswers() {
        gate.pauseAutomatically("MongoDB unavailable");

        control.resumeWhereDependenciesAnswer();
        assertThat(gate.state()).isEqualTo(ConsumerGate.PAUSED_AUTO);

        mongoUp.set(true);
        control.resumeWhereDependenciesAnswer();
        assertThat(gate.state()).isEqualTo(ConsumerGate.STARTING);
    }

    @Test
    void handlesCommandsForThisReplicaOrAll() {
        control.handle(new ConsumerCommand("c1", "someone-else", "*", ConsumerCommand.PAUSE, "10.0.0.1", null));
        assertThat(gate.isPaused()).isFalse();

        control.handle(new ConsumerCommand("c2", "*", "audit", ConsumerCommand.PAUSE, "10.0.0.1", null));
        assertThat(gate.state()).isEqualTo(ConsumerGate.PAUSED_MANUAL);

        control.handle(new ConsumerCommand("c3", control.instance(), "*", ConsumerCommand.RESUME, "10.0.0.1", null));
        assertThat(gate.isPaused()).isFalse();
        verify(events).publish(eq(ConsumerControl.ENTITY), eq("paused"), eq(control.instance() + "/audit"), any());
    }

    @Test
    void check_runsEveryProbe_andPublishesTheResult() {
        // Decision 191: the connection monitor runs the check, for the consumers and the Connections tab
        ConnectionCheck check = control.check("10.0.0.1");

        assertThat(check.results()).containsKey(ConnectionProbe.MONGODB);
        assertThat(check.allUp()).isFalse();
        assertThat(control.lastCheck()).isEqualTo(check);
        verify(events).publish(eq(ConnectionMonitor.ENTITY), eq("checked"), eq(control.instance()), any());
    }

    @Test
    void aCheckAskedThroughTheCommandsTopic_reachesTheConsumers() throws Exception {
        monitor.handle(new ConsumerCommand("c5", "*", "*", ConsumerCommand.CHECK, "10.0.0.1", null));

        for (int i = 0; i < 50 && !gate.isPaused(); i++) {
            Thread.sleep(20); // the check runs on a virtual thread
        }
        assertThat(gate.state()).isEqualTo(ConsumerGate.PAUSED_AUTO);
    }

    @Test
    void aCheck_pausesAutomatically_theGatesWhoseDependencyDoesNotAnswer() {
        // Decision 187: at start, at every full hour and when asked
        control.check("cataudit");
        assertThat(gate.state()).isEqualTo(ConsumerGate.PAUSED_AUTO);
        assertThat(gate.reason()).contains("mongodb unavailable at the check");

        mongoUp.set(true);
        control.resumeWhereDependenciesAnswer();
        assertThat(gate.isPaused()).isFalse();
    }

    @Test
    void aCheck_leavesAPauseByHand_andTheGatesWhoseDependenciesAnswer() {
        ConsumerGate tasks = control.register("tasks", "persistent://catacumbas69/cataudit/tasks", "cataudit",
                Set.of());
        gate.pauseManually("hugo");

        control.check("cataudit");

        assertThat(gate.state()).isEqualTo(ConsumerGate.PAUSED_MANUAL);
        assertThat(tasks.isPaused()).isFalse();
    }

    @Test
    void aReport_changesNothing() {
        // Decision 188: Catapulsar asks for the state; the replica only publishes it
        monitor.handle(new ConsumerCommand("c4", "*", "*", ConsumerCommand.REPORT, "catapulsar", null));
        assertThat(gate.isPaused()).isFalse();
        verify(events, never()).publish(any(), any(), any(), any());
    }

    @Test
    void closing_beforeTheStatusTopicOpened_isQuiet() {
        control.close();
        control.close();
        assertThat(gate.isPaused()).isFalse();
    }

    @Test
    void unavailable_namesTheDependencyThatIsDown() {
        assertThat(control.unavailable(gate)).hasValue("mongodb unavailable: timeout");

        mongoUp.set(true);
        assertThat(control.unavailable(gate)).isEmpty();
    }

    @Test
    void namesTheConsumerAfterTheAppAndTheInstance() {
        assertThat(control.consumerName()).isEqualTo("cataudit@" + control.instance());
    }
}
