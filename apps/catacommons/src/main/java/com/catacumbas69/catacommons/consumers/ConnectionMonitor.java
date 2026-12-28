package com.catacumbas69.catacommons.consumers;

import com.catacumbas69.catacommons.events.EventData;
import com.catacumbas69.catacommons.events.EventPublisher;
import com.catacumbas69.catacommons.pulsar.CatacumbasTopics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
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
 * The app's connections (orch.md decision 191): MongoDB, Pulsar's broker and admin API, and the services outside the
 * platform the app talks to, each a {@link ConnectionProbe}.
 *
 * <ul>
 *   <li>They are checked when the app is ready, at every full hour and when Catapulsar asks ({@code check}); a
 *       failure or a success the app sees while working ({@link #failed}, {@link #succeeded}) changes the state too,
 *       between checks.</li>
 *   <li>Each connection's {@link ConnectionStatus} is published on the non-persistent topic
 *       {@code catacumbas69/<app>/connections}, key {@code <instance>/<connection>}, by the producer
 *       {@code <app>@<instance>}: at every check, on every change and when Catapulsar asks ({@code report}). On
 *       shutdown, a tombstone for each, so the replica leaves the Connections tab at once.</li>
 *   <li>A connection that goes down or comes back is an event, {@code connection.lost} or
 *       {@code connection.restored}, so Cataudit has it; a check is {@code connection.checked}.</li>
 *   <li>Each connection is a gauge {@code catacumbas69_connection_up{app, connection, external}}, 1 while up, for
 *       Prometheus' alert.</li>
 *   <li>The commands ({@link ConsumerCommand}) are read here from {@code catacumbas69/<app>/commands}, from the latest
 *       message, by every replica, and passed on to the {@link Listener}s ({@link ConsumerControl}).</li>
 * </ul>
 *
 * <p>Probes run on virtual threads, never on the catacommons thread.
 */
public class ConnectionMonitor implements ApplicationListener<ApplicationReadyEvent>, AutoCloseable {

    /** Entity of the events this class publishes. */
    public static final String ENTITY = "connection";

    /** Who checked, for a failure or a success the app saw while working. */
    public static final String OPERATION = "operation";

    private static final Logger LOG = LoggerFactory.getLogger(ConnectionMonitor.class);
    private static final long TOMBSTONE_SECONDS = 3;
    /** A key, token or password in a query string, as an error message may carry a URL. */
    private static final Pattern SECRET_PARAM = Pattern.compile(
            "(?i)((?:api[_-]?key|apikey|token|x-plex-token|password|passkey|secret)=)[^&\\s\"']+");
    /** The user and password of a URL. */
    private static final Pattern URL_USER = Pattern.compile("(://)[^/@\\s]+@");

    /** Told of every command for this replica and of every check. */
    public interface Listener {

        /**
         * A command for this replica.
         *
         * @param command the command
         */
        void onCommand(ConsumerCommand command);

        /**
         * A check of every connection has ended.
         *
         * @param check its results
         */
        void onCheck(ConnectionCheck check);
    }

    private final PulsarClient client;
    private final String app;
    private final InstanceId instance;
    private final List<ConnectionProbe> probes;
    private final List<ConnectionProbes> sources;
    private final EventPublisher events;
    private final ScheduledExecutorService scheduler;
    private final Duration retry;
    private final Clock clock;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    /** Each connection's latest state, by name. */
    private final Map<String, ConnectionStatus> states = new ConcurrentHashMap<>();
    private final Set<String> gauged = ConcurrentHashMap.newKeySet();
    /** Held while a status is sent and while shutting down, so none is sent after the tombstones. */
    private final Object publishing = new Object();

    private volatile Producer<ConnectionStatus> statusProducer;
    private volatile Reader<ConsumerCommand> commandReader;
    private volatile ConnectionCheck lastCheck;
    private volatile MeterRegistry meters;
    private volatile boolean closed;

    /**
     * Creates the monitor.
     *
     * @param client Pulsar client
     * @param app app name
     * @param instance this replica
     * @param probes the app's fixed connections
     * @param sources the app's connections that change while it runs
     * @param events publishes the changes
     * @param scheduler runs the periodic work
     * @param retry how long to wait before trying again to open the topics
     * @param clock time source
     */
    public ConnectionMonitor(PulsarClient client, String app, InstanceId instance, List<ConnectionProbe> probes,
                             List<ConnectionProbes> sources, EventPublisher events,
                             ScheduledExecutorService scheduler, Duration retry, Clock clock) {
        this.client = client;
        this.app = app;
        this.instance = instance;
        this.probes = List.copyOf(probes);
        this.sources = List.copyOf(sources);
        this.events = events;
        this.scheduler = scheduler;
        this.retry = retry;
        this.clock = clock;
    }

    /**
     * Tells a listener of the commands and the checks.
     *
     * @param listener e.g. the consumer control
     */
    public void listen(Listener listener) {
        listeners.add(listener);
    }

    /**
     * Shows every connection, those known now and later, as a gauge.
     *
     * @param registry the app's meter registry
     */
    public void bindMeters(MeterRegistry registry) {
        this.meters = registry;
        states.values().forEach(this::gauge);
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
     * Returns the last check of every connection.
     *
     * @return the check, or {@code null} before the first
     */
    public ConnectionCheck lastCheck() {
        return lastCheck;
    }

    /**
     * Returns every connection's state, by name.
     *
     * @return the states
     */
    public List<ConnectionStatus> statuses() {
        return List.copyOf(new TreeMap<>(states).values());
    }

    /**
     * Opens the status producer and the command reader, and checks the connections now and at every full hour.
     *
     * @param event the application is ready
     */
    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        openStatusProducer();
        openCommandReader();
        Thread.ofVirtual().start(() -> check(app));
        atNextHour();
    }

    /**
     * How long until the next full hour. In the last minute of an hour it is the hour after: a timer may fire a little
     * before its time, and that hour's check, just done, was then asked for again with no wait, hundreds of times until
     * the hour turned (orch.md decision 227).
     *
     * @param now the time
     * @return the wait, never less than an hour less a minute after a check on the hour
     */
    static Duration untilNextHour(Instant now) {
        return Duration.between(now,
                now.plus(1, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.HOURS).plus(1, ChronoUnit.HOURS));
    }

    private void atNextHour() {
        if (closed) {
            return;
        }
        later(untilNextHour(clock.instant()).toMillis(), () -> {
            if (!closed) {
                Thread.ofVirtual().start(() -> check(app));
                atNextHour();
            }
        });
    }

    /**
     * Checks every connection now, records what changed ({@code connection.lost}, {@code connection.restored}),
     * publishes the check ({@code connection.checked}) and every state, and tells the listeners.
     *
     * @param actor who asked, or the app for the checks at start and at every full hour
     * @return the check
     */
    public ConnectionCheck check(String actor) {
        Map<String, ProbeResult> results = new LinkedHashMap<>();
        List<ConnectionProbe> all = allProbes();
        for (ConnectionProbe probe : all) {
            ProbeResult raw = safeProbe(probe);
            ProbeResult result = new ProbeResult(raw.up(), raw.millis(), masked(raw.error()));
            results.put(probe.name(), result);
            update(probe.name(), probe.external(), result, actor);
        }
        forgetGone(all);
        ConnectionCheck check = new ConnectionCheck(clock.instant().toString(), actor, results);
        lastCheck = check;
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("instance", instance.id());
        results.forEach((name, result) -> {
            details.put(name + ".up", result.up());
            details.put(name + ".millis", result.millis());
            details.put(name + ".error", result.error());
        });
        publishEvent("checked", instance.id(), actor, details);
        for (Listener listener : listeners) {
            try {
                listener.onCheck(check);
            } catch (RuntimeException e) {
                LOG.warn("Check not passed on: {}", e.getMessage());
            }
        }
        publishAll();
        return check;
    }

    /**
     * Checks one connection now, e.g. before resuming a consumer, and records a change.
     *
     * @param name the connection, e.g. {@link ConnectionProbe#MONGODB}
     * @return the result; down when the app has no such connection
     */
    public ProbeResult probe(String name) {
        for (ConnectionProbe probe : allProbes()) {
            if (probe.name().equals(name)) {
                ProbeResult result = safeProbe(probe);
                update(name, probe.external(), result, app);
                return result;
            }
        }
        return ProbeResult.down(0, "no such connection: " + name);
    }

    /**
     * Records a failure the app saw while working, e.g. a write to MongoDB that failed: a connection that was up
     * goes down until the next check or the next operation that works (orch.md decision 191).
     *
     * @param name the connection
     * @param error why it failed
     */
    public void failed(String name, String error) {
        ConnectionStatus known = states.get(name);
        if (known == null || known.up()) {
            update(name, known != null && known.external(), ProbeResult.down(0, error), OPERATION);
        }
    }

    /**
     * Records an operation that worked: a connection that was down is up again.
     *
     * @param name the connection
     */
    public void succeeded(String name) {
        ConnectionStatus known = states.get(name);
        if (known != null && !known.up()) {
            update(name, known.external(), ProbeResult.up(0), OPERATION);
        }
    }

    /**
     * Carries out a command if it is meant for this replica: {@code check} and {@code report} here, and every
     * command passed on to the listeners.
     *
     * @param command the command
     */
    public void handle(ConsumerCommand command) {
        if (command == null || command.action() == null || command.instance() == null
                || !command.forInstance(instance.id())) {
            return;
        }
        String actor = command.actor() == null ? "unknown" : command.actor();
        if (ConsumerCommand.CHECK.equals(command.action())) {
            Thread.ofVirtual().start(() -> check(actor));
        } else if (ConsumerCommand.REPORT.equals(command.action())) {
            publishAll();
        }
        for (Listener listener : listeners) {
            try {
                listener.onCommand(command);
            } catch (RuntimeException e) {
                LOG.warn("Command {} not passed on: {}", command.action(), e.getMessage());
            }
        }
    }

    private List<ConnectionProbe> allProbes() {
        List<ConnectionProbe> all = new ArrayList<>(probes);
        for (ConnectionProbes source : sources) {
            try {
                all.addAll(source.probes());
            } catch (RuntimeException e) {
                LOG.warn("Connections not listed: {}", e.getMessage());
            }
        }
        return all;
    }

    /** Drops the connections the app no longer has, e.g. a download client removed, with a tombstone each. */
    private void forgetGone(List<ConnectionProbe> all) {
        Set<String> names = ConcurrentHashMap.newKeySet();
        all.forEach(probe -> names.add(probe.name()));
        for (String name : List.copyOf(states.keySet())) {
            if (!names.contains(name)) {
                states.remove(name);
                tombstone(name);
            }
        }
    }

    /**
     * Hides the keys, tokens and passwords an error message may carry in a URL: the status and the events must never
     * have them.
     *
     * @param error the message, or {@code null}
     * @return the message with each secret {@code ********}
     */
    static String masked(String error) {
        if (error == null) {
            return null;
        }
        String hidden = SECRET_PARAM.matcher(error).replaceAll("$1********");
        return URL_USER.matcher(hidden).replaceAll("$1********@");
    }

    private void update(String name, boolean external, ProbeResult raw, String actor) {
        ProbeResult result = new ProbeResult(raw.up(), raw.millis(), masked(raw.error()));
        String now = clock.instant().toString();
        ConnectionStatus before = states.get(name);
        boolean changed = before == null || before.up() != result.up();
        String since = changed ? now : before.since();
        ConnectionStatus after = new ConnectionStatus(app, instance.id(), name, external, result.up(), since, now,
                actor, result.millis(), result.error());
        states.put(name, after);
        gauge(after);
        if (before != null && changed) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("connection", name);
            details.put("instance", instance.id());
            details.put("external", external);
            details.put("error", result.error());
            String action = result.up() ? "restored" : "lost";
            publishEvent(action, instance.id() + "/" + name, actor, details);
            if (result.up()) {
                LOG.info("Connection {} is back", name);
            } else {
                LOG.warn("Connection {} lost: {}", name, result.error());
            }
        } else if (before == null && !result.up()) {
            LOG.warn("Connection {} down: {}", name, result.error());
        }
        if (changed) {
            publish(after);
        }
    }

    private void gauge(ConnectionStatus status) {
        MeterRegistry registry = meters;
        if (registry == null || !gauged.add(status.connection())) {
            return;
        }
        String name = status.connection();
        Gauge.builder("catacumbas69.connection.up", states, s -> s.containsKey(name) && s.get(name).up() ? 1 : 0)
                .description("1 while the connection answers (orch.md decision 191)")
                .tags("app", app, "connection", name, "external", String.valueOf(status.external()))
                .register(registry);
    }

    private static ProbeResult safeProbe(ConnectionProbe probe) {
        try {
            return probe.probe();
        } catch (RuntimeException e) {
            return ProbeResult.down(0, e.getMessage());
        }
    }

    private void publishEvent(String action, String subject, String actor, Map<String, Object> details) {
        try {
            events.publish(ENTITY, action, subject, EventData.action(actor, details));
        } catch (RuntimeException e) {
            LOG.warn("Event connection.{} not published: {}", action, e.getMessage());
        }
    }

    /** Publishes the state of every connection. */
    void publishAll() {
        states.values().forEach(this::publish);
    }

    private void publish(ConnectionStatus status) {
        synchronized (publishing) {
            Producer<ConnectionStatus> producer = statusProducer;
            if (producer == null || closed) {
                return;
            }
            producer.newMessage().key(key(status.connection())).value(status).sendAsync().exceptionally(error -> {
                LOG.debug("Connection status not published: {}", error.getMessage());
                return null;
            });
        }
    }

    private void tombstone(String name) {
        synchronized (publishing) {
            Producer<ConnectionStatus> producer = statusProducer;
            if (producer == null || closed) {
                return;
            }
            producer.newMessage().key(key(name)).value(null).sendAsync().exceptionally(error -> null);
        }
    }

    private String key(String name) {
        return instance.id() + "/" + name;
    }

    private String producerName() {
        return app + "@" + instance.id();
    }

    private void openStatusProducer() {
        if (closed) {
            return;
        }
        client.newProducer(Schema.JSON(ConnectionStatus.class))
                .topic(CatacumbasTopics.connections(app))
                .producerName(producerName())
                .createAsync()
                .whenComplete((producer, error) -> {
                    if (error != null) {
                        LOG.warn("Connection status topic not open yet, retrying: {}", error.getMessage());
                        later(retry.toMillis(), this::openStatusProducer);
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
                .topic(CatacumbasTopics.commands(app))
                .subscriptionName(app + "-commands-" + instance.id())
                .readerName(producerName())
                .startMessageId(MessageId.latest)
                .readerListener((reader, message) -> onCommand(message))
                .createAsync()
                .whenComplete((reader, error) -> {
                    if (error != null) {
                        LOG.warn("Commands topic not read yet, retrying: {}", error.getMessage());
                        later(retry.toMillis(), this::openCommandReader);
                        return;
                    }
                    if (closed) {
                        reader.closeAsync();
                        return;
                    }
                    commandReader = reader;
                });
    }

    private void onCommand(Message<ConsumerCommand> message) {
        try {
            handle(message.getValue());
        } catch (RuntimeException e) {
            LOG.warn("Command {} not handled: {}", message.getMessageId(), e.getMessage());
        }
    }

    private void later(long millis, Runnable task) {
        try {
            scheduler.schedule(task, millis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            LOG.debug("Connection monitor task dropped, shutting down");
        }
    }

    /**
     * Writes a tombstone for every connection, after the last status, and closes the producer and the reader: the
     * replica leaves the Connections tab at once.
     */
    @Override
    public void close() {
        Producer<ConnectionStatus> producer;
        synchronized (publishing) {
            closed = true;
            producer = statusProducer;
        }
        if (producer != null) {
            // all at once, waited for together: a shutdown never waits more than TOMBSTONE_SECONDS
            List<CompletableFuture<?>> sent = new ArrayList<>();
            for (String name : states.keySet()) {
                sent.add(producer.newMessage().key(key(name)).value(null).sendAsync());
            }
            Tombstones.await(sent, TOMBSTONE_SECONDS, "Connections tab");
            producer.closeAsync();
        }
        Reader<ConsumerCommand> reader = commandReader;
        if (reader != null) {
            reader.closeAsync();
        }
    }
}
