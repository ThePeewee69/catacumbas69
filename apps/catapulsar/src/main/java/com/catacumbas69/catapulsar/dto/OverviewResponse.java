package com.catacumbas69.catapulsar.dto;

import java.time.Instant;
import java.util.List;

/**
 * An overview of the cluster (rows = tenants), a tenant (rows = namespaces) or a namespace (rows = topics,
 * partitions summed): the current state, read from Pulsar's admin API when asked (orch.md decision 154). The history
 * is in Grafana's Pulsar dashboards; each row names what their variables take.
 *
 * @param scope {@code cluster}, {@code tenant} or {@code namespace}
 * @param tenant tenant of the scope, or {@code null}
 * @param namespace namespace of the scope, or {@code null}
 * @param readAt when Pulsar was read
 * @param unread topics or namespaces whose statistics could not be read, left out of the figures
 * @param summary the whole scope
 * @param rows one per tenant, namespace or topic, sorted by name
 */
public record OverviewResponse(
        String scope,
        String tenant,
        String namespace,
        Instant readAt,
        List<String> unread,
        Row summary,
        List<Row> rows) {

    /**
     * One tenant, namespace or topic.
     *
     * @param name tenant, namespace or topic name ({@code null} for the summary)
     * @param current its state now, summed over its topics
     * @param namespaces its namespaces, {@code tenant/namespace}, as Grafana's {@code namespace} variable takes them
     * @param topics on a topic row, its topic or its partitions, full names, as Grafana's {@code topic} variable takes
     *        them; empty on the other rows
     * @param kind on a topic row, what the topic is (orch.md decision 189); {@code null} on the other rows or when
     *        Pulsar did not say
     */
    public record Row(String name, Current current, List<String> namespaces, List<String> topics, TopicInfo kind) {

        /**
         * A row without a topic's kind: a tenant, a namespace or the summary.
         *
         * @param name tenant or namespace name ({@code null} for the summary)
         * @param current its state now
         * @param namespaces its namespaces
         * @param topics its topics, full names
         */
        public Row(String name, Current current, List<String> namespaces, List<String> topics) {
            this(name, current, namespaces, topics, null);
        }
    }

    /**
     * State now, summed over the topics of the row.
     *
     * @param topics topics (partitioned topics count once)
     * @param partitions topic partitions, or topics if not partitioned
     * @param backlogMsgs messages waiting
     * @param backlogBytes bytes waiting
     * @param msgRateIn published messages per second
     * @param msgRateOut delivered messages per second
     * @param throughputIn published bytes per second
     * @param throughputOut delivered bytes per second
     * @param storageSize bytes stored
     * @param subscriptions subscriptions (on a partitioned topic, each counts once)
     * @param producers producers
     * @param consumers consumers
     */
    public record Current(
            int topics,
            int partitions,
            long backlogMsgs,
            long backlogBytes,
            double msgRateIn,
            double msgRateOut,
            double throughputIn,
            double throughputOut,
            long storageSize,
            int subscriptions,
            int producers,
            int consumers) {
    }
}
