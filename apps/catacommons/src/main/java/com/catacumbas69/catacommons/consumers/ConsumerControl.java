package com.catacumbas69.catacommons.consumers;

import com.catacumbas69.catacommons.CatacommonsProperties;
import com.catacumbas69.catacommons.events.EventData;
import com.catacumbas69.catacommons.events.EventPublisher;
import com.catacumbas69.catacommons.pulsar.CatacumbasTopics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.pulsar.client.api.Message;
import org.apache.pulsar.client.api.MessageId;
import org.apache.pulsar.client.api.Producer;
import org.apache.pulsar.client.api.PulsarClient;
import org.apache.pulsar.client.api.Reader;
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
 *   <li>The connections are checked when the app is ready and at every full hour, besides when asked; a dependency
 *       that does not answer pauses the gates that need it automatically (decision 187).</li>
 *   <li>Every {@code resume-check-interval}, the gates paused automatically are resumed once their dependencies
 *       answer.</li>
 *   <li>{@link ConsumerCommand}s ({@code pause}, {@code resume}, {@code check}) are read from
 *       {@code catacumbas69/<app>/consumer-commands}, from the latest message, by every replica.</li>
 *   <li>Changes and checks are published as {@code consumer.paused|resumed|checked} events, so Cataudit has them.</li>
 *   <li>Each gate is a gauge {@code catacumbas69_consumer_paused{app, consumer}}, 1 while paused, automatically or
 *       by hand, for Prometheus' alert (orch.md decision 154).</li>
 * </ul>
 *
 * <p>Status and commands go through Pulsar, not MongoDB: the usual reason to pause is MongoDB being down.
 * Probes run on virtual threads, never on the catacommons thread.
 */
public class ConsumerControl implements ApplicationListener<ApplicationReadyEvent>, AutoCloseable {

    /** Entity of the events this class publishes. */
    public static final String ENTITY = "consumer";

    private static final Logger LOG = LoggerFactory.getLogger(ConsumerControl.class);
    private static final long TOMBSTONE_SECONDS = 3;

    private final PulsarClient client;
    private final String app;
    private final InstanceId instance;
    private final List<ConnectionProbe> probes;
    private final EventPublisher events;
    private final ScheduledExecutorService scheduler;
    private final CatacommonsProperties.Consumers settings;
    private final Clock clock;
    private final List<ConsumerGate> gates = new CopyOnWriteArrayList<>();
    /** Held while a status is sent and while shutting down, so none is sent after the tombstones. */
    private final Object publishing = new Object();

    private volatile Producer<ConsumerStatus> statusProducer;
    private volatile Reader<ConsumerCommand> commandReader;
    private volatile ConnectionCheck lastCheck;
    private volatile boolean closed;
    private volatile MeterRegistry meters;

    /**
     * Creates the control.
     *
     * @param client Pulsar client
     * @param app app name
     * @param instance this replica
     * @param probes the app's connection checks
     * @param events publishes the changes
     * @param scheduler runs the periodic work
     * @param settings intervals and defaults
     * @param clock time source
     */
    public ConsumerControl(PulsarClient client, String app, InstanceId instance, List<ConnectionProbe> probes,
                           EventPublisher events, ScheduledExecutorService scheduler,
                           CatacommonsProperties.Consumers settings, Clock clock) {
        this.client = client;
        this.app = app;
        this.instance = instance;
        this.probes = List.copyOf(probes);
        this.events = events;
        this.scheduler = scheduler;
        this.settings = settings;
        this.clock = clock;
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
        return lastCheck;
    }

