package com.catacumbas69.catapulsar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.catacumbas69.catapulsar.dto.TopicInfo;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.apache.pulsar.client.admin.PulsarAdmin;
import org.apache.pulsar.client.admin.PulsarAdminException;
import org.apache.pulsar.client.admin.TopicPolicies;
import org.apache.pulsar.client.admin.Topics;
import org.apache.pulsar.common.partition.PartitionedTopicMetadata;
import org.apache.pulsar.common.policies.data.RetentionPolicies;
import org.junit.jupiter.api.Test;

/** Decision 189: what each topic of a namespace is. */
class TopicCatalogTest {

    private static final String ORDERS = "persistent://home/media/orders";
    private static final String EVENTS = "persistent://home/media/events";
    private static final String STATUS = "non-persistent://home/media/events";

    private final PulsarAdmin admin = mock(PulsarAdmin.class);
    private final Topics topics = mock(Topics.class);
    private final TopicPolicies policies = mock(TopicPolicies.class);
    private final TopicCatalog catalog = new TopicCatalog(admin);

    TopicCatalogTest() throws Exception {
        when(admin.topics()).thenReturn(topics);
        when(admin.topicPolicies()).thenReturn(policies);
        when(topics.getList("home/media")).thenReturn(List.of(ORDERS + "-partition-1", STATUS, EVENTS,
                ORDERS + "-partition-0"));
        when(topics.getPartitionedTopicList("home/media")).thenReturn(List.of(ORDERS));
        when(topics.getPartitionedTopicMetadata(ORDERS)).thenReturn(new PartitionedTopicMetadata(2));
        when(policies.getCompactionThresholdAsync(anyString(), eq(true)))
                .thenReturn(CompletableFuture.completedFuture(0L));
        when(policies.getCompactionThresholdAsync(ORDERS, true))
                .thenReturn(CompletableFuture.completedFuture(1_048_576L));
        when(policies.getRetentionAsync(anyString(), eq(true)))
                .thenReturn(CompletableFuture.completedFuture(new RetentionPolicies(10_080, -1)));
        when(policies.getMessageTTL(anyString(), eq(true))).thenReturn(0);
        when(policies.getMessageTTL(STATUS, true)).thenThrow(new PulsarAdminException("not for non-persistent"));
    }

    @Test
    void listsEachPartitionedTopic_followedByItsPartitions_withItsPolicies() throws Exception {
        List<TopicInfo> listed = catalog.list("home", "media");

        assertThat(listed).extracting(TopicInfo::name)
                .containsExactly("events", "events", "orders", "orders-partition-0", "orders-partition-1");
        TopicInfo orders = listed.get(2);
        assertThat(orders.partitions()).isEqualTo(2);
        assertThat(orders.compacted()).isTrue();
        assertThat(orders.retentionMinutes()).isEqualTo(10_080);
        assertThat(orders.retentionSizeMb()).isEqualTo(-1L);
        assertThat(listed.get(3).partitionOf()).isEqualTo("orders");
        assertThat(listed.get(3).compactionThreshold()).isEqualTo(1_048_576L);
    }

    @Test
    void aPersistentTopic_comesBeforeANonPersistentOneOfTheSameName_andWhatPulsarDoesNotSayIsUnknown()
            throws Exception {
        List<TopicInfo> listed = catalog.list("home", "media");

        assertThat(listed.get(0).persistent()).isTrue();
        assertThat(listed.get(0).compacted()).isFalse();
        assertThat(listed.get(1).persistent()).isFalse();
        assertThat(listed.get(1).ttlSeconds()).isNull();
        assertThat(listed.get(1).retentionMinutes()).isEqualTo(10_080);
    }

    @Test
    void namesAPartitionsTopic() {
        assertThat(TopicCatalog.parentOf(ORDERS + "-partition-12")).isEqualTo(ORDERS);
        assertThat(TopicCatalog.parentOf(ORDERS)).isNull();
    }
}
