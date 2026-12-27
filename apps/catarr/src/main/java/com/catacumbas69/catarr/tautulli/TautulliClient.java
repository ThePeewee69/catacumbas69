package com.catacumbas69.catarr.tautulli;

import com.catacumbas69.catarr.model.Viewing;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Tautulli's API v2 (orch.md decision 217). The key goes in the body of a POST and in the {@code X-Api-Key} header
 * (Tautulli 2.18 and later), never in the address, which the traces keep; redirects are not followed, so it goes
 * nowhere else.
 */
@Component
public class TautulliClient {

    private static final Duration CONNECT = Duration.ofSeconds(5);
    private static final Duration READ = Duration.ofSeconds(60);

    private final ObjectMapper json;
    private final String mediaType;
    private final HttpClient http;

    /**
     * A page of Tautulli's history, newest first.
     *
     * @param rows how many it has, watched to the end or not
     * @param oldest when its last one was started, or {@code null} without rows
     * @param viewings those watched to the end
     */
    public record Page(int rows, Instant oldest, List<Viewing> viewings) {
    }

    /**
     * Creates the client.
     *
     * @param json JSON
     * @param mediaType what is read: {@code episode} or {@code movie}
     */
    public TautulliClient(ObjectMapper json, @Value("${catarr.tautulli.media-type:episode}") String mediaType) {
        this.json = json;
        this.mediaType = mediaType;
        this.http = HttpClient.newBuilder().connectTimeout(CONNECT).followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1).build();
    }

    /**
     * Checks that Tautulli answers to the key.
     *
     * @param url its address
     * @param apiKey its key
     * @throws TautulliException if it does not
     */
    public void check(String url, String apiKey) {
        call(url, apiKey, "get_server_info", Map.of());
    }

    /**
     * Reads a page of the history: each viewing once, however many times it was stopped and gone on with, and what is
     * playing now left out.
     *
     * @param url its address
     * @param apiKey its key
     * @param start the first row, from 0
     * @param length how many rows
     * @return the page
     * @throws TautulliException if Tautulli does not answer well
     */
    public Page history(String url, String apiKey, int start, int length) {
        Map<String, String> asked = new LinkedHashMap<>();
        asked.put("grouping", "1");
        asked.put("include_activity", "0");
        asked.put("media_type", mediaType);
        asked.put("order_column", "date");
        asked.put("order_dir", "desc");
        asked.put("start", String.valueOf(start));
        asked.put("length", String.valueOf(length));
        JsonNode rows = call(url, apiKey, "get_history", asked).path("data");
        if (!rows.isArray()) {
            throw new TautulliException("Tautulli answered without its history", false);
        }
        List<Viewing> viewings = new ArrayList<>();
        Instant oldest = null;
        for (JsonNode row : rows) {
            Instant date = Instant.ofEpochSecond(row.path("date").asLong());
            oldest = oldest == null || date.isBefore(oldest) ? date : oldest;
            if (row.path("watched_status").asDouble() >= 1 && row.path("live").asInt() == 0
                    && row.path("reference_id").asLong() > 0) {
                viewings.add(viewing(row, date));
            }
        }
        return new Page(rows.size(), oldest, viewings);
    }

    private static Viewing viewing(JsonNode row, Instant date) {
        String person = row.path("friendly_name").asText("");
        long seconds = Math.max(0, row.path("play_duration").asLong(row.path("duration").asLong()));
        boolean film = row.path("grandparent_title").asText("").isBlank();
        return new Viewing(row.path("reference_id").asLong(), row.path("user_id").asLong(),
                person.isBlank() ? row.path("user").asText("?") : person,
                row.path(film ? "title" : "grandparent_title").asText(""), row.path("parent_media_index").asInt(),
                row.path("media_index").asInt(), row.path("title").asText(""), date, seconds);
    }

    /** Asks Tautulli; the key is in no error. */
    private JsonNode call(String url, String apiKey, String command, Map<String, String> asked) {
        Map<String, String> form = new LinkedHashMap<>(asked);
        form.put("cmd", command);
        form.put("apikey", apiKey);
        String body = form.entrySet().stream().map(e -> e.getKey() + "="
                + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
        HttpResponse<String> answer;
        try {
            answer = http.send(HttpRequest.newBuilder(URI.create(url + "/api/v2")).timeout(READ)
                    .header("X-Api-Key", apiKey).header("Accept", "application/json")
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TautulliException("Tautulli: interrupted", false);
        } catch (IOException e) {
            throw new TautulliException(why(URI.create(url), e), false);
        } catch (IllegalArgumentException e) {
            throw new TautulliException("Not an address or a key Tautulli can have", false);
        }
        return data(answer);
    }

    /** Why it did not answer, as whoever typed the address can act on it. */
    private static String why(URI address, IOException e) {
        String host = address.getHost();
        try {
            InetAddress.getByName(host);
        } catch (UnknownHostException unknown) {
            return "No machine named " + host + " is known here" + (host.endsWith(".local")
                    ? ": .local names only work between the computers of the house. Use its IP or a name in the DNS"
                    : ": check the name, or use its IP");
        }
        if (e instanceof HttpTimeoutException) {
            return "Tautulli did not answer in time at " + address.getAuthority() + ": a firewall, or another address?";
        }
        return e instanceof ConnectException ? "Nothing answers at " + address.getAuthority()
                + ": is Tautulli running, and is the port right?"
                : "Tautulli did not answer (" + e.getClass().getSimpleName() + ")";
    }

    private JsonNode data(HttpResponse<String> answer) {
        int status = answer.statusCode();
        if (status >= 300 && status < 400) {
            throw new TautulliException("Tautulli answered from another address: use the one it opens at, with https "
                    + "and its path if it has them", false);
        }
        JsonNode response;
        try {
            response = json.readTree(answer.body()).path("response");
        } catch (IOException e) {
            throw new TautulliException("Not Tautulli's API at this address (HTTP " + status + ")", false);
        }
        if (status == 401) {
            throw new TautulliException("Tautulli refused the key", true);
        }
        if (!"success".equals(response.path("result").asText())) {
            String message = response.path("message").asText("");
            throw new TautulliException(message.isBlank() || "null".equals(message)
                    ? "Tautulli answered HTTP " + status : "Tautulli: " + message, false);
        }
        return response.path("data");
    }
}
