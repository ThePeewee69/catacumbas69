package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catacommons.consumers.DeadLetters;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.apache.pulsar.client.admin.PulsarAdminException;
import org.apache.pulsar.common.policies.data.SubscriptionStats;
import org.apache.pulsar.common.policies.data.TopicStats;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Housekeeping of the subscriptions left behind (orch.md decision 162): a durable subscription with no consumer and
 * no activity for some days (7 by default) is <b>abandoned</b>; its messages wait for no one. The Consumers panel
 * lists them to delete by hand, and once an hour the ones whose name matches a pattern Hugo chose ({@code *} for
 * any text, e.g. {@code catasonarr-pages-*}) are deleted by Catapulsar itself. Every deletion, by hand or not, is a
 * {@code subscription.deleted} event for the audit, with why. Pulsar's own subscriptions ({@code __…}), the
 * non-durable ones, Pulsar's system namespaces and the dead-letter topics' {@code dlq} are never touched.
 */
@Service
public class SubscriptionHousekeeping {

    /** Who deletes when no one asked: Catapulsar itself. */
    public static final String SELF = "catapulsar";

    /** The collection of the housekeeping's settings and last run. */
    static final String COLLECTION = "catapulsar_housekeeping";

    /** Its one document. */
    static final String ID = "subscriptions";

    /** Days without activity before a subscription is abandoned, unless changed. */
    static final int DEFAULT_DAYS = 7;

    /**
     * The names deleted by themselves, unless changed: the Catasonarr pages' subscriptions of the pods gone. Not
     * {@code *-pages-*}, which would also take Cataponte's {@code cataponte-pages-catasonarr} if its bridge stayed
     * off for days.
     */
    static final List<String> DEFAULT_PATTERNS = List.of("catasonarr-pages-*");

    private static final Logger LOG = LoggerFactory.getLogger(SubscriptionHousekeeping.class);
    private static final String SYSTEM_PREFIX = "__";
    private static final int MIN_DAYS = 1;
    private static final int MAX_DAYS = 365;

    /**
     * A subscription left behind.
     *
     * @param topic its topic, {@code persistent://tenant/namespace/topic}
     * @param subscription its name
     * @param backlog the messages waiting in it
     * @param lastActive when it last read or acknowledged, or {@code null} when never
     * @param automatic whether its name matches a pattern, so the hourly run deletes it
     */
    public record Abandoned(String topic, String subscription, long backlog, Instant lastActive, boolean automatic) {
    }

    /**
     * The housekeeping's settings and its last run.
     *
     * @param inactiveDays days without activity before a subscription is abandoned
     * @param patterns the names the hourly run deletes, {@code *} for any text
     * @param lastRun when it last ran by itself, or {@code null}
     * @param lastDeleted how many it deleted then
     */
    public record Settings(int inactiveDays, List<String> patterns, Instant lastRun, int lastDeleted) {
    }

    /**
     * A subscription to delete.
     *
     * @param topic its topic
     * @param subscription its name
     */
    public record Ref(String topic, String subscription) {
    }

    /**
     * What happened to one subscription asked to be deleted.
     *
     * @param topic its topic
     * @param subscription its name
     * @param deleted whether it was deleted
     * @param reason why not, or {@code null}
     */
    public record Outcome(String topic, String subscription, boolean deleted, String reason) {
    }

    private final PulsarAdminService admin;
    private final AuditService audit;
    private final MongoTemplate mongo;
    private final Clock clock;

    /**
     * Creates the housekeeping.
     *
     * @param admin Pulsar's admin
     * @param audit the audit
     * @param mongo Catapulsar's MongoDB, for the settings
     * @param clock the time
     */
    public SubscriptionHousekeeping(PulsarAdminService admin, AuditService audit, MongoTemplate mongo, Clock clock) {
        this.admin = admin;
        this.audit = audit;
        this.mongo = mongo;
        this.clock = clock;
    }

    /**
     * The settings and the last run; the defaults when nothing is stored or MongoDB does not answer.
     *
     * @return the settings
     */
    public Settings settings() {
        try {
            Document d = mongo.findById(ID, Document.class, COLLECTION);
            if (d == null) {
                return new Settings(DEFAULT_DAYS, DEFAULT_PATTERNS, null, 0);
            }
            Object patterns = d.get("patterns");
            Object lastRun = d.get("lastRun");
            return new Settings(d.get("inactiveDays") instanceof Number n ? n.intValue() : DEFAULT_DAYS,
                    patterns instanceof List<?> l ? l.stream().map(String::valueOf).toList() : DEFAULT_PATTERNS,
                    lastRun instanceof Date date ? date.toInstant() : null,
                    d.get("lastDeleted") instanceof Number n ? n.intValue() : 0);
        } catch (RuntimeException e) {
            LOG.warn("Housekeeping settings not read, the defaults are used: {}", e.getMessage());
            return new Settings(DEFAULT_DAYS, DEFAULT_PATTERNS, null, 0);
        }
    }

