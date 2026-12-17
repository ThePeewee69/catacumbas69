package com.catacumbas69.catapulsar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.apache.pulsar.common.policies.data.ConsumerStats;
import org.apache.pulsar.common.policies.data.SubscriptionStats;
import org.apache.pulsar.common.policies.data.TopicStats;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;

/** Decision 162: the subscriptions left behind, deleted by hand or by the hourly run, each audited. */
class SubscriptionHousekeepingTest {

    private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
    private static final String PAGES = "persistent://catacumbas69/catasonarr/pages";

    private final PulsarAdminService admin = mock(PulsarAdminService.class);
    private final AuditService audit = mock(AuditService.class);
    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private SubscriptionHousekeeping housekeeping;

    @BeforeEach
    void setUp() throws Exception {
        housekeeping = new SubscriptionHousekeeping(admin, audit, mongo, Clock.fixed(NOW, ZoneOffset.UTC));
        when(admin.listTenants()).thenReturn(List.of("pulsar", "catacumbas69"));
        when(admin.listNamespaces("catacumbas69")).thenReturn(List.of("catasonarr"));
        when(admin.listPersistentTopicNames("catacumbas69", "catasonarr")).thenReturn(List.of("pages"));
    }

    @Test
    void aPattern_isAnyTextForTheStar_andTheRestAsItIs() {
        var patterns = SubscriptionHousekeeping.patterns(List.of("*-pages-*", "a.b"));

        assertThat(SubscriptionHousekeeping.matches("catasonarr-pages-catasonarr-7bb9-2kf29-651f", patterns)).isTrue();
        assertThat(SubscriptionHousekeeping.matches("cataponte-pages-catasonarr", patterns)).isTrue();
        assertThat(SubscriptionHousekeeping.matches("a.b", patterns)).isTrue();
        assertThat(SubscriptionHousekeeping.matches("axb", patterns)).isFalse();
    }

    @Test
    void theDefaultPattern_takesThePodsPagesSubscriptions_notCatapontes() {
        var patterns = SubscriptionHousekeeping.patterns(SubscriptionHousekeeping.DEFAULT_PATTERNS);

        assertThat(SubscriptionHousekeeping.matches("catasonarr-pages-catasonarr-7bb9-2kf29-651f", patterns)).isTrue();
        assertThat(SubscriptionHousekeeping.matches("cataponte-pages-catasonarr", patterns)).isFalse();
    }

    @Test
    void leftBehind_isDurable_withoutConsumers_andQuietForTheDays() {
        Instant before = NOW.minusSeconds(7 * 86_400);

        assertThat(SubscriptionHousekeeping.leftBehind(PAGES, "s", sub(true, 0, days(10)), before)).isTrue();
        assertThat(SubscriptionHousekeeping.leftBehind(PAGES, "s", sub(true, 0, days(2)), before)).isFalse();
        assertThat(SubscriptionHousekeeping.leftBehind(PAGES, "s", sub(true, 1, days(10)), before)).isFalse();
        assertThat(SubscriptionHousekeeping.leftBehind(PAGES, "s", sub(false, 0, days(10)), before)).isFalse();
        assertThat(SubscriptionHousekeeping.leftBehind(PAGES, "__compaction", sub(true, 0, days(10)), before))
                .isFalse();
        assertThat(SubscriptionHousekeeping.leftBehind(PAGES + "-DLQ", "dlq", sub(true, 0, days(10)), before))
                .isFalse();
        assertThat(SubscriptionHousekeeping.leftBehind(PAGES, "never", sub(true, 0, 0), before)).isTrue();
    }

    @Test
    void theHourlyRun_deletesOnlyTheAbandonedThatMatch_andAuditsEach() throws Exception {
        when(mongo.findById(eq(SubscriptionHousekeeping.ID), eq(Document.class), anyString())).thenReturn(null);
        SubscriptionStats old = sub(true, 0, days(10));
        when(old.getMsgBacklog()).thenReturn(528L);
        TopicStats stats = mock(TopicStats.class);
        doReturn(Map.of("catasonarr-pages-catasonarr-old-1", old, "kept-by-hand", sub(true, 0, days(10)),
                "catasonarr-pages-catasonarr-now-2", sub(true, 1, days(0)))).when(stats).getSubscriptions();
        when(admin.getTopicStats(PAGES)).thenReturn(stats);

        var out = housekeeping.run(SubscriptionHousekeeping.SELF);

        assertThat(out).singleElement().satisfies(o -> {
            assertThat(o.subscription()).isEqualTo("catasonarr-pages-catasonarr-old-1");
            assertThat(o.deleted()).isTrue();
        });
        verify(admin).deleteSubscription(PAGES, "catasonarr-pages-catasonarr-old-1");
        verify(admin, never()).deleteSubscription(PAGES, "kept-by-hand");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> details = ArgumentCaptor.forClass(Map.class);
        verify(audit).record(eq("catapulsar"), eq(AuditAction.DELETE_SUBSCRIPTION), eq(PAGES), details.capture());
        assertThat(details.getValue()).containsEntry("reason", "housekeeping").containsEntry("automatic", true)
                .containsEntry("backlog", 528L);
    }

    @Test
    void aSubscriptionWithAConsumerAgain_isNotDeletedByHand() throws Exception {
        when(mongo.findById(eq(SubscriptionHousekeeping.ID), eq(Document.class), anyString())).thenReturn(null);
        TopicStats stats = mock(TopicStats.class);
        doReturn(Map.of("s", sub(true, 1, days(10)))).when(stats).getSubscriptions();
        when(admin.getTopicStats(PAGES)).thenReturn(stats);

        var out = housekeeping.delete(List.of(new SubscriptionHousekeeping.Ref(PAGES, "s")), "peewee69");

        assertThat(out).singleElement().satisfies(o -> assertThat(o.deleted()).isFalse());
        verify(admin, never()).deleteSubscription(any(), any());
    }

    private static long days(int ago) {
        return ago == 0 ? NOW.toEpochMilli() : NOW.minusSeconds(ago * 86_400L).toEpochMilli();
    }

    private static SubscriptionStats sub(boolean durable, int consumers, long lastActive) {
        SubscriptionStats s = mock(SubscriptionStats.class);
        when(s.isDurable()).thenReturn(durable);
        List<ConsumerStats> list = consumers == 0 ? List.of() : List.of(mock(ConsumerStats.class));
        doReturn(list).when(s).getConsumers();
        when(s.getLastConsumedTimestamp()).thenReturn(lastActive);
        return s;
    }
}
