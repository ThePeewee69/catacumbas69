package com.catacumbas69.catarr.service;

import com.catacumbas69.catarr.config.CatarrApp;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/**
 * Everything the application did (orch.md decision 213), read from Cataudit, which keeps every event for good: the
 * page's calls are passed on, always for this application only. Nothing is kept here.
 */
@Service
public class ChangesService {

    /** The filters passed on; {@code app} is always this one. */
    static final Set<String> FILTERS = Set.of("kind", "without", "text", "seriesId", "who", "trackingId", "from", "to",
            "page", "size", "olderThan", "newerThan", "count", "tz");

    private static final Logger LOG = LoggerFactory.getLogger(ChangesService.class);
    private static final String AUDIT = "/api/v1/audit";
    private static final Duration CONNECT = Duration.ofSeconds(3);
    private static final Duration READ = Duration.ofSeconds(20);

    private final RestClient cataudit;
    private final String url;
    private final String app;

    /**
     * Creates the service.
     *
     * @param url Cataudit's address
     * @param app the application, whose changes are read
     */
    public ChangesService(@Value("${catarr.cataudit.url:http://cataudit:8084}") String url, CatarrApp app) {
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(CONNECT);
        requests.setReadTimeout(READ);
        this.cataudit = RestClient.builder().requestFactory(requests).build();
        this.url = url;
        this.app = app.id();
    }

    /**
     * Searches the application's changes, newest first.
     *
     * @param filters the page's filters; those not in {@link #FILTERS} are left out
     * @return Cataudit's page: {@code items}, {@code page}, {@code size} and {@code total}, as JSON
     * @throws ResponseStatusException {@code 424} when Cataudit does not answer or refuses
     */
    public ResponseEntity<byte[]> search(MultiValueMap<String, String> filters) {
        return get(uri(AUDIT, filters));
    }

    /**
     * Counts the application's changes by kind and by day (orch.md decision 218).
     *
     * @param filters the page's filters, and {@code tz}, whose days
     * @return Cataudit's counts: {@code total}, {@code kinds} and {@code days}, as JSON
     * @throws ResponseStatusException {@code 424} when Cataudit does not answer or refuses
     */
    public ResponseEntity<byte[]> summary(MultiValueMap<String, String> filters) {
        return get(uri(AUDIT + "/summary", filters));
    }

    private URI uri(String path, MultiValueMap<String, String> filters) {
        UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(url).path(path).queryParam("app", app);
        filters.forEach((name, values) -> {
            if (FILTERS.contains(name)) {
                values.forEach(value -> uri.queryParam(name, UriUtils.encode(value, StandardCharsets.UTF_8)));
            }
        });
        return uri.build(true).toUri();
    }

    /**
     * The kinds of change the application has made, for the filter.
     *
     * @return a JSON list of {@code <entity>.<action>}
     * @throws ResponseStatusException {@code 424} when Cataudit does not answer or refuses
     */
    public ResponseEntity<byte[]> kinds() {
        return get(UriComponentsBuilder.fromUriString(url).path(AUDIT + "/kinds").queryParam("app", app).build(true)
                .toUri());
    }

    /** Not a 5xx: the page would say that this application is the one not answering. */
    private ResponseEntity<byte[]> get(URI uri) {
        ResponseEntity<byte[]> answer;
        try {
            answer = cataudit.get().uri(uri)
                    .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON)
                    .exchange((request, response) -> ResponseEntity.status(response.getStatusCode())
                            .contentType(MediaType.APPLICATION_JSON).body(response.getBody().readAllBytes()));
        } catch (ResourceAccessException e) {
            LOG.warn("Cataudit unavailable: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.FAILED_DEPENDENCY,
                    "Cataudit, which keeps the history of changes, does not answer", e);
        }
        if (!answer.getStatusCode().is2xxSuccessful()) {
            LOG.warn("Cataudit refused {}: {}", uri.getPath(), answer.getStatusCode());
            throw new ResponseStatusException(HttpStatus.FAILED_DEPENDENCY,
                    "Cataudit, which keeps the history of changes, answered " + answer.getStatusCode().value());
        }
        return answer;
    }
}
