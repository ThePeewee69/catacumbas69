package com.catacumbas69.catasonarr.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;

class VersionControllerTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<BuildProperties> provider(BuildProperties info) {
        ObjectProvider<BuildProperties> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(info);
        return provider;
    }

    @Test
    void version_isCatasonarrsOwn_withItsBuildTime() {
        Properties p = new Properties();
        p.setProperty("version", "0.1.0-SNAPSHOT");
        p.setProperty("time", "2026-11-30T23:10:00Z");

        var answer = new VersionController(provider(new BuildProperties(p)), "https://grafana.example/").version();

        assertThat(answer).containsEntry("version", "0.1.0-SNAPSHOT")
                .containsEntry("buildTime", Instant.parse("2026-11-30T23:10:00Z"))
                .containsEntry("grafanaUrl", "https://grafana.example");
    }

    @Test
    void version_fromTheIde_isDev_withoutABuildTime() {
        var answer = new VersionController(provider(null), "").version();

        assertThat(answer).containsEntry("version", "dev").containsEntry("buildTime", null);
    }
}
