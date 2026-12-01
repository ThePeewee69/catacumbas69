package com.catacumbas69.catasonarr.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Catasonarr's own version and build time, for the page's side bar (orch.md decision 127), and Grafana's address, for
 * the page's error card (decision 129). Not Sonarr's version, which {@code /api/v3/system/status} reports to Sonarr's
 * clients.
 */
@Tag(name = "Session")
@RestController
public class VersionController {

    private final String version;
    private final Instant buildTime;
    private final String grafanaUrl;

    /**
     * Creates the controller.
     *
     * @param build build information, when the jar has it ({@code build-info} goal); not when run from the IDE
     * @param grafanaUrl Grafana's address, or {@code ""}
     */
    public VersionController(ObjectProvider<BuildProperties> build,
                             @Value("${catasonarr.grafana-url:}") String grafanaUrl) {
        BuildProperties info = build.getIfAvailable();
        this.version = info == null || info.getVersion() == null ? "dev" : info.getVersion();
        this.buildTime = info == null ? null : info.getTime();
        this.grafanaUrl = grafanaUrl == null ? "" : grafanaUrl.replaceAll("/+$", "");
    }

    /**
     * Catasonarr's version.
     *
     * @return {@code version} (e.g. {@code 0.1.0-SNAPSHOT}, or {@code dev}), {@code buildTime} (or {@code null}) and
     *         {@code grafanaUrl} (or {@code ""})
     */
    @Operation(summary = "Catasonarr's own version and build time")
    @GetMapping("/api/v1/version")
    public Map<String, Object> version() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", version);
        m.put("buildTime", buildTime);
        m.put("grafanaUrl", grafanaUrl);
        return m;
    }
}
