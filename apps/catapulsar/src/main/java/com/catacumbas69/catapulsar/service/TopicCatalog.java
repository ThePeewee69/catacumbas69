package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catapulsar.dto.TopicInfo;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pulsar.client.admin.PulsarAdmin;
import org.apache.pulsar.client.admin.PulsarAdminException;
import org.apache.pulsar.common.naming.TopicDomain;
import org.apache.pulsar.common.policies.data.RetentionPolicies;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The topics of a namespace and what each is (orch.md decision 189): persistent and non-persistent, each
 * partitioned topic followed by its partitions, with the compaction threshold, retention and TTL that apply. The
 * policies are asked for all topics at once and waited for at most {@link #POLICIES_WAIT_SECONDS}; what Pulsar did
 * not answer is left {@code null}. A partition shows its partitioned topic's policies.
 */
@Service
public class TopicCatalog {

    /** How long the policies of a namespace's topics are waited for. */
    static final long POLICIES_WAIT_SECONDS = 5;

    private static final Logger LOG = LoggerFactory.getLogger(TopicCatalog.class);
    private static final Pattern PARTITION = Pattern.compile("^(.*)-partition-(\\d+)$");
    private static final String NON_PERSISTENT = "non-persistent://";
    /** Asks for the policies the admin API only offers as a blocking call. */
    private static final Executor ASKER = Executors.newVirtualThreadPerTaskExecutor();

    private final PulsarAdmin admin;

    /**
     * Creates the catalog.
     *
     * @param admin Pulsar admin client
     */
    public TopicCatalog(PulsarAdmin admin) {
        this.admin = admin;
    }

    /**
     * Lists a namespace's topics, persistent and non-persistent, each partitioned topic followed by its partitions.
     *
     * @param tenant tenant name
     * @param namespace namespace name
     * @return the topics, by name (a persistent one before a non-persistent one of the same name)
     * @throws PulsarAdminException if the topics cannot be listed
     */
    public List<TopicInfo> list(String tenant, String namespace) throws PulsarAdminException {
        String ns = tenant + "/" + namespace;
        List<String> listed = allTopics(admin, ns);
        List<String> partitioned = orEmpty(partitionedOf(ns));
        Map<String, Pending> top = new LinkedHashMap<>();
        partitioned.forEach(full -> top.put(full, new Pending(full, partitionsOf(full))));
        Map<String, List<String>> partitionsByParent = new LinkedHashMap<>();
        for (String full : listed) {
            String parent = parentOf(full);
            if (parent != null && top.containsKey(parent)) {
                partitionsByParent.computeIfAbsent(parent, p -> new ArrayList<>()).add(full);
            } else {
                top.putIfAbsent(full, new Pending(full, 0));
            }
        }
        top.values().forEach(Pending::ask);
        waitFor(top.values());
        List<Pending> sorted = top.values().stream()
                .sorted(Comparator.comparing((Pending p) -> localName(p.full))
                        .thenComparing(p -> !isPersistent(p.full)))
                .toList();
        List<TopicInfo> result = new ArrayList<>();
        for (Pending pending : sorted) {
            TopicInfo info = pending.info();
            result.add(info);
            partitionsByParent.getOrDefault(pending.full, List.of()).stream()
                    .sorted(Comparator.comparingInt(TopicCatalog::partitionIndex))
                    .forEach(full -> result.add(TopicInfo.partition(localName(full), info)));
        }
        return result;
    }

    /**
     * Lists every topic of a namespace, persistent and non-persistent, partitions included, by full name.
     *
     * @param admin Pulsar admin client
     * @param ns {@code tenant/namespace}
     * @return the full names, each once
     * @throws PulsarAdminException if the topics cannot be listed
     */
    public static List<String> allTopics(PulsarAdmin admin, String ns) throws PulsarAdminException {
        Set<String> all = new LinkedHashSet<>(orEmpty(admin.topics().getList(ns)));
        try {
            all.addAll(orEmpty(admin.topics().getList(ns, TopicDomain.non_persistent)));
        } catch (PulsarAdminException | RuntimeException e) {
            LOG.debug("Non-persistent topics of {} not read: {}", ns, e.getMessage());
        }
        return new ArrayList<>(all);
    }

    /**
     * Tells whether a full topic name is persistent.
     *
     * @param full e.g. {@code non-persistent://tenant/ns/topic}
     * @return {@code false} for a {@code non-persistent://} name
     */
    public static boolean isPersistent(String full) {
        return !full.startsWith(NON_PERSISTENT);
    }

    /**
     * Returns the local name of a full topic name.
     *
     * @param full e.g. {@code persistent://tenant/ns/topic}
     * @return e.g. {@code topic}
     */
    public static String localName(String full) {
        return full.substring(full.lastIndexOf('/') + 1);
    }

    private List<String> partitionedOf(String ns) {
        try {
            return admin.topics().getPartitionedTopicList(ns);
        } catch (PulsarAdminException | RuntimeException e) {
            LOG.debug("Partitioned topics of {} not read: {}", ns, e.getMessage());
            return List.of();
        }
    }

    private int partitionsOf(String full) {
        try {
            return admin.topics().getPartitionedTopicMetadata(full).partitions;
        } catch (PulsarAdminException | RuntimeException e) {
            LOG.debug("Partitions of {} not read: {}", full, e.getMessage());
            return 0;
        }
    }

    /** The full name of the partitioned topic a partition belongs to; {@code null} if it is not a partition. */
    static String parentOf(String full) {
        Matcher m = PARTITION.matcher(full);
        return m.matches() ? m.group(1) : null;
    }

    private static int partitionIndex(String full) {
        Matcher m = PARTITION.matcher(full);
        return m.matches() ? Integer.parseInt(m.group(2)) : 0;
    }

    private static void waitFor(Iterable<Pending> pendings) {
        List<CompletableFuture<?>> all = new ArrayList<>();
        pendings.forEach(p -> all.addAll(List.of(p.compaction, p.retention, p.ttl)));
        try {
            CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).get(POLICIES_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            LOG.debug("Topic policies not all read: {}", e.getMessage());
        }
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    /** One topic whose policies are being asked for. */
    private final class Pending {
        private final String full;
        private final int partitions;
        private CompletableFuture<Long> compaction = CompletableFuture.completedFuture(null);
        private CompletableFuture<RetentionPolicies> retention = CompletableFuture.completedFuture(null);
        private CompletableFuture<Integer> ttl = CompletableFuture.completedFuture(null);

        Pending(String full, int partitions) {
            this.full = full;
            this.partitions = partitions;
        }

        void ask() {
            try {
                compaction = quiet(admin.topicPolicies().getCompactionThresholdAsync(full, true));
                retention = quiet(admin.topicPolicies().getRetentionAsync(full, true));
                ttl = quiet(CompletableFuture.supplyAsync(this::messageTtl, ASKER)); // the admin API has no async one
            } catch (RuntimeException e) {
                LOG.debug("Policies of {} not asked for: {}", full, e.getMessage());
            }
        }

        private Integer messageTtl() {
            try {
                return admin.topicPolicies().getMessageTTL(full, true);
            } catch (PulsarAdminException e) {
                throw new CompletionException(e);
            }
        }

        TopicInfo info() {
            RetentionPolicies kept = retention.getNow(null);
            return new TopicInfo(localName(full), isPersistent(full), partitions, null, compaction.getNow(null),
                    kept == null ? null : kept.getRetentionTimeInMinutes(),
                    kept == null ? null : kept.getRetentionSizeInMB(), ttl.getNow(null));
        }

        private <T> CompletableFuture<T> quiet(CompletableFuture<T> asked) {
            if (asked == null) {
                return CompletableFuture.completedFuture(null);
            }
            return asked.exceptionally(error -> {
                LOG.debug("A policy of {} not read: {}", full, error.getMessage());
                return null;
            });
        }
    }
}
