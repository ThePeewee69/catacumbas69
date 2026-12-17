package com.catacumbas69.catacommons.consumers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.apache.pulsar.client.admin.PulsarAdmin;
import org.junit.jupiter.api.Test;

class ConsumerAppsTest {

    @Test
    void discover_theAppsWhoseNamespaceHasAConsumerCommandsTopic() throws Exception {
        PulsarAdmin admin = mock(PulsarAdmin.class, RETURNS_DEEP_STUBS);
        when(admin.namespaces().getNamespaces("catacumbas69"))
                .thenReturn(List.of("catacumbas69/cataudit", "catacumbas69/cataponte", "catacumbas69/catasonarr"));
        when(admin.topics().getList("catacumbas69/cataudit")).thenReturn(List.of(
                "persistent://catacumbas69/cataudit/events", "persistent://catacumbas69/cataudit/consumer-commands"));
        when(admin.topics().getList("catacumbas69/cataponte"))
                .thenReturn(List.of("persistent://catacumbas69/cataponte/events"));
        when(admin.topics().getList("catacumbas69/catasonarr"))
                .thenReturn(List.of("persistent://catacumbas69/catasonarr/consumer-commands"));

        assertThat(ConsumerApps.discover(admin)).containsExactly("catasonarr", "cataudit");
    }
}
