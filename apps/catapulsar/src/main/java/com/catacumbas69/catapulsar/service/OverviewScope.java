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
}
