package com.catacumbas69.catapulsar.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.catacumbas69.catapulsar.dto.OverviewResponse;
import com.catacumbas69.catapulsar.service.OverviewService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Decision 154: the overviews, the state now. */
@WebMvcTest(OverviewController.class)
class OverviewControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private OverviewService overview;

    @Test
    void cluster_tenant_andNamespace() throws Exception {
        when(overview.cluster()).thenReturn(empty("cluster"));
        when(overview.tenant("home")).thenReturn(empty("tenant"));
        when(overview.namespace("home", "media")).thenReturn(empty("namespace"));

        mvc.perform(get("/api/v1/overview")).andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("cluster"));
        mvc.perform(get("/api/v1/overview/home")).andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("tenant"));
        mvc.perform(get("/api/v1/overview/home/media")).andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("namespace"));
    }

    @Test
    void rejectsInvalidNames() throws Exception {
        mvc.perform(get("/api/v1/overview/bad name")).andExpect(status().isBadRequest());
        verify(overview, never()).tenant(any());
    }

    private static OverviewResponse empty(String scope) {
        OverviewResponse.Row none = new OverviewResponse.Row(null,
                new OverviewResponse.Current(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), List.of(), List.of());
        return new OverviewResponse(scope, null, null, Instant.EPOCH, List.of(), none, List.of());
    }
}
