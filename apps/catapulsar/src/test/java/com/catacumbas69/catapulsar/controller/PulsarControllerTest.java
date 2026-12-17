package com.catacumbas69.catapulsar.controller;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.catacumbas69.catapulsar.dto.MessageDTO;
import com.catacumbas69.catapulsar.dto.TopicInfo;
import com.catacumbas69.catapulsar.service.AuditAction;
import com.catacumbas69.catapulsar.service.AuditService;
import com.catacumbas69.catapulsar.service.MessageService;
import com.catacumbas69.catapulsar.service.PartitionedTopicExistsException;
import com.catacumbas69.catapulsar.service.PulsarAdminService;
import java.util.List;
import java.util.Map;
import org.apache.pulsar.client.admin.PulsarAdminException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PulsarController.class)
class PulsarControllerTest {

    private static final String TOPIC = "persistent://home/media/events";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private PulsarAdminService admin;

    @MockitoBean
    private MessageService messages;

    @MockitoBean
    private AuditService audit;

    @Test
    void tenants_returnsList() throws Exception {
        when(admin.listTenants()).thenReturn(List.of("home", "public"));

        mvc.perform(get("/api/v1/tenants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("home"));
    }

    @Test
    void rejectsInvalidNames_beforeCallingPulsar() throws Exception {
        mvc.perform(get("/api/v1/namespaces/bad name"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[*].field", hasItem("tenant")));
        verify(admin, never()).listNamespaces(any());
    }

    @Test
    void peek_rejectsCountAboveLimit() throws Exception {
        mvc.perform(get("/api/v1/topics/home/media/events/peek/sub").param("count", "500"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("count")));
        verify(messages, never()).peek(any(), any(), anyInt());
    }

    @Test
    void peek_returnsBinaryFlag() throws Exception {
        when(messages.peek(TOPIC, "sub", 10)).thenReturn(List.of(
                new MessageDTO("1:0:-1", "AAE=", null, 0L, Map.of(), true)));

        mvc.perform(get("/api/v1/topics/home/media/events/peek/sub"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].binary").value(true));
    }

    @Test
    void produce_rejectsMissingPayload() throws Exception {
        mvc.perform(post("/api/v1/topics/home/media/events/produce")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"key\":\"k\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("payload")));
    }

    @Test
    void produce_returnsMessageId_andAudits() throws Exception {
        when(messages.produce(TOPIC, "hi", "k", null)).thenReturn("5:1:-1");

        mvc.perform(post("/api/v1/topics/home/media/events/produce")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"payload\":\"hi\",\"key\":\"k\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messageId").value("5:1:-1"));
        verify(audit).recordMessage(any(), eq(AuditAction.PRODUCE), eq(TOPIC), eq("hi"), eq("k"), any());
    }

    @Test
    void skip_returns204() throws Exception {
        mvc.perform(post("/api/v1/topics/home/media/events/subscriptions/sub/skip/3"))
                .andExpect(status().isNoContent());
        verify(messages).skip(TOPIC, "sub", 3);
    }

    @Test
    void clearBacklog_returns204_andAudits() throws Exception {
        mvc.perform(post("/api/v1/topics/home/media/events/subscriptions/sub/clear-backlog"))
                .andExpect(status().isNoContent());
        verify(messages).clearBacklog(TOPIC, "sub");
        verify(audit).record(any(), eq(AuditAction.CLEAR_BACKLOG), eq(TOPIC), eq(Map.of("subscription", "sub")));
    }

    @Test
    void clearBacklog_rejectsInvalidSubscriptionName() throws Exception {
        mvc.perform(post("/api/v1/topics/home/media/events/subscriptions/bad name/clear-backlog"))
                .andExpect(status().isBadRequest());
        verify(messages, never()).clearBacklog(any(), any());
    }

    @Test
    void peek_acceptsPulsarSystemSubscription() throws Exception {
        when(messages.peek(TOPIC, "__compaction", 10)).thenReturn(List.of());

        mvc.perform(get("/api/v1/topics/home/media/events/peek/__compaction"))
                .andExpect(status().isOk());
        verify(messages).peek(TOPIC, "__compaction", 10);
    }

    @Test
    void stats_acceptsPulsarSystemTopic() throws Exception {
        mvc.perform(get("/api/v1/topics/home/media/__change_events/stats"))
                .andExpect(status().isOk());
        verify(admin).getTopicStats("persistent://home/media/__change_events");
    }

    @Test
    void systemSubscription_isNeverChanged() throws Exception {
        String base = "/api/v1/topics/home/media/events/subscriptions/__compaction";

        mvc.perform(post(base + "/clear-backlog"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value(containsString("Pulsar system subscription")));
        mvc.perform(post(base + "/skip/1")).andExpect(status().isBadRequest());
        mvc.perform(delete(base)).andExpect(status().isBadRequest());
        mvc.perform(post(base)).andExpect(status().isBadRequest());

        verify(messages, never()).clearBacklog(any(), any());
        verify(messages, never()).skip(any(), any(), anyLong());
        verify(admin, never()).deleteSubscription(any(), any());
        verify(admin, never()).createSubscription(any(), any());
        verify(audit, never()).record(any(), any(), any(), any());
    }

    @Test
    void rejectsNamesStartingWithOtherPunctuation() throws Exception {
        mvc.perform(get("/api/v1/topics/home/media/events/peek/.hidden"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("must start with a letter, a digit or '_'")));
        verify(messages, never()).peek(any(), any(), anyInt());
    }

    @Test
    void createTopic_explainsAPartitionedTopicWithTheSameName() throws Exception {
        doThrow(new PartitionedTopicExistsException(TOPIC, 1)).when(admin).createTopic(TOPIC, 0);

        mvc.perform(post("/api/v1/topics/home/media/events"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Partitioned topic exists"))
                .andExpect(jsonPath("$.detail").value(containsString("delete-partitioned-topic -f " + TOPIC)));
        verify(audit, never()).record(any(), any(), any(), any());
    }

    @Test
    void topics_sayWhatEachIs() throws Exception {
        // Decision 189: persistent or not, partitions, compaction, retention and TTL
        when(admin.listTopics("home", "media")).thenReturn(List.of(
                new TopicInfo("orders", true, 2, null, 1_048_576L, 10_080, -1L, 0),
                new TopicInfo("orders-partition-0", true, 0, "orders", 1_048_576L, 10_080, -1L, 0),
                new TopicInfo("consumers", false, 0, null, null, null, null, null)));

        mvc.perform(get("/api/v1/topics/home/media"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].partitions").value(2))
                .andExpect(jsonPath("$[0].compacted").value(true))
                .andExpect(jsonPath("$[1].partitionOf").value("orders"))
                .andExpect(jsonPath("$[2].persistent").value(false));
    }

    @Test
    void aNonPersistentTopic_isReadWrittenAndDeleted_underItsOwnPath() throws Exception {
        String topic = "non-persistent://home/media/events";
        when(messages.produce(topic, "hi", null, null)).thenReturn("1:2:-1");

        mvc.perform(get("/api/v1/topics/non-persistent/home/media/events/stats")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/topics/non-persistent/home/media/events/subscriptions"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/topics/non-persistent/home/media/events/produce")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"payload\":\"hi\"}"))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/topics/non-persistent/home/media/events")).andExpect(status().isNoContent());

        verify(admin).getTopicStats(topic);
        verify(admin).listSubscriptions(topic);
        verify(admin).deleteTopic(topic);
        verify(audit).record(any(), eq(AuditAction.DELETE_TOPIC), eq(topic), eq(null));
    }

    @Test
    void aNonPersistentTopic_hasNoBacklogToPeek() throws Exception {
        mvc.perform(get("/api/v1/topics/non-persistent/home/media/events/peek/sub"))
                .andExpect(status().is4xxClientError());
        verify(messages, never()).peek(any(), any(), anyInt());
    }

    @Test
    void createTopic_withPartitions_andAudits() throws Exception {
        mvc.perform(post("/api/v1/topics/non-persistent/home/media/events").param("partitions", "3"))
                .andExpect(status().isCreated());
        verify(admin).createTopic("non-persistent://home/media/events", 3);
        verify(audit).record(any(), eq(AuditAction.CREATE_TOPIC), eq("non-persistent://home/media/events"),
                eq(Map.of("partitions", 3)));
    }

    @Test
    void createTopic_refusesTooManyPartitions() throws Exception {
        mvc.perform(post("/api/v1/topics/home/media/events").param("partitions", "33"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("partitions")));
        verify(admin, never()).createTopic(any(), anyInt());
    }

    @Test
    void mapsPulsarNotFound_to404() throws Exception {
        when(admin.getTopicStats(TOPIC)).thenThrow(mock(PulsarAdminException.NotFoundException.class));

        mvc.perform(get("/api/v1/topics/home/media/events/stats"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void mapsPulsarServerErrors_to502() throws Exception {
        PulsarAdminException failure = mock(PulsarAdminException.class);
        when(failure.getStatusCode()).thenReturn(500);
        when(admin.listTenants()).thenThrow(failure);

        mvc.perform(get("/api/v1/tenants"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.title").value("Pulsar unavailable"));
    }
}
