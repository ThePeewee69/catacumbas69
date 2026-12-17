package com.catacumbas69.catapulsar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catapulsar.dto.OverviewResponse;
import com.catacumbas69.catapulsar.dto.TopicInfo;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.apache.pulsar.client.admin.Namespaces;
import org.apache.pulsar.client.admin.PulsarAdmin;
import org.apache.pulsar.client.admin.PulsarAdminException;
import org.apache.pulsar.client.admin.Tenants;
import org.apache.pulsar.client.admin.Topics;
import org.apache.pulsar.common.policies.data.SubscriptionStats;
import org.apache.pulsar.common.policies.data.TopicStats;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** Decision 154: the overviews read the state now from Pulsar. */
class OverviewServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T19:00:00Z");
    private static final String ORDERS = "persistent://home/media/orders";
    private static final String SYSTEM = "persistent://home/media/__change_events";

    private final PulsarAdmin admin = mock(PulsarAdmin.class);
    private final Tenants tenants = mock(Tenants.class);
    private final Namespaces namespaces = mock(Namespaces.class);
    private final Topics topics = mock(Topics.class);
    private final TopicCatalog catalog = mock(TopicCatalog.class);
    private final OverviewService service = new OverviewService(admin, Clock.fixed(NOW, ZoneOffset.UTC), catalog);

    OverviewServiceTest() {
        when(admin.tenants()).thenReturn(tenants);
        when(admin.namespaces()).thenReturn(namespaces);
        when(admin.topics()).thenReturn(topics);
    }

    @Test
    void namespace_readsEveryTopic_butPulsarsOwn() throws Exception {
        when(topics.getList("home/media")).thenReturn(List.of(ORDERS, SYSTEM));
        TopicStats orders = stats(12);
        when(topics.getStats(ORDERS)).thenReturn(orders);

        OverviewResponse overview = service.namespace("home", "media");

        assertThat(overview.scope()).isEqualTo("namespace");
        assertThat(overview.readAt()).isEqualTo(NOW);
        assertThat(overview.rows()).extracting(OverviewResponse.Row::name).containsExactly("orders");
        assertThat(overview.summary().current().backlogMsgs()).isEqualTo(12);
        assertThat(overview.unread()).isEmpty();
        verify(topics, never()).getStats(SYSTEM);
    }

    @Test
    void cluster_showsEveryTenant_evenWithoutTopics() throws Exception {
        when(tenants.getTenants()).thenReturn(List.of("home", "quiet"));
        when(namespaces.getNamespaces("home")).thenReturn(List.of("home/media"));
        when(namespaces.getNamespaces("quiet")).thenReturn(List.of("quiet/default"));
        when(topics.getList("home/media")).thenReturn(List.of(ORDERS));
        when(topics.getList("quiet/default")).thenReturn(List.of());
        TopicStats orders = stats(3);
        when(topics.getStats(ORDERS)).thenReturn(orders);

        OverviewResponse overview = service.cluster();

        assertThat(overview.rows()).extracting(row -> row.name() + "=" + row.current().backlogMsgs())
                .containsExactly("home=3", "quiet=0");
        assertThat(overview.rows().get(1).namespaces()).containsExactly("quiet/default");
    }

    @Test
    void aTopicThatCannotBeRead_isNamed_andTheRestShown() throws Exception {
        String broken = "persistent://home/media/broken";
        when(topics.getList("home/media")).thenReturn(List.of(ORDERS, broken));
        TopicStats orders = stats(1);
        when(topics.getStats(ORDERS)).thenReturn(orders);
        when(topics.getStats(broken)).thenThrow(mock(PulsarAdminException.class));

        OverviewResponse overview = service.namespace("home", "media");

        assertThat(overview.rows()).extracting(OverviewResponse.Row::name).containsExactly("orders");
        assertThat(overview.unread()).containsExactly(broken);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static TopicStats stats(long backlog) {
        SubscriptionStats sub = mock(SubscriptionStats.class);
        when(sub.getMsgBacklog()).thenReturn(backlog);
        when(sub.getConsumers()).thenReturn((List) List.of(Mockito.mock(Object.class)));
        TopicStats stats = mock(TopicStats.class);
        when(stats.getSubscriptions()).thenReturn((Map) Map.of("s1", sub));
        when(stats.getPublishers()).thenReturn((List) List.of());
        when(stats.getMsgRateIn()).thenReturn(1.5);
        return stats;
    }

    @Test
    void namespace_saysWhatEachTopicIs_andKeepsANonPersistentTopicApart() throws Exception {
        // Decision 189
        String other = "non-persistent://home/media/orders";
        when(topics.getList("home/media")).thenReturn(List.of(ORDERS, other));
        TopicStats persistentStats = stats(1); // built first: a mock is not set up inside another's stubbing
        TopicStats nonPersistentStats = stats(0);
        when(topics.getStats(ORDERS)).thenReturn(persistentStats);
        when(topics.getStats(other)).thenReturn(nonPersistentStats);
        TopicInfo persistent = new TopicInfo("orders", true, 0, null, 0L, 60, -1L, 0);
        TopicInfo nonPersistent = new TopicInfo("orders", false, 0, null, null, null, null, null);
        TopicInfo empty = new TopicInfo("later", true, 4, null, 0L, 60, -1L, 0);
        when(catalog.list("home", "media")).thenReturn(List.of(empty, persistent, nonPersistent,
                TopicInfo.partition("later-partition-0", empty)));

        OverviewResponse overview = service.namespace("home", "media");

        assertThat(overview.rows()).extracting(OverviewResponse.Row::kind)
                .containsExactly(empty, persistent, nonPersistent);
        assertThat(overview.rows()).extracting(OverviewResponse.Row::name).containsExactly("later", "orders", "orders");
    }
}
