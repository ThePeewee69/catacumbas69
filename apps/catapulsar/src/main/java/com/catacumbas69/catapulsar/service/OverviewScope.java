package com.catacumbas69.catapulsar.service;

import java.util.Locale;
import java.util.function.Function;

/**
 * What an overview shows: the cluster (rows = tenants), a tenant (rows = namespaces) or a namespace (rows =
 * topics, partitions summed).
 */
public enum OverviewScope {

    /** Whole cluster, one row per tenant. */
    CLUSTER(TopicSample::tenant),
    /** One tenant, one row per namespace. */
    TENANT(TopicSample::namespace),
    /** One namespace, one row per topic. */
    NAMESPACE(TopicSample::baseName);

    private final Function<TopicSample, String> row;

    OverviewScope(Function<TopicSample, String> row) {
        this.row = row;
    }

    /**
     * Returns the scope as the API names it.
     *
     * @return {@code cluster}, {@code tenant} or {@code namespace}
     */
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Returns the row a topic belongs to.
     *
     * @param topic a topic or partition
     * @return its tenant, namespace or local name without partition suffix
     */
    public String rowOf(TopicSample topic) {
        return row.apply(topic);
    }

    /**
     * Returns the key of the row a topic belongs to: its row's name, except that on a namespace a non-persistent
     * topic and a persistent one of the same name are two rows (orch.md decision 189).
     *
     * @param topic a topic or partition
     * @return the row's key
     */
    public String keyOf(TopicSample topic) {
        return this == NAMESPACE ? topicKey(rowOf(topic), topic.persistent()) : rowOf(topic);
    }

    /**
     * Returns the key of a topic's row on a namespace overview.
     *
     * @param name local name without partition suffix
     * @param persistent {@code false} for a non-persistent topic
     * @return the key; sorts with its name, a persistent topic before a non-persistent one
     */
    public static String topicKey(String name, boolean persistent) {
        return persistent ? name : name + " (non-persistent)";
    }
}
