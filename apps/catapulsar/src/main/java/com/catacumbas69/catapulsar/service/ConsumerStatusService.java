package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catacommons.CatacommonsScheduler;
import com.catacumbas69.catacommons.consumers.ConnectionStatus;
import com.catacumbas69.catacommons.consumers.ConsumerApps;
import com.catacumbas69.catacommons.consumers.ConsumerCommand;
import com.catacumbas69.catacommons.consumers.ConsumerStatus;
import com.catacumbas69.catacommons.consumers.InstanceId;
import com.catacumbas69.catacommons.pulsar.CatacumbasTopics;
import com.catacumbas69.catapulsar.dto.ConsumerStatusResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.apache.pulsar.client.admin.PulsarAdmin;
import org.apache.pulsar.client.admin.PulsarAdminException;
import org.apache.pulsar.client.api.Message;
import org.apache.pulsar.client.api.MessageId;
import org.apache.pulsar.client.api.Producer;
import org.apache.pulsar.client.api.PulsarClient;
import org.apache.pulsar.client.api.PulsarClientException;
import org.apache.pulsar.client.api.Reader;
import org.apache.pulsar.client.api.Schema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * The apps' consumers for the Consumers panel (orch.md decisions 67, 154, 187): reads each app's non-persistent
 * {@code catacumbas69/<app>/consumers} with a reader named after Catapulsar ({@code catapulsar-consumers-<instance>}),
 * keeping each replica's latest status, and publishes the panel's commands on
 * {@code catacumbas69/<app>/commands}. Nothing is kept by Pulsar, and the replicas no longer repeat their
 * state (decision 188): Catapulsar asks for it ({@code report}) when it starts and while the panel is open, at most
 * every {@link #REPORT_EVERY}, waiting {@link #REPORT_WAIT} for the answers. A replica is shown while it answers:
 * one that says goodbye (a tombstone) leaves at once, one that answered neither the last report nor the one
 * before is gone and not shown (decision 187). The apps are
 * found, not named: every minute, those whose namespace has a {@code commands} topic ({@link ConsumerApps},
 * decision 118), so a new app appears on its own. Each request
 * is audited as {@code consumer.<action>-requested}; the app records what it did. Everything goes through Pulsar, so
 * it works while MongoDB is down.
 */
@Service
public class ConsumerStatusService implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    /** How often the apps are looked for again. */
    static final long DISCOVER_SECONDS = 60;

    /** The replicas are asked for their state at most this often, while the panel is open (decision 188). */
    static final Duration REPORT_EVERY = Duration.ofSeconds(10);

    /** How long a request for the panel waits for the answers to a report it sent (decision 188). */
    static final Duration REPORT_WAIT = Duration.ofMillis(1500);

    /** What Catapulsar heard last from a replica's consumer, and when. */
    record Heard(ConsumerStatus status, Instant at) {
    }

    /** What Catapulsar heard last about a replica's connection, and when (orch.md decision 191). */
    record HeardConnection(ConnectionStatus status, Instant at) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(ConsumerStatusService.class);
    private static final long SEND_TIMEOUT_SECONDS = 10;
    private static final long RETRY_SECONDS = 10;

    private final PulsarClient client;
    private final PulsarAdmin admin;
    private final CatacommonsScheduler scheduler;
    private final AuditService audit;
    private final Clock clock;
    private final InstanceId instance;
    private final Map<String, Reader<ConsumerStatus>> readers = new ConcurrentHashMap<>();
    private final Map<String, Reader<ConnectionStatus>> connectionReaders = new ConcurrentHashMap<>();
    /** By app, each replica's connection ({@code <instance>/<connection>}) and what was heard about it last. */
    private final Map<String, Map<String, HeardConnection>> connections = new ConcurrentHashMap<>();
    /** By app, each replica's consumer ({@code <instance>/<consumer>}) and what was heard from it last. */
    private final Map<String, Map<String, Heard>> statuses = new ConcurrentHashMap<>();
    /** When the replicas were last asked for their state; {@code null} before the first time. */
    private volatile Instant reportedAt;
    /** Held only to decide whether to ask; never while waiting for the answers. */
    private final ReentrantLock reporting = new ReentrantLock();
    private final Map<String, Producer<ConsumerCommand>> producers = new ConcurrentHashMap<>();
    private final Set<String> apps = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    /**
     * Creates the service.
     *
     * @param client Pulsar client
     * @param admin Pulsar admin client, to find the apps
     * @param scheduler runs the retries
     * @param audit audit log
     * @param clock time source
     * @param instance this replica of Catapulsar, to name its readers
     */
    public ConsumerStatusService(PulsarClient client, PulsarAdmin admin, CatacommonsScheduler scheduler,
                                 AuditService audit, Clock clock, InstanceId instance) {
        this.client = client;
        this.admin = admin;
        this.scheduler = scheduler;
        this.audit = audit;
        this.clock = clock;
        this.instance = instance;
    }

    /**
     * Looks for the apps now and every minute, in the background, and opens the readers of new ones.
     *
     * @param event the application is ready
     */
    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        try {
            scheduler.executor().scheduleWithFixedDelay(this::discover, 0, DISCOVER_SECONDS, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            LOG.debug("Consumer apps not looked for, shutting down");
        }
    }

    /**
     * Looks for the apps with consumer control and opens the readers of the new ones. When Pulsar does not answer,
     * the apps already found stay.
     */
    void discover() {
        if (closed) {
            return;
        }
        try {
            for (String app : ConsumerApps.discover(admin)) {
                if (apps.add(app)) {
                    LOG.info("Consumers of {} found", app);
                    openOrRetry(app);
                }
            }
        } catch (PulsarAdminException | RuntimeException e) {
            LOG.warn("Apps with consumers not looked for, retrying in {} s: {}", DISCOVER_SECONDS, e.getMessage());
        }
    }

    /**
     * Returns every consumer of every app, by app, consumer and instance. Asks the replicas for their state first if
     * they were not asked within {@link #REPORT_EVERY}, and waits {@link #REPORT_WAIT} for the answers; a replica
     * that answered neither this report nor the one before is gone and left out (orch.md decisions 187, 188).
     *
     * @return the consumers; an app not heard from yet has none
     */
    public List<ConsumerStatusResponse> list() {
        Instant asked = reportIfDue();
        Instant since = asked.minus(REPORT_EVERY);
        List<ConsumerStatusResponse> result = new ArrayList<>();
        statuses.values().forEach(replicas -> {
            replicas.values().removeIf(heard -> isGone(heard, since));
            replicas.values().forEach(heard -> result.add(ConsumerStatusResponse.of(heard.status(), false)));
        });
        result.sort(Comparator.comparing(ConsumerStatusResponse::app).thenComparing(ConsumerStatusResponse::consumer)
                .thenComparing(ConsumerStatusResponse::instance));
        return result;
    }

    /**
     * Returns every connection of every replica of every app (orch.md decision 191), asking the replicas first as
     * {@link #list()} does; a replica that answered neither this report nor the one before is left out.
     *
     * @return the connections, by app, instance and connection
     */
    public List<ConnectionStatus> connections() {
        Instant asked = reportIfDue();
        Instant since = asked.minus(REPORT_EVERY);
        List<ConnectionStatus> result = new ArrayList<>();
        connections.values().forEach(replicas -> {
            replicas.values().removeIf(heard -> heard.at().isBefore(since));
            replicas.values().forEach(heard -> result.add(heard.status()));
        });
        result.sort(Comparator.comparing(ConnectionStatus::app).thenComparing(ConnectionStatus::instance)
                .thenComparing(ConnectionStatus::connection));
        return result;
    }

    /**
     * Asks every replica of every app to check its connections now (orch.md decision 191), audited once per app; the
     * answers come on the connections topics, so the next {@link #connections()} shows them.
     *
     * @param user who asked (the signed-in user)
     * @return the apps asked
     * @throws ResponseStatusException {@code 503} if Pulsar refuses the command for an app
     */
    public List<String> checkAll(String user) {
        List<String> asked = new ArrayList<>();
        for (String app : List.copyOf(apps).stream().sorted().toList()) {
            ConsumerCommand command = new ConsumerCommand(UUID.randomUUID().toString(), ConsumerCommand.ALL,
                    ConsumerCommand.ALL, ConsumerCommand.CHECK, user, clock.instant().toString());
            try {
                producer(app).sendAsync(command).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw unavailable(app, e);
            } catch (Exception e) {
                throw unavailable(app, e);
            }
            audit.record(user, AuditAction.CHECK_CONNECTIONS, CatacumbasTopics.commands(app), Map.of("app", app));
            asked.add(app);
        }
        reportedAt = null; // the next look asks again, and hears the new results
        return asked;
    }

    /**
     * Publishes a command for an app's consumers and audits the request.
     *
     * @param app app name
     * @param instance a replica or {@code *}
     * @param consumer a consumer or {@code *}
     * @param action {@code pause}, {@code resume} or {@code check}
     * @param user who made the change (the signed-in user)
     * @throws ResponseStatusException {@code 400} for an app not found (yet) or an unknown action, {@code 503} if
     *     Pulsar refuses
     */
    public void send(String app, String instance, String consumer, String action, String user) {
        if (!apps.contains(app)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown app '" + app + "'");
        }
        AuditAction audited = switch (action) {
            case ConsumerCommand.PAUSE -> AuditAction.PAUSE_CONSUMER;
            case ConsumerCommand.RESUME -> AuditAction.RESUME_CONSUMER;
            case ConsumerCommand.CHECK -> AuditAction.CHECK_CONSUMER;
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown action '" + action + "'");
        };
        ConsumerCommand command = new ConsumerCommand(UUID.randomUUID().toString(), instance, consumer, action, user,
                clock.instant().toString());
        try {
            producer(app).sendAsync(command).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable(app, e);
        } catch (Exception e) {
            throw unavailable(app, e);
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("app", app);
        details.put("instance", instance);
        details.put("consumer", consumer);
        audit.record(user, audited, CatacumbasTopics.commands(app), details);
    }

    /** A replica heard from before {@code since}: it answered neither the last report nor the one before. */
    static boolean isGone(Heard heard, Instant since) {
        return heard.at().isBefore(since);
    }

    /**
     * Asks every replica of every app for its state, unless they were asked within {@link #REPORT_EVERY}, and waits
     * until {@link #REPORT_WAIT} has passed since they were asked, for the answers.
     *
     * <p>The wait is outside the lock: requests run on virtual threads, and a virtual thread that sleeps while holding
     * a {@code synchronized} monitor keeps its carrier thread (Java 21); with Catapulsar's one CPU there is one
     * carrier, so every request, the liveness probe's too, stopped while one waited, and Kubernetes restarted the pod
     * when the Consumers panel was open.
     *
     * @return when they were last asked
     */
    Instant reportIfDue() {
        Instant now = clock.instant();
        Instant asked;
        boolean due;
        reporting.lock();
        try {
            Instant last = reportedAt;
            due = last == null || !last.plus(REPORT_EVERY).isAfter(now);
            asked = due ? now : last;
            if (due) {
                reportedAt = now;
            }
        } finally {
            reporting.unlock();
        }
        if (due) {
            apps.forEach(this::report);
        }
        long left = REPORT_WAIT.toMillis() - Duration.between(asked, now).toMillis();
        if (left > 0) {
            try {
                Thread.sleep(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return asked;
    }

    /**
     * Asks an app's replicas for their state; not audited, it changes nothing (decision 188). Nothing here waits: it
     * is called by the panel's requests and by Pulsar's own threads when a reader opens, and opening the producer can
     * take Pulsar's whole operation timeout.
     */
    private void report(String app) {
        ConsumerCommand command = new ConsumerCommand(UUID.randomUUID().toString(), ConsumerCommand.ALL,
                ConsumerCommand.ALL, ConsumerCommand.REPORT, "catapulsar", clock.instant().toString());
        try {
            producerAsync(app).thenCompose(producer -> producer.sendAsync(command)).exceptionally(error -> {
                LOG.debug("State of {}'s replicas not asked for: {}", app, error.getMessage());
                return null;
            });
        } catch (RuntimeException e) {
            LOG.debug("State of {}'s replicas not asked for: {}", app, e.getMessage());
        }
    }

    /** The producer of an app's commands, opened without waiting if it is not open. */
    private CompletableFuture<Producer<ConsumerCommand>> producerAsync(String app) {
        Producer<ConsumerCommand> existing = producers.get(app);
        if (existing != null && existing.isConnected()) {
            return CompletableFuture.completedFuture(existing);
        }
        return client.newProducer(Schema.JSON(ConsumerCommand.class))
                .topic(CatacumbasTopics.commands(app))
                .sendTimeout((int) SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .createAsync()
                .thenApply(created -> {
                    Producer<ConsumerCommand> previous = producers.put(app, created);
                    if (previous != null && previous != created) {
                        previous.closeAsync();
                    }
                    return created;
                });
    }

    private Producer<ConsumerCommand> producer(String app) throws PulsarClientException {
        Producer<ConsumerCommand> existing = producers.get(app);
        if (existing != null && existing.isConnected()) {
            return existing;
        }
        Producer<ConsumerCommand> created = client.newProducer(Schema.JSON(ConsumerCommand.class))
                .topic(CatacumbasTopics.commands(app))
                .sendTimeout((int) SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .create();
        Producer<ConsumerCommand> previous = producers.put(app, created);
        if (previous != null) {
            previous.closeAsync();
        }
        return created;
    }

    private static ResponseStatusException unavailable(String app, Exception e) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Command not sent to " + app + " (Pulsar): " + e.getMessage(), e);
    }

    private void openOrRetry(String app) {
        try {
            open(app);
        } catch (RuntimeException e) {
            LOG.warn("Consumer status of {} not opened, retrying in {} s: {}", app, RETRY_SECONDS, e.getMessage());
            later(() -> openOrRetry(app));
        }
    }

    private void open(String app) {
        if (closed) {
            return;
        }
        openConnections(app);
        Map<String, Heard> replicas = statuses.computeIfAbsent(app, a -> new ConcurrentHashMap<>());
        client.newReader(Schema.JSON(ConsumerStatus.class))
                .topic(CatacumbasTopics.consumers(app))
                .subscriptionName(readerName())
                .readerName(readerName())
                .startMessageId(MessageId.latest)
                .readerListener((reader, message) -> remember(replicas, message, clock.instant()))
                .createAsync()
                .whenComplete((reader, error) -> {
                    if (error != null) {
                        LOG.warn("Consumer status of {} not read yet, retrying in {} s: {}", app, RETRY_SECONDS,
                                error.getMessage());
                        later(() -> openOrRetry(app));
                        return;
                    }
                    readers.put(app, reader);
                    report(app); // the replicas no longer repeat their state: ask for it (decision 188)
                });
    }

    private void openConnections(String app) {
        if (connectionReaders.containsKey(app)) {
            return;
        }
        Map<String, HeardConnection> replicas = connections.computeIfAbsent(app, a -> new ConcurrentHashMap<>());
        client.newReader(Schema.JSON(ConnectionStatus.class))
                .topic(CatacumbasTopics.connections(app))
                .subscriptionName(connectionsReaderName())
                .readerName(connectionsReaderName())
                .startMessageId(MessageId.latest)
                .readerListener((reader, message) -> rememberConnection(replicas, message, clock.instant()))
                .createAsync()
                .whenComplete((reader, error) -> {
                    if (error != null) {
                        LOG.warn("Connections of {} not read yet, retrying in {} s: {}", app, RETRY_SECONDS,
                                error.getMessage());
                        later(() -> openConnections(app));
                        return;
                    }
                    if (closed) {
                        reader.closeAsync();
                        return;
                    }
                    connectionReaders.put(app, reader);
                    report(app);
                });
    }

    /** Catapulsar's name on the connections topics (orch.md decision 191). */
    String connectionsReaderName() {
        return "catapulsar-connections-" + instance.id();
    }

    /** Keeps a replica's connection and when it was heard; a tombstone (no value) is one that is gone. */
    static void rememberConnection(Map<String, HeardConnection> replicas, Message<ConnectionStatus> message,
                                   Instant now) {
        String key = message.getKey();
        if (key == null) {
            return;
        }
        ConnectionStatus status;
        try {
            status = message.getValue();
        } catch (RuntimeException e) {
            LOG.debug("Connection status {} not read: {}", key, e.getMessage());
            return;
        }
        if (status == null) {
            replicas.remove(key);
        } else {
            replicas.put(key, new HeardConnection(status, now));
        }
    }

    /** Catapulsar's name on the consumers topics, so Pulsar's statistics say who reads them (decision 187). */
    String readerName() {
        return "catapulsar-consumers-" + instance.id();
    }

    /** Keeps a replica's status and when it was heard; a tombstone (no value) is a replica that stopped. */
    static void remember(Map<String, Heard> replicas, Message<ConsumerStatus> message, Instant now) {
        String key = message.getKey();
        if (key == null) {
            return;
        }
        ConsumerStatus status;
        try {
            status = message.getValue();
        } catch (RuntimeException e) {
            LOG.debug("Consumer status {} not read: {}", key, e.getMessage());
            return;
        }
        if (status == null) {
            replicas.remove(key);
        } else {
            replicas.put(key, new Heard(status, now));
        }
    }

    private void later(Runnable task) {
        try {
            scheduler.executor().schedule(task, RETRY_SECONDS, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            LOG.debug("Consumer status view not retried, shutting down");
        }
    }

    /** Closes the readers and producers. */
    @Override
    public void destroy() {
        closed = true;
        readers.values().forEach(Reader::closeAsync);
        connectionReaders.values().forEach(Reader::closeAsync);
        producers.values().forEach(Producer::closeAsync);
    }
}
