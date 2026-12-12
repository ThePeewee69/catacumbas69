package com.catacumbas69.catasonarr.media;

import com.catacumbas69.catarr.media.PlexAuthService;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.model.Settings;
import com.catacumbas69.catasonarr.service.CatasonarrActor;
import com.catacumbas69.catasonarr.service.SettingsService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Tells Plex Media Server about imported episodes (orch.md decision 122), as Sonarr's Plex connection: the TV
 * libraries whose folder holds the series are scanned for that folder only, or whole when none does. The address is
 * in Settings; the token comes from signing in to Plex on the page ({@link PlexAuthService}, decision 126). Each
 * request is told as {@code plex.scanRequested}, in the flow of the import that asked for it (decision 138).
 */
@Component
public class PlexNotifier {

    private static final Logger LOG = LoggerFactory.getLogger(PlexNotifier.class);

    private final SettingsService settings;
    private final PlexAuthService auth;
    private final CatarrEvents events;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json = new ObjectMapper();

    /**
     * Creates the notifier.
     *
     * @param settings where Plex is
     * @param auth Plex's token
     * @param events events
     */
    public PlexNotifier(SettingsService settings, PlexAuthService auth, CatarrEvents events) {
        this.settings = settings;
        this.auth = auth;
        this.events = events;
    }

    /**
     * Whether Plex has a token (the page says so; the token itself is never shown).
     *
     * @return whether Catasonarr is signed in to Plex
     */
    public boolean hasToken() {
        return auth.hasToken();
    }

    /**
     * Asks Plex, in the background, to scan a series' folder, and tells it as {@code plex.scanRequested} (with
     * {@code outcome} {@code requested} or {@code failed}) in the current flow.
     *
     * @param series the series
     * @param subject the event's subject, e.g. {@code Animal Control S05E09}
     */
    public void seriesUpdated(Series series, String subject) {
        pathsUpdated(series, subject, List.of(series.path()));
    }

    /**
     * Asks Plex to scan several of a series' paths, e.g. its folder before and after a rename (decision 147), so it
     * sees the old one gone and the new one there; told as one {@code plex.scanRequested}.
     *
     * @param series the series
     * @param subject the event's subject
     * @param paths the paths, each scanned
     */
    public void pathsUpdated(Series series, String subject, List<String> paths) {
        Settings s = settings.get();
        if (!s.plexEnabled() || s.plexUrl().isBlank() || !auth.hasToken()) {
            return;
        }
        // The background thread has no flow of its own: it keeps the import's
        String flow = Flow.current();
        Thread.ofVirtual().name("plex-update").start(() -> Flow.run(flow, () -> {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("seriesId", series.id());
            try {
                for (String path : paths) {
                    details.putAll(update(s, path));
                }
                details.put("outcome", "requested");
            } catch (IOException | RuntimeException e) {
                LOG.warn("Unable to tell Plex about {}: {}", series.title(), e.getMessage());
                details.put("outcome", "failed");
                details.put("message", String.valueOf(e.getMessage()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            events.action("plex", "scanRequested", subject, CatasonarrActor.SELF, details);
        }));
    }

    /**
     * Checks that Plex answers with the token.
     *
     * @param url Plex's address, e.g. {@code http://plex:32400}
     * @return the TV libraries' names
     */
    public List<String> test(String url) {
        if (!auth.hasToken()) {
            throw new BadRequestException("plexUrl", "Not signed in to Plex yet: use Authenticate with Plex.tv");
        }
        try {
            List<String> names = new ArrayList<>();
            for (JsonNode d : sections(url)) {
                if ("show".equals(d.path("type").asText())) {
                    names.add(d.path("title").asText());
                }
            }
            return names;
        } catch (IOException | RuntimeException e) {
            throw new BadRequestException("plexUrl", "Unable to reach Plex: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadRequestException("plexUrl", "Interrupted");
        }
    }

    /** Asks for the scans; returns what was asked: {@code path} and the libraries' keys ({@code sections}). */
    private Map<String, Object> update(Settings s, String seriesPath) throws IOException, InterruptedException {
        String path = seriesPath;
        if (!s.plexMapFrom().isBlank() && path.startsWith(s.plexMapFrom())) {
            path = s.plexMapTo() + path.substring(s.plexMapFrom().length());
        }
        List<String> shows = new ArrayList<>();
        List<String> holding = new ArrayList<>();
        for (JsonNode d : sections(s.plexUrl())) {
            if (!"show".equals(d.path("type").asText())) {
                continue;
            }
            String key = d.path("key").asText();
            shows.add(key);
            for (JsonNode location : d.path("Location")) {
                String root = location.path("path").asText();
                if (!root.isEmpty() && (path + "/").startsWith(root.endsWith("/") ? root : root + "/")) {
                    holding.add(key);
                }
            }
        }
        if (!holding.isEmpty()) {
            for (String key : holding) {
                get(s.plexUrl(), "/library/sections/" + key + "/refresh?path="
                        + URLEncoder.encode(path, StandardCharsets.UTF_8));
            }
            LOG.info("Asked Plex to scan {}", path);
        } else {
            for (String key : shows) {
                get(s.plexUrl(), "/library/sections/" + key + "/refresh");
            }
            LOG.info("Asked Plex to scan its TV libraries {} ({} is in none of them)", shows, path);
        }
        Map<String, Object> asked = new LinkedHashMap<>();
        asked.put("path", path);
        asked.put("sections", holding.isEmpty() ? shows : holding);
        asked.put("wholeLibraries", holding.isEmpty());
        return asked;
    }

    private JsonNode sections(String url) throws IOException, InterruptedException {
        return json.readTree(get(url, "/library/sections")).path("MediaContainer").path("Directory");
    }

    private String get(String url, String path) throws IOException, InterruptedException {
        String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(20))
                .header("Accept", "application/json").header("X-Plex-Token", auth.token())
                .header("X-Plex-Client-Identifier", auth.clientId())
                .header("X-Plex-Product", auth.product()).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 401) {
            throw new IOException("Plex refused the token");
        }
        if (response.statusCode() >= 300) {
            throw new IOException("Plex answered " + response.statusCode());
        }
        return response.body();
    }
}
