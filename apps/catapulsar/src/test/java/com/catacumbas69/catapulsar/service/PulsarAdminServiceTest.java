package com.catacumbas69.catapulsar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.apache.pulsar.client.admin.PulsarAdmin;
import org.apache.pulsar.client.admin.PulsarAdminException;
import org.apache.pulsar.client.admin.Topics;
import org.apache.pulsar.common.partition.PartitionedTopicMetadata;
import org.junit.jupiter.api.Test;

class PulsarAdminServiceTest {

    private static final String TOPIC = "persistent://home/media/events";

    private final PulsarAdmin pulsarAdmin = mock(PulsarAdmin.class);
    private final Topics topics = mock(Topics.class);
    private final PulsarAdminService service = new PulsarAdminService(pulsarAdmin, mock(ProducerCache.class),
            mock(TopicCatalog.class));

    PulsarAdminServiceTest() {
        when(pulsarAdmin.topics()).thenReturn(topics);
    }

    @Test
    void createTopic_explainsAPartitionedTopicWithTheSameName() throws Exception {
        doThrow(mock(PulsarAdminException.ConflictException.class)).when(topics).createNonPartitionedTopic(TOPIC);
        when(topics.getPartitionedTopicMetadata(TOPIC)).thenReturn(new PartitionedTopicMetadata(1));

        assertThatThrownBy(() -> service.createTopic(TOPIC))
                .isInstanceOf(PartitionedTopicExistsException.class)
                .hasMessageContaining("partitioned topic with 1 partition(s)");
    }

    @Test
    void createTopic_keepsTheConflict_whenTheTopicIsNotPartitioned() throws Exception {
        doThrow(mock(PulsarAdminException.ConflictException.class)).when(topics).createNonPartitionedTopic(TOPIC);
        when(topics.getPartitionedTopicMetadata(TOPIC)).thenReturn(new PartitionedTopicMetadata(0));

        assertThatThrownBy(() -> service.createTopic(TOPIC)).isInstanceOf(PulsarAdminException.ConflictException.class);
    }

    @Test
    void createTopic_withPartitions_createsAPartitionedTopic() throws Exception {
        service.createTopic(TOPIC, 3);

        verify(topics).createPartitionedTopic(TOPIC, 3);
        verify(topics, never()).createNonPartitionedTopic(TOPIC);
    }

    @Test
    void aPartitionedTopic_isDeletedWithItsPartitions_andItsStatsAreSummed() throws Exception {
        // Decision 189: a partitioned topic can be opened and deleted
        when(topics.getPartitionedTopicMetadata(TOPIC)).thenReturn(new PartitionedTopicMetadata(2));

        service.getTopicStats(TOPIC);
        service.deleteTopic(TOPIC);

        verify(topics).getPartitionedStats(TOPIC, false, false, true, false);
        verify(topics).deletePartitionedTopic(TOPIC, true);
        verify(topics, never()).delete(TOPIC, true);
    }

    @Test
    void aTopicWithoutPartitions_isReadAndDeletedAsBefore() throws Exception {
        when(topics.getPartitionedTopicMetadata(TOPIC)).thenReturn(new PartitionedTopicMetadata(0));

        service.getTopicStats(TOPIC);
        service.deleteTopic(TOPIC);

        verify(topics).getStats(TOPIC, false, true, false);
        verify(topics).delete(TOPIC, true);
    }

    @Test
    void housekeeping_readsOnlyThePersistentTopics_byLocalName() throws Exception {
        when(topics.getList("home/media")).thenReturn(List.of("persistent://home/media/orders",
                "non-persistent://home/media/status", "persistent://home/media/sharded-partition-0"));

        assertThat(service.listPersistentTopicNames("home", "media")).containsExactly("orders", "sharded-partition-0");
    }
}
