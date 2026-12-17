package com.catacumbas69.catapulsar.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * What a topic is (orch.md decision 189): persistent or not, partitioned or a partition, compacted, and the
 * retention and TTL that apply to it (its own, else its namespace's, else the broker's). A field Pulsar did not
 * answer is {@code null}.
 *
 * @param name local name, e.g. {@code orders} or {@code orders-partition-0}
 * @param persistent {@code false} for a {@code non-persistent://} topic
 * @param partitions on a partitioned topic, its number of partitions; {@code 0} otherwise
 * @param partitionOf on a partition, the local name of its partitioned topic; {@code null} otherwise
 * @param compactionThreshold bytes of backlog past which Pulsar compacts the topic; {@code 0} when it never does
 * @param retentionMinutes how long acknowledged messages are kept; {@code -1} for ever, {@code 0} not kept
 * @param retentionSizeMb how much of them is kept, in MB; {@code -1} without limit
 * @param ttlSeconds how long an unacknowledged message lives; {@code 0} for ever
 */
public record TopicInfo(
        String name,
        boolean persistent,
        int partitions,
        String partitionOf,
        Long compactionThreshold,
        Integer retentionMinutes,
        Long retentionSizeMb,
        Integer ttlSeconds) {

    /**
     * Tells whether Pulsar compacts the topic by itself.
     *
     * @return {@code true} when the compaction threshold is above zero, {@code null} if it is not known
     */
    @JsonProperty("compacted")
    public Boolean compacted() {
        return compactionThreshold == null ? null : compactionThreshold > 0;
    }

    /**
     * Returns the same topic as a partition of another, with that topic's policies.
     *
     * @param local the partition's local name
     * @param parent its partitioned topic
     * @return the partition
     */
    public static TopicInfo partition(String local, TopicInfo parent) {
        return new TopicInfo(local, parent.persistent(), 0, parent.name(), parent.compactionThreshold(),
                parent.retentionMinutes(), parent.retentionSizeMb(), parent.ttlSeconds());
    }
}
