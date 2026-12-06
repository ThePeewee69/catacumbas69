package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catapulsar.dto.OverviewResponse.Current;
import com.catacumbas69.catapulsar.dto.OverviewResponse.Row;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Builds overview rows from the topics read from Pulsar (orch.md decision 154): sums each topic or partition into
 * the row it belongs to (tenant, namespace or topic) and everything up for the summary. Pure logic, no I/O, so it
 * is unit-tested on its own.
 */
public final class OverviewAssembler {

    private final OverviewScope scope;
    private final Map<String, RowBuilder> rows = new TreeMap<>();

    /**
     * Creates an assembler.
     *
     * @param scope what a row is
     */
    public OverviewAssembler(OverviewScope scope) {
        this.scope = scope;
    }

    /**
     * Adds a row with nothing in it yet, so a tenant or namespace without topics still shows.
     *
     * @param name the row's name
     * @param namespaces its namespaces, {@code tenant/namespace}
     * @return this assembler
     */
    public OverviewAssembler addEmpty(String name, List<String> namespaces) {
        row(name).namespaces.addAll(namespaces);
        return this;
    }

    /**
     * Adds a topic or partition to its row.
     *
     * @param sample its state
     * @return this assembler
     */
    public OverviewAssembler addTopic(TopicSample sample) {
        RowBuilder row = row(scope.rowOf(sample));
        row.add(sample, scope == OverviewScope.NAMESPACE);
        return this;
    }

    /**
     * Returns the rows, sorted by name.
     *
     * @return one row per tenant, namespace or topic
     */
    public List<Row> rows() {
        return rows.entrySet().stream().map(entry -> entry.getValue().build(entry.getKey())).toList();
    }

    /**
     * Returns the sum of all rows.
     *
     * @return the summary row (name {@code null}), with every namespace of the scope
     */
    public Row summary() {
        RowBuilder sum = new RowBuilder();
        rows.values().forEach(sum::addAll);
        return sum.build(null);
    }

    private RowBuilder row(String name) {
        return rows.computeIfAbsent(name == null ? "?" : name, key -> new RowBuilder());
    }

    /** Running sums of one row. */
    private static final class RowBuilder {
        private final Set<String> topicKeys = new HashSet<>();
        private final Set<String> subscriptionKeys = new HashSet<>();
        private final Set<String> namespaces = new TreeSet<>();
        private final Set<String> topics = new TreeSet<>();
        private int partitions;
        private long backlogMsgs;
        private long backlogBytes;
        private double msgRateIn;
        private double msgRateOut;
        private double throughputIn;
        private double throughputOut;
        private long storageSize;
        private int producers;
        private int consumers;

        void add(TopicSample sample, boolean listTopic) {
            String key = sample.tenant() + "/" + sample.namespace() + "/" + sample.baseName();
            topicKeys.add(key);
            sample.subscriptions().forEach(sub -> subscriptionKeys.add(key + "|" + sub));
            namespaces.add(sample.tenant() + "/" + sample.namespace());
            if (listTopic) {
                topics.add(sample.topic());
            }
            partitions++;
            backlogMsgs += sample.backlogMsgs();
            backlogBytes += sample.backlogBytes();
            msgRateIn += sample.msgRateIn();
            msgRateOut += sample.msgRateOut();
            throughputIn += sample.throughputIn();
            throughputOut += sample.throughputOut();
            storageSize += sample.storageSize();
            producers += sample.producers();
            consumers += sample.consumers();
        }

        void addAll(RowBuilder other) {
            topicKeys.addAll(other.topicKeys);
            subscriptionKeys.addAll(other.subscriptionKeys);
            namespaces.addAll(other.namespaces);
            partitions += other.partitions;
            backlogMsgs += other.backlogMsgs;
            backlogBytes += other.backlogBytes;
            msgRateIn += other.msgRateIn;
            msgRateOut += other.msgRateOut;
            throughputIn += other.throughputIn;
            throughputOut += other.throughputOut;
            storageSize += other.storageSize;
            producers += other.producers;
            consumers += other.consumers;
        }

        Row build(String name) {
            Current current = new Current(topicKeys.size(), partitions, backlogMsgs, backlogBytes, msgRateIn,
                    msgRateOut, throughputIn, throughputOut, storageSize, subscriptionKeys.size(), producers,
                    consumers);
            return new Row(name, current, new ArrayList<>(namespaces), new ArrayList<>(topics));
        }
    }
}
