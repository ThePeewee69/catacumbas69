package com.catacumbas69.catapulsar.controller;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.catacumbas69.catapulsar.service.DeadLetterDeliveriesService;
import com.catacumbas69.catapulsar.service.InvalidSettingException;
import com.catacumbas69.catapulsar.service.CataponteEndpoint;
import com.catacumbas69.catapulsar.service.AlertmanagerEndpoint;
import com.catacumbas69.catapulsar.service.GrafanaEndpoint;
import com.catacumbas69.catapulsar.service.CatauditEndpoint;
import com.catacumbas69.catapulsar.service.RefreshIntervalService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(SettingsController.class)
class SettingsControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CataponteEndpoint cataponte;

    @MockitoBean
    private CatauditEndpoint cataudit;

    @MockitoBean
    private AlertmanagerEndpoint alertmanager;

    @MockitoBean
    private GrafanaEndpoint grafana;

    @MockitoBean
    private RefreshIntervalService refresh;

    @MockitoBean
    private DeadLetterDeliveriesService deliveries;


    @Test
    void deadLetters_changesTheDeliveriesForEveryApp() throws Exception {
        when(deliveries.change(eq(5), any())).thenReturn(5);
        when(deliveries.defaultValue()).thenReturn(10);
        when(deliveries.min()).thenReturn(2);
        when(deliveries.max()).thenReturn(100);

        mvc.perform(put("/api/v1/settings/dead-letters").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value").value(5))
                .andExpect(jsonPath("$.defaultValue").value(10))
                .andExpect(jsonPath("$.custom").value(true));
    }

    @BeforeEach
    void ranges() {
        when(refresh.defaultValue()).thenReturn(10);
        when(refresh.min()).thenReturn(2);
        when(refresh.max()).thenReturn(300);
    }

    @Test
    void refreshInterval_returnsValueDefaultAndRange() throws Exception {
        when(refresh.value()).thenReturn(30);

        mvc.perform(get("/api/v1/settings/refresh-interval"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seconds").value(30))
                .andExpect(jsonPath("$.defaultSeconds").value(10))
                .andExpect(jsonPath("$.min").value(2))
                .andExpect(jsonPath("$.max").value(300))
                .andExpect(jsonPath("$.custom").value(true));
    }

    @Test
    void changeRefreshInterval_storesWithClientAddress() throws Exception {
        when(refresh.change(eq(30), any())).thenReturn(30);

        mvc.perform(put("/api/v1/settings/refresh-interval").header("X-Forwarded-For", "10.0.0.9")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"seconds\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seconds").value(30));

        verify(refresh).change(30, "10.0.0.9");
    }

    @Test
    void changeRefreshInterval_storesWithTheSignedInUser_notTheAddress() throws Exception {
        when(refresh.change(eq(30), any())).thenReturn(30);

        mvc.perform(put("/api/v1/settings/refresh-interval").header("X-Forwarded-For", "10.0.0.9")
                        .header("X-Catacumbas69-User", "someone-else").principal(() -> "peewee69")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"seconds\":30}"))
                .andExpect(status().isOk());

        verify(refresh).change(30, "peewee69");
    }

    @Test
    void changeRefreshInterval_withoutLogin_neverTrustsAUserHeaderFromTheBrowser() throws Exception {
        when(refresh.change(eq(30), any())).thenReturn(30);

        mvc.perform(put("/api/v1/settings/refresh-interval").header("X-Forwarded-For", "10.0.0.9")
                        .header("X-Catacumbas69-User", "someone-else")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"seconds\":30}"))
                .andExpect(status().isOk());

        verify(refresh).change(30, "10.0.0.9");
    }

    @Test
    void changeRefreshInterval_returns400_withoutSeconds() throws Exception {
        mvc.perform(put("/api/v1/settings/refresh-interval")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("seconds")));
        verify(refresh, never()).change(anyInt(), any());
    }

    @Test
    void resetRefreshInterval_goesBackToDefault() throws Exception {
        when(refresh.reset(any())).thenReturn(10);

        mvc.perform(delete("/api/v1/settings/refresh-interval"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.custom").value(false));
    }

    @BeforeEach
    void currentUrl() {
        when(cataponte.url()).thenReturn("http://localhost:8082");
        when(cataponte.defaultUrl()).thenReturn("http://cataponte:8082");
        when(cataponte.isCustom()).thenReturn(true);
    }

    @Test
    void get_returnsCurrentAndDefault() throws Exception {
        mvc.perform(get("/api/v1/settings/cataponte"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("http://localhost:8082"))
                .andExpect(jsonPath("$.defaultUrl").value("http://cataponte:8082"))
                .andExpect(jsonPath("$.custom").value(true));
    }

    @Test
    void put_changesTheUrl_withClientAddress() throws Exception {
        mvc.perform(put("/api/v1/settings/cataponte").header("X-Forwarded-For", "10.0.0.9")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"http://localhost:8082\"}"))
                .andExpect(status().isOk());

        verify(cataponte).change("http://localhost:8082", "10.0.0.9");
    }

    @Test
    void put_returns400_forBlankUrl() throws Exception {
        mvc.perform(put("/api/v1/settings/cataponte")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("url")));
        verify(cataponte, never()).change(any(), any());
    }

    @Test
    void put_returns400_whenTheUrlIsRejected() throws Exception {
        when(cataponte.change(eq("ftp://x"), any())).thenThrow(
                new InvalidSettingException("url", "must start with http:// or https://"));

        mvc.perform(put("/api/v1/settings/cataponte")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"ftp://x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("url"));
    }

    @Test
    void put_returns503_whenMongoIsDown() throws Exception {
        when(cataponte.change(any(), any())).thenThrow(new DataAccessResourceFailureException("down"));

        mvc.perform(put("/api/v1/settings/cataponte")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"http://x:1\"}"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void delete_resetsToDefault() throws Exception {
        mvc.perform(delete("/api/v1/settings/cataponte"))
                .andExpect(status().isOk());

        verify(cataponte).reset(any());
    }

    @Test
    void cataudit_getChangeAndReset() throws Exception {
        when(cataudit.url()).thenReturn("http://localhost:8084");
        when(cataudit.defaultUrl()).thenReturn("http://cataudit:8084");
        when(cataudit.isCustom()).thenReturn(true);

        mvc.perform(get("/api/v1/settings/cataudit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("http://localhost:8084"))
                .andExpect(jsonPath("$.defaultUrl").value("http://cataudit:8084"));
        mvc.perform(put("/api/v1/settings/cataudit").header("X-Forwarded-For", "10.0.0.9")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"http://localhost:8084\"}"))
                .andExpect(status().isOk());
        verify(cataudit).change("http://localhost:8084", "10.0.0.9");
        mvc.perform(delete("/api/v1/settings/cataudit")).andExpect(status().isOk());
        verify(cataudit).reset(any());
    }

    @Test
    void alertmanager_getChangeAndReset() throws Exception {
        when(alertmanager.url()).thenReturn("http://localhost:9093");
        when(alertmanager.defaultUrl()).thenReturn("http://alertmanager:9093");
        when(alertmanager.isCustom()).thenReturn(true);

        mvc.perform(get("/api/v1/settings/alertmanager"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("http://localhost:9093"))
                .andExpect(jsonPath("$.defaultUrl").value("http://alertmanager:9093"));
        mvc.perform(put("/api/v1/settings/alertmanager").header("X-Forwarded-For", "10.0.0.9")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"http://localhost:9093\"}"))
                .andExpect(status().isOk());
        verify(alertmanager).change("http://localhost:9093", "10.0.0.9");
        mvc.perform(delete("/api/v1/settings/alertmanager")).andExpect(status().isOk());
        verify(alertmanager).reset(any());
    }

    @Test
    void grafana_getChangeAndReset() throws Exception {
        when(grafana.url()).thenReturn("https://grafana.example.com");
        when(grafana.defaultUrl()).thenReturn("https://grafana.microshift.catacumbas69.com");
        when(grafana.isCustom()).thenReturn(true);

        mvc.perform(get("/api/v1/settings/grafana"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("https://grafana.example.com"));
        mvc.perform(put("/api/v1/settings/grafana").header("X-Forwarded-For", "10.0.0.9")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://grafana.example.com\"}"))
                .andExpect(status().isOk());
        verify(grafana).change("https://grafana.example.com", "10.0.0.9");
        mvc.perform(delete("/api/v1/settings/grafana")).andExpect(status().isOk());
        verify(grafana).reset(any());
    }
}
