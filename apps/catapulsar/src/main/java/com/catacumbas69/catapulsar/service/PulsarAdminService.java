package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catapulsar.dto.TopicInfo;
import java.util.List;
import org.apache.pulsar.client.admin.PulsarAdmin;
import org.apache.pulsar.client.admin.PulsarAdminException;
import org.apache.pulsar.client.api.MessageId;
import org.apache.pulsar.common.policies.data.TopicStats;
import org.springframework.stereotype.Service;

/**
 * Tenants, namespaces, topics, statistics and subscriptions through the Pulsar admin API.
 */
@Service
public class PulsarAdminService {

    private final PulsarAdmin admin;
    private final ProducerCache producers;
    private final TopicCatalog catalog;

    /**
     * Creates the service.
     *
     * @param admin Pulsar admin client
     * @param producers producer cache, cleared for deleted topics
     * @param catalog what each topic of a namespace is
     */
    public PulsarAdminService(PulsarAdmin admin, ProducerCache producers, TopicCatalog catalog) {
        this.admin = admin;
        this.producers = producers;
        this.catalog = catalog;
    }

    /**
     * Lists tenants.
     *
     * @return tenant names
     * @throws PulsarAdminException if Pulsar rejects the request
     */
    public List<String> listTenants() throws PulsarAdminException {
        return admin.tenants().getTenants();
    }

    /**
     * Lists the namespaces of a tenant.
     *
     * @param tenant tenant name
     * @return namespace names without the tenant prefix
     * @throws PulsarAdminException if Pulsar rejects the request
     */
    public List<String> listNamespaces(String tenant) throws PulsarAdminException {
        return admin.namespaces().getNamespaces(tenant).stream()
                .map(PulsarAdminService::lastSegment)
                .toList();
    }

    /**
     * Lists the topics of a namespace, persistent and non-persistent, and what each is (orch.md decision 189).
     *
     * @param tenant tenant name
     * @param namespace namespace name
     * @return the topics, each partitioned topic followed by its partitions
     * @throws PulsarAdminException if Pulsar rejects the request
     */
    public List<TopicInfo> listTopics(String tenant, String namespace) throws PulsarAdminException {
        return catalog.list(tenant, namespace);
    }

    /**
     * Lists the persistent topics of a namespace, partitions included, without asking what each is.
     *
     * @param tenant tenant name
     * @param namespace namespace name
     * @return local names, e.g. {@code orders} or {@code orders-partition-0}
     * @throws PulsarAdminException if Pulsar rejects the request
     */
    public List<String> listPersistentTopicNames(String tenant, String namespace) throws PulsarAdminException {
        return TopicCatalog.allTopics(admin, tenant + "/" + namespace).stream()
                .filter(TopicCatalog::isPersistent)
                .map(PulsarAdminService::lastSegment)
                .toList();
    }

    /**
     * Creates a topic, partitioned or not (orch.md decision 189).
     *
     * @param topic fully-qualified topic, persistent or not
     * @param partitions its number of partitions; {@code 0} for a topic without partitions
     * @throws PartitionedTopicExistsException if a partitioned topic with that name exists (it is not listed
     *         while its partitions do not exist, so the plain "already exists" would be puzzling)
     * @throws PulsarAdminException if Pulsar rejects the request (e.g. it already exists)
     */
    public void createTopic(String topic, int partitions) throws PulsarAdminException {
        if (partitions > 0) {
            admin.topics().createPartitionedTopic(topic, partitions);
            return;
        }
        createTopic(topic);
    }

    /**
     * Creates a non-partitioned topic.
     *
     * @param topic fully-qualified topic
     * @throws PartitionedTopicExistsException if a partitioned topic with that name exists (it is not listed
     *         while its partitions do not exist, so the plain "already exists" would be puzzling)
     * @throws PulsarAdminException if Pulsar rejects the request (e.g. it already exists)
     */
    public void createTopic(String topic) throws PulsarAdminException {
        try {
            admin.topics().createNonPartitionedTopic(topic);
        } catch (PulsarAdminException.ConflictException e) {
            int partitions = partitionsOf(topic);
            if (partitions > 0) {
                throw new PartitionedTopicExistsException(topic, partitions);
            }
            throw e;
        }
    }

    private int partitionsOf(String topic) {
        try {
            return admin.topics().getPartitionedTopicMetadata(topic).partitions;
        } catch (PulsarAdminException | RuntimeException e) {
            return 0;
        }
    }

    /**
     * Deletes a topic, even if it has producers or subscriptions; a partitioned topic with all its partitions.
     *
     * @param topic fully-qualified topic
     * @throws PulsarAdminException if Pulsar rejects the request
     */
    public void deleteTopic(String topic) throws PulsarAdminException {
        producers.remove(topic);
        if (partitionsOf(topic) > 0) {
            admin.topics().deletePartitionedTopic(topic, true);
            return;
        }
        admin.topics().delete(topic, true);
    }

    /**
     * Returns topic statistics; of a partitioned topic, summed over its partitions (orch.md decision 189).
     *
     * @param topic fully-qualified topic
     * @return the statistics
     * @throws PulsarAdminException if Pulsar rejects the request
     */
    public TopicStats getTopicStats(String topic) throws PulsarAdminException {
        if (partitionsOf(topic) > 0) {
            return admin.topics().getPartitionedStats(topic, false, false, true, false);
        }
        // the backlog size of each subscription is only computed when asked for; otherwise Pulsar returns -1
        return admin.topics().getStats(topic, false, true, false);
    }

    /**
     * Lists the subscriptions of a topic.
     *
     * @param topic fully-qualified topic
     * @return subscription names
     * @throws PulsarAdminException if Pulsar rejects the request
     */
    public List<String> listSubscriptions(String topic) throws PulsarAdminException {
        return admin.topics().getSubscriptions(topic);
    }

    /**
     * Creates a subscription positioned at the earliest message.
     *
     * @param topic fully-qualified topic
     * @param subscription subscription name
     * @throws PulsarAdminException if Pulsar rejects the request
     */
    public void createSubscription(String topic, String subscription) throws PulsarAdminException {
        admin.topics().createSubscription(topic, subscription, MessageId.earliest);
    }

    /**
     * Deletes a subscription.
     *
     * @param topic fully-qualified topic
     * @param subscription subscription name
     * @throws PulsarAdminException if Pulsar rejects the request
     */
    public void deleteSubscription(String topic, String subscription) throws PulsarAdminException {
        admin.topics().deleteSubscription(topic, subscription);
    }

    /**
     * Builds the fully-qualified name of a persistent topic.
     *
     * @param tenant tenant name
     * @param namespace namespace name
     * @param topic topic name
     * @return {@code persistent://tenant/namespace/topic}
     */
    public static String persistentTopic(String tenant, String namespace, String topic) {
        return topicName(true, tenant, namespace, topic);
    }

    /**
     * Builds the fully-qualified name of a topic, persistent or not.
     *
     * @param persistent {@code false} for a non-persistent topic
     * @param tenant tenant name
     * @param namespace namespace name
     * @param topic topic name
     * @return {@code persistent://tenant/namespace/topic} or {@code non-persistent://tenant/namespace/topic}
     */
    public static String topicName(boolean persistent, String tenant, String namespace, String topic) {
        return (persistent ? "persistent://" : "non-persistent://") + tenant + "/" + namespace + "/" + topic;
    }

    private static String lastSegment(String name) {
        return name.substring(name.lastIndexOf('/') + 1);
    }
}
