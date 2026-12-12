package com.catacumbas69.catarr.media;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.model.PlexAuth;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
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
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * Signs Catasonarr in to Plex as Sonarr's "Authenticate with Plex.tv" does (orch.md decision 126): plex.tv gives a
 * PIN, the page opens plex.tv's sign-in with it, and Catasonarr asks plex.tv until the PIN carries a token, which it
 * keeps in MongoDB ({@link PlexAuth}). The token is never shown, logged or put in events.
 */
@Service
public class PlexAuthService {

    /**
     * A PIN to sign in with.
     *
     * @param id its id at plex.tv
     * @param url plex.tv's sign-in page for it
     */
    public record Pin(long id, String url) {
    }

    private final MongoTemplate mongo;
    private final CatarrEvents events;
    private final String plexTv;
    private final CatarrApp app;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json = new ObjectMapper();

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param events events
     * @param plexTv plex.tv's address
     * @param app the application: the product plex.tv shows, and the start of its client id
     */
    public PlexAuthService(MongoTemplate mongo, CatarrEvents events,
                           @Value("${catarr.plex.tv-url:https://plex.tv}") String plexTv, CatarrApp app) {
        this.mongo = mongo;
        this.events = events;
        this.plexTv = plexTv.endsWith("/") ? plexTv.substring(0, plexTv.length() - 1) : plexTv;
        this.app = app;
    }

    /**
     * The product name plex.tv shows in the sign-in and in the account's devices.
     *
     * @return the application's name, e.g. {@code Catasonarr}
     */
    public String product() {
        return app.name();
    }

    /**
     * Plex's token.
     *
     * @return the token, or {@code ""} before signing in
     */
    public String token() {
        PlexAuth auth = mongo.findById(PlexAuth.ID, PlexAuth.class);
        return auth == null || auth.token() == null ? "" : auth.token();
    }

    /**
     * Whether Catasonarr is signed in to Plex.
     *
     * @return whether there is a token
     */
    public boolean hasToken() {
        return !token().isEmpty();
    }

    /**
     * Catasonarr's client identifier at plex.tv, made the first time.
     *
     * @return the identifier
     */
    public synchronized String clientId() {
        PlexAuth auth = mongo.findById(PlexAuth.ID, PlexAuth.class);
        if (auth != null && auth.clientId() != null && !auth.clientId().isBlank()) {
            return auth.clientId();
        }
        String id = app.id() + "-" + UUID.randomUUID();
        mongo.save(new PlexAuth(PlexAuth.ID, id, auth == null || auth.token() == null ? "" : auth.token()));
        return id;
    }

    /**
     * Asks plex.tv for a PIN and the address of its sign-in page.
     *
     * @return the PIN
     */
    public Pin start() {
        String client = clientId();
        JsonNode pin = call(HttpRequest.newBuilder(URI.create(plexTv + "/api/v2/pins?strong=true"))
                .POST(HttpRequest.BodyPublishers.noBody()), client);
        long id = pin.path("id").asLong();
        String code = pin.path("code").asText();
        if (id == 0 || code.isEmpty()) {
            throw new BadRequestException("plex", "plex.tv gave no PIN");
        }
        String url = "https://app.plex.tv/auth#?clientID=" + encode(client) + "&code=" + encode(code)
                + "&context%5Bdevice%5D%5Bproduct%5D=" + encode(product());
        return new Pin(id, url);
    }

    /**
     * Asks plex.tv whether the sign-in with a PIN ended; when it did, the token is kept.
     *
     * @param id the PIN's id
     * @param actor who signed in
     * @return whether Catasonarr is now signed in
     */
    public boolean check(long id, String actor) {
        String client = clientId();
        JsonNode pin = call(HttpRequest.newBuilder(URI.create(plexTv + "/api/v2/pins/" + id)).GET(), client);
        String token = pin.path("authToken").asText("");
        if (pin.path("authToken").isNull() || token.isBlank()) {
            return false;
        }
        mongo.save(new PlexAuth(PlexAuth.ID, client, token.strip()));
        events.action("plex", "authenticated", "Plex", actor, Map.of());
        return true;
    }

    private JsonNode call(HttpRequest.Builder request, String client) {
        try {
            HttpResponse<String> response = http.send(request.timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/json").header("X-Plex-Product", product())
                    .header("X-Plex-Client-Identifier", client).build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404) {
                throw new BadRequestException("plex", "The Plex sign-in expired: start it again");
            }
            if (response.statusCode() >= 300) {
                throw new BadRequestException("plex", "plex.tv answered " + response.statusCode());
            }
            return json.readTree(response.body());
        } catch (IOException e) {
            throw new BadRequestException("plex", "Unable to reach plex.tv: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadRequestException("plex", "Interrupted");
        }
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