    /**
     * Changes the settings; each one that changes is a {@code setting.changed} for the audit.
     *
     * @param inactiveDays days without activity, 1 to 365
     * @param patterns the names the hourly run deletes; blank ones are left out
     * @param user who changed them
     * @return the settings now
     */
    public Settings change(int inactiveDays, List<String> patterns, String user) {
        if (inactiveDays < MIN_DAYS || inactiveDays > MAX_DAYS) {
            throw new InvalidSettingException("inactiveDays", "Must be between " + MIN_DAYS + " and " + MAX_DAYS);
        }
        List<String> clean = patterns == null ? List.of()
                : patterns.stream().filter(Objects::nonNull).map(String::trim).filter(p -> !p.isEmpty()).distinct()
                .toList();
        Settings before = settings();
        mongo.upsert(Query.query(Criteria.where("_id").is(ID)),
                new Update().set("inactiveDays", inactiveDays)
                        .set("patterns", clean), COLLECTION);
        if (before.inactiveDays() != inactiveDays) {
            audit.record(user, AuditAction.CHANGE_SETTING, null, Map.of("setting",
                    "housekeeping.subscriptions.inactive-days", "from", before.inactiveDays(), "to", inactiveDays));
        }
        if (!before.patterns().equals(clean)) {
            audit.record(user, AuditAction.CHANGE_SETTING, null, Map.of("setting",
                    "housekeeping.subscriptions.patterns", "from", before.patterns(), "to", clean));
        }
        return settings();
    }

    /**
     * Every subscription left behind, oldest activity first.
     *
     * @return the subscriptions abandoned now
     */
    public List<Abandoned> abandoned() {
        Settings s = settings();
        return abandoned(s.inactiveDays(), patterns(s.patterns()));
    }

    /**
     * Deletes subscriptions chosen by hand, each checked again first: one that has a consumer again, or no longer
     * exists, is left.
     *
     * @param refs the subscriptions
     * @param user who asked
     * @return what happened to each
     */
    public List<Outcome> delete(List<Ref> refs, String user) {
        Settings s = settings();
        List<Outcome> out = new ArrayList<>();
        for (Ref r : refs == null ? List.<Ref>of() : refs) {
            out.add(deleteOne(r, s.inactiveDays(), false, user));
        }
        return out;
    }

    /** Once an hour, five minutes after the start: {@link #run()}. */
    @Scheduled(initialDelayString = "PT5M", fixedDelayString = "PT1H")
    public void hourly() {
        run(SELF);
    }

    /**
     * The hourly run, or one asked for (Run now): deletes the abandoned subscriptions whose name matches a pattern,
     * as Catapulsar itself.
     *
     * @param user who asked, or {@link #SELF} for the hourly run
     * @return what happened to each
     */
    public List<Outcome> run(String user) {
        Settings s = settings();
        List<Pattern> patterns = patterns(s.patterns());
        if (patterns.isEmpty()) {
            return List.of();
        }
        List<Outcome> out = new ArrayList<>();
        try {
            for (Abandoned a : abandoned(s.inactiveDays(), patterns)) {
                if (a.automatic()) {
                    out.add(deleteOne(new Ref(a.topic(), a.subscription()), s.inactiveDays(), true, user));
                }
            }
        } catch (RuntimeException e) {
            LOG.warn("Subscription housekeeping stopped: {}", e.getMessage());
        }
        int deleted = (int) out.stream().filter(Outcome::deleted).count();
        try {
            mongo.upsert(Query.query(Criteria.where("_id").is(ID)),
                    new Update().set("lastRun", clock.instant())
                            .set("lastDeleted", deleted), COLLECTION);
        } catch (RuntimeException e) {
            LOG.debug("Last run not kept: {}", e.getMessage());
        }
        if (deleted > 0) {
            LOG.info("Subscription housekeeping deleted {} subscriptions left behind", deleted);
        }
        return out;
    }

    private List<Abandoned> abandoned(int days, List<Pattern> patterns) {
        Instant before = clock.instant().minus(Duration.ofDays(days));
        List<Abandoned> out = new ArrayList<>();
        try {
            for (String tenant : admin.listTenants()) {
                if ("pulsar".equals(tenant)) {
                    continue;
                }
                for (String namespace : admin.listNamespaces(tenant)) {
                    if ("public".equals(tenant) && "functions".equals(namespace)) {
                        continue;
                    }
                    // a non-persistent topic's subscriptions go with their consumers: none is left behind
                    for (String topic : admin.listPersistentTopicNames(tenant, namespace)) {
                        if (topic.startsWith(SYSTEM_PREFIX)) {
                            continue;
                        }
                        String full = PulsarAdminService.persistentTopic(tenant, namespace, topic);
                        collect(full, before, patterns, out);
                    }
                }
            }
        } catch (PulsarAdminException e) {
            throw new IllegalStateException("Pulsar did not answer: " + e.getMessage(), e);
        }
        out.sort((a, b) -> a.lastActive() == null ? -1 : b.lastActive() == null ? 1
                : a.lastActive().compareTo(b.lastActive()));
        return out;
    }

