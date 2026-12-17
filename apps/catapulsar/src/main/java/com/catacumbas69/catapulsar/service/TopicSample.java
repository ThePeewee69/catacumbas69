package com.catacumbas69.catapulsar.service;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.pulsar.common.policies.data.SubscriptionStats;
import org.apache.pulsar.common.policies.data.TopicStats;

/**
 * The state of one topic or partition, read from Pulsar for an overview (orch.md decision 154).
 *
 * @param topic full name, e.g. {@code persistent://home/media/orders-partition-0}
 * @param tenant its tenant
 * @param namespace its namespace, without the tenant
 * @param baseName its local name without partition suffix, e.g. {@code orders}
 * @param msgRateIn published messages per second
 * @param msgRateOut delivered messages per second
 * @param throughputIn published bytes per second
 * @param throughputOut delivered bytes per second
 * @param backlogMsgs messages waiting, summed over its subscriptions
 * @param backlogBytes bytes waiting
 * @param storageSize bytes stored
 * @param subscriptions the names of its subscriptions
 * @param producers producers
 * @param consumers consumers over all its subscriptions
 */
public record TopicSample(
        String topic,
        String tenant,
        String namespace,
        String baseName,
        double msgRateIn,
        double msgRateOut,
        double throughputIn,
        double throughputOut,
        long backlogMsgs,
        long backlogBytes,
        long storageSize,
        Set<String> subscriptions,
        int producers,
        int consumers) {

    private static final Pattern PARTITION_SUFFIX = Pattern.compile("-partition-\\d+$");
    private static final String SCHEME_SEPARATOR = "://";

    /**
     * Converts Pulsar's statistics.
     *
     * @param topic full topic name
     * @param stats statistics returned by the admin API
     * @return the sample
     * @throws IllegalArgumentException if the name is not {@code scheme://tenant/namespace/local}
     */
    public static TopicSample of(String topic, TopicStats stats) {
        String[] parts = parts(topic);
        Map<String, ? extends SubscriptionStats> subs = stats.getSubscriptions() == null
                ? Map.of() : stats.getSubscriptions();
        long backlog = subs.values().stream().mapToLong(SubscriptionStats::getMsgBacklog).sum();
        int consumers = subs.values().stream()
                .mapToInt(sub -> sub.getConsumers() == null ? 0 : sub.getConsumers().size())
                .sum();
        int producers = stats.getPublishers() == null ? 0 : stats.getPublishers().size();
        return new TopicSample(topic, parts[0], parts[1], baseName(parts[2]), stats.getMsgRateIn(),
                stats.getMsgRateOut(), stats.getMsgThroughputIn(), stats.getMsgThroughputOut(), backlog,
                stats.getBacklogSize(), stats.getStorageSize(), subs.keySet().stream().collect(Collectors.toSet()),
                producers, consumers);
    }

    /**
     * Tells whether the topic is persistent (orch.md decision 189).
     *
     * @return {@code false} for a {@code non-persistent://} topic
     */
    public boolean persistent() {
        return TopicCatalog.isPersistent(topic);
    }

    /**
     * Tells whether a topic is one of Pulsar's own, such as {@code __change_events}, left out of the overviews.
     *
     * @param topic full topic name
     * @return {@code true} if its local name starts with two underscores, or the name cannot be read
     */
    public static boolean isSystemTopic(String topic) {
        try {
            return parts(topic)[2].startsWith("__");
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    /**
     * Returns a local name without its partition suffix.
     *
     * @param local e.g. {@code orders-partition-3}
     * @return e.g. {@code orders}
     */
    static String baseName(String local) {
        return PARTITION_SUFFIX.matcher(local).replaceFirst("");
    }

    private static String[] parts(String topic) {
        int scheme = topic.indexOf(SCHEME_SEPARATOR);
        String path = scheme < 0 ? topic : topic.substring(scheme + SCHEME_SEPARATOR.length());
        String[] parts = path.split("/", 3);
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
            throw new IllegalArgumentException("Not a tenant/namespace/topic name: " + topic);
        }
        return parts;
    }
}