    /**
     * Opens the status producer and the command reader, starts the periodic work, and checks the connections now
     * and at every full hour (orch.md decision 187).
     *
     * @param event the application is ready
     */
    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        openStatusProducer();
        openCommandReader();
        every(settings.resumeCheckInterval().toMillis(),
                () -> Thread.ofVirtual().start(this::resumeWhereDependenciesAnswer));
        Thread.ofVirtual().start(() -> check(app));
        atNextHour();
    }

    /** Checks the connections at the next full hour, and so on (orch.md decision 187). */
    private void atNextHour() {
        if (closed) {
            return;
        }
        Instant now = clock.instant();
        Instant next = now.truncatedTo(ChronoUnit.HOURS).plus(1, ChronoUnit.HOURS);
        later(Duration.between(now, next).toMillis(), () -> {
            if (!closed) {
                Thread.ofVirtual().start(() -> check(app));
                atNextHour();
            }
        });
    }

    /**
     * Runs every probe now, keeps the result and publishes it ({@code consumer.checked}). A gate that needs a
     * dependency that does not answer is paused automatically, and resumed once it answers (orch.md decision 187).
     *
     * @param actor who asked, or the app for the checks at start and at every full hour
     * @return the check
     */
    public ConnectionCheck check(String actor) {
        Map<String, ProbeResult> results = new LinkedHashMap<>();
        for (ConnectionProbe probe : probes) {
            results.put(probe.name(), safeProbe(probe));
        }
        ConnectionCheck check = new ConnectionCheck(clock.instant().toString(), actor, results);
        lastCheck = check;
        Map<String, Object> details = new LinkedHashMap<>();
        results.forEach((name, result) -> {
            details.put(name + ".up", result.up());
            details.put(name + ".millis", result.millis());
            details.put(name + ".error", result.error());
        });
        publishEvent("checked", instance.id(), actor, details);
        results.forEach((name, result) -> {
            if (!result.up()) {
                gates.stream().filter(gate -> gate.dependencies().contains(name)).forEach(gate -> {
                    if (gate.pauseAutomatically(name + " unavailable at the check: " + result.error())) {
                        LOG.warn("Consumer {} paused: {} does not answer ({})", gate.name(), name, result.error());
                    }
                });
            }
        });
        publishAll();
        return check;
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
            case ConsumerCommand.CHECK -> Thread.ofVirtual().start(() -> check(actor));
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
     * Checks a consumer's dependencies now, to tell an outage from a failure of the message itself: a message that
     * failed while a dependency is down must not count towards the DLQ.
     *
     * @param gate the consumer
     * @return why it cannot work (e.g. {@code mongodb unavailable: …}), or empty when every dependency answers
     */
    public Optional<String> unavailable(ConsumerGate gate) {
        for (ConnectionProbe probe : probes) {
            if (gate.dependencies().contains(probe.name())) {
                ProbeResult result = safeProbe(probe);
                if (!result.up()) {
                    return Optional.of(probe.name() + " unavailable: " + result.error());
                }
            }
        }
        return Optional.empty();
    }

    private boolean dependenciesAnswer(ConsumerGate gate) {
        return probes.stream().filter(probe -> gate.dependencies().contains(probe.name()))
                .allMatch(probe -> safeProbe(probe).up());
    }

    private static ProbeResult safeProbe(ConnectionProbe probe) {
        try {
            return probe.probe();
        } catch (RuntimeException e) {
            return ProbeResult.down(0, e.getMessage());
        }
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
            producer.newMessage().key(key(gate)).value(gate.status(instance.id(), lastCheck)).sendAsync()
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

    private void openCommandReader() {
        if (closed) {
            return;
        }
        client.newReader(Schema.JSON(ConsumerCommand.class))
                .topic(CatacumbasTopics.consumerCommands(app))
                .subscriptionName(app + "-commands-" + instance.id())
                .readerName(consumerName())
                .startMessageId(MessageId.latest)
                .readerListener((reader, message) -> onCommand(message))
                .createAsync()
                .whenComplete((reader, error) -> {
                    if (error != null) {
                        LOG.warn("Consumer commands topic not read yet, retrying: {}", error.getMessage());
                        later(settings.statusInterval().toMillis(), this::openCommandReader);
                        return;
                    }
                    commandReader = reader;
                });
    }

    private void onCommand(Message<ConsumerCommand> message) {
        try {
            handle(message.getValue());
        } catch (RuntimeException e) {
            LOG.warn("Consumer command {} not handled: {}", message.getMessageId(), e.getMessage());
        }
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
     * producer and the reader: the replica leaves the Consumers panel at once (orch.md decision 187).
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
        Reader<ConsumerCommand> reader = commandReader;
        if (reader != null) {
            reader.closeAsync();
        }
    }
}
