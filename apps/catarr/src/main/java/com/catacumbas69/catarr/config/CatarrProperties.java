package com.catacumbas69.catarr.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration catarr reads, under {@code catarr.*} (orch.md decision 180); each application fills it from its own
 * environment variables (Catasonarr's {@code CATASONARR_*}).
 *
 * @param pulsar Pulsar admin and binary clients (RES-2)
 * @param mongo MongoDB timeouts (RES-2)
 * @param compat how the application presents itself to its original's clients (Sonarr's, for Catasonarr)
 * @param outside how Pulsar and MongoDB are reached from outside the cluster, shown in Settings (decision 119)
 * @param trash the TRaSH Guides' custom formats on GitHub (decision 152)
 * @param profiles the repository's profile files (decision 152)
 */
@Validated
@ConfigurationProperties(prefix = "catarr")
public record CatarrProperties(
        @Valid @NotNull Pulsar pulsar,
        @Valid @NotNull Mongo mongo,
        @Valid @NotNull Compat compat,
        @Valid @NotNull Outside outside,
        @Valid @NotNull Trash trash,
        @Valid @NotNull Profiles profiles) {

    /**
     * Pulsar clients.
     *
     * @param serviceUrl admin API, e.g. {@code http://pulsar.pulsar.svc.cluster.local:8080}
     * @param connectTimeout admin connect timeout
     * @param readTimeout admin read timeout
     * @param requestTimeout admin request timeout
     * @param brokerUrl binary protocol, e.g. {@code pulsar://pulsar.pulsar.svc.cluster.local:6650}
     * @param listenerName advertised listener; empty in the cluster, {@code external} from the Mac
     * @param connectionTimeout binary connect timeout
     * @param operationTimeout binary operation timeout
     */
    public record Pulsar(
            @NotBlank String serviceUrl,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout,
            @NotNull Duration requestTimeout,
            @NotBlank String brokerUrl,
            String listenerName,
            @NotNull Duration connectionTimeout,
            @NotNull Duration operationTimeout) {
    }

    /**
     * MongoDB timeouts.
     *
     * @param serverSelectionTimeout how long to wait for a server
     * @param connectTimeout connect timeout
     * @param readTimeout read timeout
     */
    public record Mongo(
            @NotNull Duration serverSelectionTimeout,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout) {
    }

    /**
     * What {@code GET /api/v3/system/status} says (orch.md decision 109). Clients test the connection with it, and
     * some check the version, so it is Sonarr's version, not Catasonarr's own.
     *
     * @param instanceName the name shown by the clients, {@code Catasonarr}
     * @param version the Sonarr version reported, e.g. {@code 4.0.20.0}
     */
    public record Compat(
            @NotBlank String instanceName,
            @NotBlank String version) {
    }

    /**
     * How Pulsar and MongoDB are reached from outside the cluster (IntelliJ, Compass): their NodePorts on meloes, by
     * name (orch.md decisions 87 and 119). Only shown in Settings; Catasonarr itself uses the cluster's names.
     *
     * @param pulsarServiceUrl Pulsar's admin API, e.g. {@code http://meloes:31080}
     * @param pulsarBrokerUrl Pulsar's binary protocol, with the listener {@code external}, e.g.
     *     {@code pulsar://meloes:31650}
     * @param mongodbHosts MongoDB's NodePort, e.g. {@code meloes:32017}
     */
    public record Outside(@NotBlank String pulsarServiceUrl, @NotBlank String pulsarBrokerUrl,
                          @NotBlank String mongodbHosts) {
    }

    /**
     * The TRaSH Guides' custom formats on GitHub, for each format's {@code trash_id} (orch.md decision 152).
     *
     * @param apiUrl GitHub's API, e.g. {@code https://api.github.com}: one call lists the files
     * @param rawUrl GitHub's raw files, e.g. {@code https://raw.githubusercontent.com}
     * @param repository the guides' repository, {@code TRaSH-Guides/Guides}
     * @param branch its branch, {@code master}
     * @param maxAge how long the list fetched is kept before it is fetched again
     */
    public record Trash(
            @NotBlank String apiUrl,
            @NotBlank String rawUrl,
            @NotBlank String repository,
            @NotBlank String branch,
            @NotNull Duration maxAge) {
    }

    /**
     * The repository's profile files, mounted from a ConfigMap (orch.md decision 152). {@code catasonarr.yml} is
     * applied at start when it changed; both are compared with what Catasonarr has after each change in Settings, so
     * the page can show the files to commit.
     *
     * @param file catasonarr.yml's path, e.g. {@code /config/profiles/catasonarr.yml}; empty for none
     * @param recyclarrFile recyclarr.yml's path, e.g. {@code /config/profiles/recyclarr.yml}; empty for none
     */
    public record Profiles(String file, String recyclarrFile) {
    }
}
