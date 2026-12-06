package com.catacumbas69.catapulsar.controller;

import com.catacumbas69.catapulsar.dto.OverviewResponse;
import com.catacumbas69.catapulsar.dto.PulsarName;
import com.catacumbas69.catapulsar.service.OverviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.pulsar.client.admin.PulsarAdminException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cluster, tenant and namespace overviews: the state now, read from Pulsar's admin API (orch.md decision 154). The
 * history is in Grafana's Pulsar dashboards.
 */
@Tag(name = "Overview")
@RestController
@RequestMapping("/api/v1/overview")
public class OverviewController {

    private final OverviewService overview;

    /**
     * Creates the controller.
     *
     * @param overview overview builder
     */
    public OverviewController(OverviewService overview) {
        this.overview = overview;
    }

    /**
     * Overview of the cluster, one row per tenant.
     *
     * @return the overview
     * @throws PulsarAdminException if Pulsar does not answer
     */
    @Operation(summary = "Cluster overview (rows = tenants), the state now")
    @GetMapping
    public OverviewResponse cluster() throws PulsarAdminException {
        return overview.cluster();
    }

    /**
     * Overview of a tenant, one row per namespace.
     *
     * @param tenant tenant name
     * @return the overview
     * @throws PulsarAdminException if Pulsar does not answer or the tenant does not exist
     */
    @Operation(summary = "Tenant overview (rows = namespaces), the state now")
    @GetMapping("/{tenant}")
    public OverviewResponse tenant(@PathVariable @PulsarName String tenant) throws PulsarAdminException {
        return overview.tenant(tenant);
    }

    /**
     * Overview of a namespace, one row per topic.
     *
     * @param tenant tenant name
     * @param namespace namespace name
     * @return the overview
     * @throws PulsarAdminException if Pulsar does not answer or the namespace does not exist
     */
    @Operation(summary = "Namespace overview (rows = topics), the state now")
    @GetMapping("/{tenant}/{namespace}")
    public OverviewResponse namespace(@PathVariable @PulsarName String tenant,
                                      @PathVariable @PulsarName String namespace) throws PulsarAdminException {
        return overview.namespace(tenant, namespace);
    }
}
