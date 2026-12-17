package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catapulsar.dto.OverviewResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import org.apache.pulsar.client.admin.PulsarAdmin;
import org.apache.pulsar.client.admin.PulsarAdminException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Builds the cluster, tenant and namespace overviews from Pulsar's admin API, when asked (orch.md decision 154):
 * the state now of every topic of the scope, summed per row. Pulsar's own topics ({@code __…}) are left out. At
 * most {@value #CONCURRENCY} statistics calls are in flight (PERF-6); a topic or namespace that cannot be read is
 * named in {@code unread} and the rest is shown (RES-12). The history is in Grafana's Pulsar dashboards.
 */
@Service
public class OverviewService {

    /** Statistics calls in flight at once. */
    static final int CONCURRENCY = 8;

    private static final Logger LOG = LoggerFactory.getLogger(OverviewService.class);

    private final PulsarAdmin admin;
    private final Clock clock;
    private final TopicCatalog catalog;

    /**
     * Creates the service.
     *
     * @param admin Pulsar admin client
     * @param clock time source
     * @param catalog what each topic of a namespace is (orch.md decision 189)
     */
    public OverviewService(PulsarAdmin admin, Clock clock, TopicCatalog catalog) {
        this.admin = admin;
        this.clock = clock;
        this.catalog = catalog;
    }

    /**
     * Overview of the whole cluster, one row per tenant.
     *
     * @return the overview
     * @throws PulsarAdminException if the tenants cannot be listed
     */
    public OverviewResponse cluster() throws PulsarAdminException {
        OverviewAssembler assembler = new OverviewAssembler(OverviewScope.CLUSTER);
        List<String> unread = Collections.synchronizedList(new ArrayList<>());
        List<String> namespaces = new ArrayList<>();
        for (String tenant : admin.tenants().getTenants()) {
            try {
                List<String> ofTenant = admin.namespaces().getNamespaces(tenant);
                assembler.addEmpty(tenant, ofTenant);
                namespaces.addAll(ofTenant);
            } catch (PulsarAdminException | RuntimeException e) {
                LOG.warn("Namespaces of tenant {} not read: {}", tenant, e.getMessage());
                assembler.addEmpty(tenant, List.of());
                unread.add(tenant);
            }
        }
        read(namespaces, assembler, unread);
        return response(OverviewScope.CLUSTER, null, null, assembler, unread);
    }

    /**
     * Overview of a tenant, one row per namespace.
     *
     * @param tenant tenant name
     * @return the overview
     * @throws PulsarAdminException if its namespaces cannot be listed (e.g. it does not exist)
     */
    public OverviewResponse tenant(String tenant) throws PulsarAdminException {
        OverviewAssembler assembler = new OverviewAssembler(OverviewScope.TENANT);
        List<String> namespaces = admin.namespaces().getNamespaces(tenant);
        namespaces.forEach(full -> assembler.addEmpty(full.substring(full.indexOf('/') + 1), List.of(full)));
        List<String> unread = Collections.synchronizedList(new ArrayList<>());
        read(namespaces, assembler, unread);
        return response(OverviewScope.TENANT, tenant, null, assembler, unread);
    }

    /**
     * Overview of a namespace, one row per topic (partitions summed into their topic).
     *
     * @param tenant tenant name
     * @param namespace namespace name without the tenant
     * @return the overview
     * @throws PulsarAdminException if its topics cannot be listed (e.g. it does not exist)
     */
    public OverviewResponse namespace(String tenant, String namespace) throws PulsarAdminException {
        OverviewAssembler assembler = new OverviewAssembler(OverviewScope.NAMESPACE);
        List<String> unread = Collections.synchronizedList(new ArrayList<>());
        readTopics(topicsOf(tenant + "/" + namespace), assembler, unread);
        try {
            catalog.list(tenant, namespace).stream()
                    .filter(kind -> !kind.name().startsWith("__"))
                    .forEach(assembler::addKind);
        } catch (PulsarAdminException | RuntimeException e) {
            LOG.warn("What the topics of {}/{} are not read: {}", tenant, namespace, e.getMessage());
        }
        return response(OverviewScope.NAMESPACE, tenant, namespace, assembler, unread);
    }

    private void read(List<String> namespaces, OverviewAssembler assembler, List<String> unread) {
        List<String> topics = new ArrayList<>();
        for (String namespace : namespaces) {
            try {
                topics.addAll(topicsOf(namespace));
            } catch (PulsarAdminException | RuntimeException e) {
                LOG.warn("Topics of {} not read: {}", namespace, e.getMessage());
                unread.add(namespace);
            }
        }
        readTopics(topics, assembler, unread);
    }

    private List<String> topicsOf(String namespace) throws PulsarAdminException {
        return TopicCatalog.allTopics(admin, namespace).stream().filter(t -> !TopicSample.isSystemTopic(t)).toList();
    }

    private void readTopics(List<String> topics, OverviewAssembler assembler, List<String> unread) {
        List<TopicSample> samples = Collections.synchronizedList(new ArrayList<>());
        Semaphore permits = new Semaphore(CONCURRENCY);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String topic : topics) {
                executor.submit(() -> {
                    permits.acquireUninterruptibly();
                    try {
                        samples.add(TopicSample.of(topic, admin.topics().getStats(topic)));
                    } catch (PulsarAdminException | RuntimeException e) {
                        LOG.warn("Statistics of {} not read: {}", topic, e.getMessage());
                        unread.add(topic);
                    } finally {
                        permits.release();
                    }
                });
            }
        }
        synchronized (samples) {
            samples.forEach(assembler::addTopic);
        }
    }

    private OverviewResponse response(OverviewScope scope, String tenant, String namespace,
                                      OverviewAssembler assembler, List<String> unread) {
        Instant now = clock.instant();
        List<String> sorted;
        synchronized (unread) {
            sorted = unread.stream().sorted().toList();
        }
        return new OverviewResponse(scope.value(), tenant, namespace, now, sorted, assembler.summary(),
                assembler.rows());
    }
}