    private void collect(String topic, Instant before, List<Pattern> patterns, List<Abandoned> out) {
        TopicStats stats;
        try {
            stats = admin.getTopicStats(topic);
        } catch (PulsarAdminException | RuntimeException e) {
            LOG.debug("No stats of {}: {}", topic, e.getMessage());
            return;
        }
        if (stats == null || stats.getSubscriptions() == null) {
            return;
        }
        for (Map.Entry<String, ? extends SubscriptionStats> e : stats.getSubscriptions().entrySet()) {
            String name = e.getKey();
            SubscriptionStats sub = e.getValue();
            if (!leftBehind(topic, name, sub, before)) {
                continue;
            }
            out.add(new Abandoned(topic, name, sub.getMsgBacklog(), lastActive(sub), matches(name, patterns)));
        }
    }

    /** No consumer, durable, not Pulsar's nor the dead letters', and quiet since before. */
    static boolean leftBehind(String topic, String name, SubscriptionStats sub, Instant before) {
        if (name.startsWith(SYSTEM_PREFIX) || !sub.isDurable()
                || sub.getConsumers() != null && !sub.getConsumers().isEmpty()) {
            return false;
        }
        if (DeadLetters.SUBSCRIPTION.equals(name) && topic.endsWith("-DLQ")) {
            return false;
        }
        Instant last = lastActive(sub);
        return last == null || last.isBefore(before);
    }

    /** When it last read, was read from or acknowledged; {@code null} when never. */
    static Instant lastActive(SubscriptionStats sub) {
        long last = Math.max(Math.max(sub.getLastConsumedTimestamp(), sub.getLastAckedTimestamp()),
                Math.max(sub.getLastConsumedFlowTimestamp(), sub.getLastMarkDeleteAdvancedTimestamp()));
        return last > 0 ? Instant.ofEpochMilli(last) : null;
    }

    private Outcome deleteOne(Ref r, int days, boolean automatic, String user) {
        if (r.topic() == null || r.subscription() == null || r.subscription().startsWith(SYSTEM_PREFIX)) {
            return new Outcome(r.topic(), r.subscription(), false, "Not a subscription that can be deleted");
        }
        TopicStats stats;
        try {
            stats = admin.getTopicStats(r.topic());
        } catch (PulsarAdminException | RuntimeException e) {
            return new Outcome(r.topic(), r.subscription(), false, "Topic not found: " + e.getMessage());
        }
        SubscriptionStats sub = stats == null || stats.getSubscriptions() == null ? null
                : stats.getSubscriptions().get(r.subscription());
        if (sub == null) {
            return new Outcome(r.topic(), r.subscription(), false, "No longer there");
        }
        if (sub.getConsumers() != null && !sub.getConsumers().isEmpty()) {
            return new Outcome(r.topic(), r.subscription(), false, "It has a consumer again");
        }
        Instant last = lastActive(sub);
        try {
            admin.deleteSubscription(r.topic(), r.subscription());
        } catch (PulsarAdminException | RuntimeException e) {
            return new Outcome(r.topic(), r.subscription(), false, e.getMessage());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("subscription", r.subscription());
        details.put("reason", "housekeeping");
        details.put("automatic", automatic);
        details.put("inactiveDays", days);
        details.put("lastActive", last == null ? "never" : last.toString());
        details.put("backlog", sub.getMsgBacklog());
        audit.record(user, AuditAction.DELETE_SUBSCRIPTION, r.topic(), details);
        LOG.info("Subscription {} of {} deleted ({}, last active {})", r.subscription(), r.topic(),
                automatic ? "automatic" : "by " + user, last == null ? "never" : last);
        return new Outcome(r.topic(), r.subscription(), true, null);
    }

    /** The patterns as regular expressions: {@code *} is any text, the rest is taken as it is. */
    static List<Pattern> patterns(List<String> globs) {
        return globs == null ? List.of() : globs.stream().filter(g -> g != null && !g.isBlank())
                .map(g -> Pattern.compile(("\\Q" + g.trim() + "\\E").replace("*", "\\E.*\\Q"))).toList();
    }

    static boolean matches(String name, List<Pattern> patterns) {
        return patterns.stream().anyMatch(p -> p.matcher(name).matches());
    }
}
