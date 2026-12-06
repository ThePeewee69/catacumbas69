package com.catacumbas69.catasonarr.tasks;

import com.catacumbas69.catasonarr.service.BadRequestException;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Recyclarr's server API, in its own app (orch.md decision 153): when its next sync is, and a sync now. Optional:
 * without {@code CATASONARR_RECYCLARR_URL} and {@code CATASONARR_RECYCLARR_API_KEY} (a copy of Recyclarr's key,
 * written by recyclarr-secret.sh) System → Tasks leaves Recyclarr out.
 */
@Service
public class RecyclarrClient {

    /**
     * Recyclarr's schedule.
     *
     * @param enabled whether it syncs on its own
     * @param cron its cron
     * @param timeZone its time zone
     * @param previous its last scheduled sync, or {@code null}
     * @param next its next one, or {@code null}
     */
    public record Schedule(boolean enabled, String cron, String timeZone, Instant previous, Instant next) {
    }

    private final RestClient http;
    private final boolean configured;

    /**
     * Creates the client.
     *
     * @param builder Spring Boot's builder
     * @param url Recyclarr's address, e.g. {@code http://recyclarr.media.svc.cluster.local:7982}; empty for none
     * @param apiKey its server API key; empty for none
     */
    public RecyclarrClient(RestClient.Builder builder, @Value("${catasonarr.recyclarr.url:}") String url,
                           @Value("${catasonarr.recyclarr.api-key:}") String apiKey) {
        this.configured = StringUtils.hasText(url) && StringUtils.hasText(apiKey);
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = builder.clone().requestFactory(factory)
                .baseUrl(configured ? url.replaceAll("/+$", "") : "http://localhost")
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + (configured ? apiKey.strip() : ""))
                .build();
    }

    /**
     * Whether Recyclarr's address and key are set.
     *
     * @return {@code true} when they are
     */
    public boolean configured() {
        return configured;
    }

    /**
     * Its schedule.
     *
     * @return the schedule, or {@code null} when it is not set or does not answer
     */
    public Schedule schedule() {
        if (!configured) {
            return null;
        }
        try {
            JsonNode s = http.get().uri("/api/v1/sync/schedule").retrieve().body(JsonNode.class);
            if (s == null) {
                return null;
            }
            return new Schedule(s.path("enabled").asBoolean(), s.path("cron").asText(null),
                    s.path("timeZone").asText(null), instant(s.path("previousOccurrence")),
                    instant(s.path("nextOccurrence")));
        } catch (RuntimeException e) {
            return null; // not answering, or an answer not understood
        }
    }

    /**
     * A sync now, of every instance.
     *
     * @return the job's id
     * @throws BadRequestException when Recyclarr is not set or refuses
     */
    public String syncNow() {
        if (!configured) {
            throw new BadRequestException(null, "Recyclarr's address and API key are not set");
        }
        try {
            JsonNode job = http.post().uri("/api/v1/sync/jobs").body(Map.of()).retrieve().body(JsonNode.class);
            return job == null ? null : job.path("id").asText(null);
        } catch (RestClientException e) {
            throw new BadRequestException(null, "Recyclarr did not start a sync: " + e.getMessage());
        }
    }

    private static Instant instant(JsonNode n) {
        return n == null || n.isMissingNode() || n.isNull() ? null
                : OffsetDateTime.parse(n.asText()).toInstant();
    }
}
