package com.catacumbas69.catacommons.consumers;

import com.catacumbas69.catacommons.CatacommonsProperties;
import com.catacumbas69.catacommons.events.EventData;
import com.catacumbas69.catacommons.events.EventPublisher;
import com.catacumbas69.catacommons.pulsar.CatacumbasTopics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.pulsar.client.api.Producer;
import org.apache.pulsar.client.api.PulsarClient;
import org.apache.pulsar.client.api.Schema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;

/**
 * The app's consumers under control (orch.md decisions 66, 67, 154).
 *
 * <ul>
 *   <li>Each consumer is a {@link ConsumerGate}, registered by the app with the dependencies it needs.</li>
 *   <li>Each gate's {@link ConsumerStatus} is published on the non-persistent topic
 *       {@code catacumbas69/<app>/consumers} (orch.md decision 187), key {@code <instance>/<consumer>}, by the
 *       producer {@code <app>@<instance>}: when the app is ready, at every check (at start, at every full hour, when
 *       asked), on every change (a pause, MongoDB not answering, a resume) and when Catapulsar asks for it
 *       ({@code report}); no longer every few seconds (decision 188). On shutdown, once nothing else can be
 *       published, a tombstone for each, so the replica leaves the Consumers panel at once.</li>
 *   <li>The connections are checked by the {@link ConnectionMonitor} when the app is ready, at every full hour and
 *       when asked; a dependency that does not answer pauses the gates that need it automatically (decisions 187,
 *       191).</li>
 *   <li>Every {@code resume-check-interval}, the gates paused automatically are resumed once their dependencies
 *       answer.</li>
 *   <li>{@link ConsumerCommand}s ({@code pause}, {@code resume}, {@code check}, {@code report}) come from the
 *       monitor, which reads {@code catacumbas69/<app>/commands} (decision 191).</li>
 *   <li>Changes are published as {@code consumer.paused|resumed} events, so Cataudit has them; a check is the
 *       monitor's {@code connection.checked}.</li>
 *   <li>Each gate is a gauge {@code catacumbas69_consumer_paused{app, consumer}}, 1 while paused, automatically or
 *       by hand, for Prometheus' alert (orch.md decision 154).</li>
 * </ul>
 *
 * <p>Status and commands go through Pulsar, not MongoDB: the usual reason to pause is MongoDB being down.
 * Probes run on virtual threads, never on the catacommons thread.
 */
