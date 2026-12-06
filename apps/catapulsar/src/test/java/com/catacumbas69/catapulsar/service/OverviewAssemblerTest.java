package com.catacumbas69.catapulsar.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catapulsar.dto.OverviewResponse.Row;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Decision 154: the overview rows, summed from the topics read from Pulsar. */
class OverviewAssemblerTest {

    @Test
    void namespaceView_sumsPartitionsIntoTheirTopic_andNamesThemForGrafana() {
        OverviewAssembler assembler = new OverviewAssembler(OverviewScope.NAMESPACE)
                .addTopic(topic("media", "orders-partition-0", 10, 2.5, "s1"))
                .addTopic(topic("media", "orders-partition-1", 5, 1.5, "s1"))
                .addTopic(topic("media", "audit", 0, 0));

        List<Row> rows = assembler.rows();

        assertThat(rows).extracting(Row::name).containsExactly("audit", "orders");
        Row orders = rows.get(1);
        assertThat(orders.current().topics()).isEqualTo(1);
        assertThat(orders.current().partitions()).isEqualTo(2);
        assertThat(orders.current().backlogMsgs()).isEqualTo(15);
        assertThat(orders.current().msgRateIn()).isEqualTo(4.0);
        assertThat(orders.current().subscriptions()).isEqualTo(1);
        assertThat(orders.namespaces()).containsExactly("home/media");
        assertThat(orders.topics()).containsExactly("persistent://home/media/orders-partition-0",
                "persistent://home/media/orders-partition-1");
    }

    @Test
    void tenantView_countsDistinctTopicsPerNamespace_andListsNoTopics() {
        OverviewAssembler assembler = new OverviewAssembler(OverviewScope.TENANT)
                .addTopic(topic("media", "orders-partition-0", 1, 0))
                .addTopic(topic("media", "orders-partition-1", 1, 0))
                .addTopic(topic("media", "audit", 1, 0))
                .addTopic(topic("logs", "app", 1, 0));

        assertThat(assembler.rows()).extracting(row -> row.name() + "=" + row.current().topics())
                .containsExactly("logs=1", "media=2");
        assertThat(assembler.rows().get(0).topics()).isEmpty();
        assertThat(assembler.summary().current().topics()).isEqualTo(3);
        assertThat(assembler.summary().namespaces()).containsExactly("home/logs", "home/media");
    }

    @Test
    void anEmptyRow_showsWithZeros() {
        OverviewAssembler assembler = new OverviewAssembler(OverviewScope.CLUSTER)
                .addEmpty("quiet", List.of("quiet/default"));

        Row quiet = assembler.rows().get(0);

        assertThat(quiet.name()).isEqualTo("quiet");
        assertThat(quiet.current().topics()).isZero();
        assertThat(quiet.namespaces()).containsExactly("quiet/default");
    }

    @Test
    void summary_addsRowsTogether() {
        OverviewAssembler assembler = new OverviewAssembler(OverviewScope.TENANT)
                .addTopic(topic("media", "orders", 10, 1, "a", "b"))
                .addTopic(topic("logs", "app", 5, 2, "a"));

        Row summary = assembler.summary();

        assertThat(summary.name()).isNull();
        assertThat(summary.current().backlogMsgs()).isEqualTo(15);
        assertThat(summary.current().msgRateIn()).isEqualTo(3.0);
        assertThat(summary.current().subscriptions()).isEqualTo(3);
    }

    private static TopicSample topic(String namespace, String local, long backlog, double rateIn, String... subs) {
        return new TopicSample("persistent://home/" + namespace + "/" + local, "home", namespace,
                TopicSample.baseName(local), rateIn, 0, 0, 0, backlog, backlog * 100, 1000, Set.of(subs), 0, 0);
    }
}