public class ConsumerControl implements ApplicationListener<ApplicationReadyEvent>, ConnectionMonitor.Listener,
        AutoCloseable {

    /** Entity of the events this class publishes. */
    public static final String ENTITY = "consumer";

    private static final Logger LOG = LoggerFactory.getLogger(ConsumerControl.class);
    private static final long TOMBSTONE_SECONDS = 3;

    private final PulsarClient client;
    private final String app;
    private final InstanceId instance;
    private final ConnectionMonitor monitor;
    private final EventPublisher events;
    private final ScheduledExecutorService scheduler;
    private final CatacommonsProperties.Consumers settings;
    private final Clock clock;
    private final List<ConsumerGate> gates = new CopyOnWriteArrayList<>();
    /** Held while a status is sent and while shutting down, so none is sent after the tombstones. */
    private final Object publishing = new Object();

    private volatile Producer<ConsumerStatus> statusProducer;
    private volatile boolean closed;
    private volatile MeterRegistry meters;

    /**
     * Creates the control.
     *
     * @param client Pulsar client
     * @param app app name
     * @param instance this replica
     * @param monitor the app's connections, which also brings the commands (orch.md decision 191)
     * @param events publishes the changes
     * @param scheduler runs the periodic work
     * @param settings intervals and defaults
     * @param clock time source
     */
    public ConsumerControl(PulsarClient client, String app, InstanceId instance, ConnectionMonitor monitor,
                           EventPublisher events, ScheduledExecutorService scheduler,
                           CatacommonsProperties.Consumers settings, Clock clock) {
        this.client = client;
        this.app = app;
        this.instance = instance;
        this.monitor = monitor;
        this.events = events;
        this.scheduler = scheduler;
        this.settings = settings;
        this.clock = clock;
        monitor.listen(this);
    }

    /**
     * Registers a consumer.
     *
     * @param name consumer name inside the app, e.g. {@code audit}
     * @param topic topic it reads
     * @param subscription its subscription
     * @param dependencies probes that must answer before an automatic resume, e.g. {@code mongodb}
     * @return its gate
     */
    public ConsumerGate register(String name, String topic, String subscription, Set<String> dependencies) {
        ConsumerGate gate = new ConsumerGate(name, topic, subscription, dependencies, app, clock, this::changed);
        gates.add(gate);
        MeterRegistry registry = meters;
        if (registry != null) {
            gauge(registry, gate);
        }
        return gate;
    }

    /**
     * Shows every gate, those registered before and after, as a gauge (orch.md decision 154).
     *
     * @param registry the app's meter registry
     */
    public void bindMeters(MeterRegistry registry) {
        this.meters = registry;
        gates.forEach(gate -> gauge(registry, gate));
    }

    private void gauge(MeterRegistry registry, ConsumerGate gate) {
        Gauge.builder("catacumbas69.consumer.paused", gate, g -> g.isPaused() ? 1 : 0)
                .description("1 while the consumer is paused, automatically or by hand")
                .tags("app", app, "consumer", gate.name())
                .register(registry);
    }

    /**
     * Returns the Pulsar consumer name to use for a consumer of this replica.
     *
     * @return {@code <app>@<instance>}
     */
    public String consumerName() {
        return app + "@" + instance.id();
    }

    /**
     * Returns this replica's identity.
     *
     * @return the instance id
     */
    public String instance() {
        return instance.id();
    }

    /**
     * Returns the registered consumers.
     *
     * @return the gates
     */
    public List<ConsumerGate> gates() {
        return List.copyOf(gates);
    }

    /**
     * Returns the last connection check.
     *
     * @return the check, or {@code null}
     */
    public ConnectionCheck lastCheck() {
        return monitor.lastCheck();
    }

    /**
     * Opens the status producer and starts the automatic resumes; the monitor checks the connections now and at every
     * full hour, and a dependency down pauses the gates that need it ({@link #onCheck}).
     *
     * @param event the application is ready
     */
    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        openStatusProducer();
        every(settings.resumeCheckInterval().toMillis(),
                () -> Thread.ofVirtual().start(this::resumeWhereDependenciesAnswer));
    }

    /**
     * Checks every connection now, through the monitor; a gate that needs a dependency that does not answer is paused
     * automatically, and resumed once it answers (orch.md decision 187).
     *
     * @param actor who asked, or the app
     * @return the check
     */
    public ConnectionCheck check(String actor) {
        return monitor.check(actor);
    }

    /**
     * Pauses automatically the gates whose dependency did not answer at a check, and publishes every gate.
     *
     * @param check the check's results
     */
    @Override
    public void onCheck(ConnectionCheck check) {
        check.results().forEach((name, result) -> {
            if (!result.up()) {
                gates.stream().filter(gate -> gate.dependencies().contains(name)).forEach(gate -> {
                    if (gate.pauseAutomatically(name + " unavailable at the check: " + result.error())) {
                        LOG.warn("Consumer {} paused: {} does not answer ({})", gate.name(), name, result.error());
                    }
                });
            }
        });
        publishAll();
    }

    /**
     * Carries out a command meant for this replica, passed on by the monitor: {@code pause}, {@code resume},
     * {@code report}; a {@code check} is the monitor's, and comes back as {@link #onCheck}.
     *
     * @param command the command
     */
    @Override
    public void onCommand(ConsumerCommand command) {
        handle(command);
    }

    /**
     * Carries out a command if it is meant for this replica.
     *
     * @param command the command
     */
    public void handle(ConsumerCommand command) {
        if (command == null || command.action() == null || command.instance() == null
                || !command.forInstance(instance.id())) {
            return;
        }
        String actor = command.actor() == null ? "unknown" : command.actor();
        switch (command.action()) {
            case ConsumerCommand.PAUSE -> gates.stream().filter(g -> command.forConsumer(g.name()))
                    .forEach(g -> g.pauseManually(actor));
            case ConsumerCommand.RESUME -> gates.stream().filter(g -> command.forConsumer(g.name()))
                    .forEach(g -> g.resumeManually(actor));
            case ConsumerCommand.CHECK -> LOG.debug("Check asked by {}: the connection monitor runs it", actor);
            case ConsumerCommand.REPORT -> publishAll();
            default -> LOG.warn("Unknown consumer command '{}' ignored", command.action());
        }
    }

    /** Resumes the gates paused automatically whose dependencies answer now. */
    void resumeWhereDependenciesAnswer() {
        for (ConsumerGate gate : gates) {
            if (ConsumerGate.PAUSED_AUTO.equals(gate.state()) && dependenciesAnswer(gate)) {
                LOG.info("Consumer {} resumed: {} answer again", gate.name(), gate.dependencies());
                gate.resumeAutomatically();
            }
        }
    }

    /**
     * Records a failure of a connection seen while working, e.g. a write to MongoDB that failed: the Connections tab
     * shows it down at once (orch.md decision 191).
     *
     * @param connection e.g. {@link ConnectionProbe#MONGODB}
     * @param error why
     */
    public void failed(String connection, String error) {
        monitor.failed(connection, error);
    }

    /**
     * Records an operation on a connection that worked: one that was down is up again.
     *
     * @param connection e.g. {@link ConnectionProbe#MONGODB}
     */
    public void succeeded(String connection) {
        monitor.succeeded(connection);
    }

    /**
     * Checks a consumer's dependencies now, to tell an outage from a failure of the message itself: a message that
     * failed while a dependency is down must not count towards the DLQ.
     *
     * @param gate the consumer
     * @return why it cannot work (e.g. {@code mongodb unavailable: …}), or empty when every dependency answers
     */
    public Optional<String> unavailable(ConsumerGate gate) {
        for (String name : gate.dependencies()) {
            ProbeResult result = monitor.probe(name);
            if (!result.up()) {
                return Optional.of(name + " unavailable: " + result.error());
            }
        }
        return Optional.empty();
    }

    private boolean dependenciesAnswer(ConsumerGate gate) {
        return gate.dependencies().stream().allMatch(name -> monitor.probe(name).up());
    }

    private void changed(ConsumerGate gate, String action, String actor, boolean automatic) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("consumer", gate.name());
        details.put("instance", instance.id());
        details.put("automatic", automatic);
        details.put("reason", gate.reason());
        publishEvent(action, instance.id() + "/" + gate.name(), actor, details);
        publish(gate);
    }

    private void publishEvent(String action, String subject, String actor, Map<String, Object> details) {
        try {
            events.publish(ENTITY, action, subject, EventData.action(actor, details));
        } catch (RuntimeException e) {
            LOG.warn("Event consumer.{} not published: {}", action, e.getMessage());
        }
    }

    /** Publishes the status of every gate. */
    void publishAll() {
        gates.forEach(this::publish);
    }

    private void publish(ConsumerGate gate) {
        synchronized (publishing) {
            Producer<ConsumerStatus> producer = statusProducer;
            if (producer == null || closed) {
                return;
            }
            producer.newMessage().key(key(gate)).value(gate.status(instance.id(), monitor.lastCheck())).sendAsync()
                    .exceptionally(error -> {
                        LOG.debug("Consumer status not published: {}", error.getMessage());
                        return null;
                    });
        }
    }

    private String key(ConsumerGate gate) {
        return instance.id() + "/" + gate.name();
    }

    private void openStatusProducer() {
        if (closed) {
            return;
        }
        client.newProducer(Schema.JSON(ConsumerStatus.class))
                .topic(CatacumbasTopics.consumers(app))
                .producerName(consumerName())
                .createAsync()
                .whenComplete((producer, error) -> {
                    if (error != null) {
                        LOG.warn("Consumer status topic not open yet, retrying: {}", error.getMessage());
                        later(settings.statusInterval().toMillis(), this::openStatusProducer);
                        return;
                    }
                    if (closed) {
                        producer.closeAsync();
                        return;
                    }
                    statusProducer = producer;
                    publishAll();
                });
    }

    private void every(long millis, Runnable task) {
        try {
            scheduler.scheduleWithFixedDelay(() -> {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    LOG.warn("Consumer control task failed: {}", e.getMessage());
                }
            }, millis, millis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            LOG.debug("Consumer control not scheduled, shutting down");
        }
    }

    private void later(long millis, Runnable task) {
        try {
            scheduler.schedule(task, millis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            LOG.debug("Consumer control retry dropped, shutting down");
        }
    }

    /**
     * Writes a tombstone for every gate, after the last status (none is sent once this starts), and closes the
     * producer: the replica leaves the Consumers panel at once (orch.md decision 187).
     */
    @Override
    public void close() {
        Producer<ConsumerStatus> producer;
        synchronized (publishing) {
            closed = true;
            producer = statusProducer;
        }
        if (producer != null) {
            for (ConsumerGate gate : gates) {
                try {
                    producer.newMessage().key(key(gate)).value(null).sendAsync().get(TOMBSTONE_SECONDS,
                            TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    LOG.warn("Consumer {} not cleared from the Consumers panel: interrupted", gate.name());
                } catch (Exception e) {
                    LOG.warn("Consumer {} not cleared from the Consumers panel: {}", gate.name(), e.getMessage());
                }
            }
            producer.closeAsync();
        }
    }
}
