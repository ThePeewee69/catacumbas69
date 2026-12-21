package com.catacumbas69.catarr.imdb;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.model.OmdbSettings;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Updates;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * OMDb (orch.md decision 200), for what IMDb's files lack: the day each episode aired. Its free key allows 1,000
 * requests a day, so each answer is kept in {@code catasonarr_omdb_cache} (not backed up: it fills again) and asked
 * again only once it is older than the caller allows, and at most {@code catarr.imdb.omdb-daily-budget} requests
 * are made a day (UTC); past it, the answer kept is used, however old. The key is never in an answer, a log or an
 * event, nor the addresses that carry it.
 */
@Service
public class OmdbService {

    /** What the API shows instead of the key. */
    public static final String MASK = "********";

    private static final Logger LOG = LoggerFactory.getLogger(OmdbService.class);
    private static final String TEST_ID = "tt0944947";

    private final MongoTemplate mongo;
    private final CatarrCollections collections;
    private final CatarrEvents events;
    private final ImdbProperties properties;
    private final ObjectMapper json;
    private final CatarrApp app;
    private final Clock clock;
    private final HttpClient http;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param collections the app's collections
     * @param events events
     * @param properties OMDb's address and daily budget
     * @param json JSON
     * @param app the application
     * @param clock the time
     */
    public OmdbService(MongoTemplate mongo, CatarrCollections collections, CatarrEvents events,
                       ImdbProperties properties, ObjectMapper json, CatarrApp app, Clock clock) {
        this.mongo = mongo;
        this.collections = collections;
        this.events = events;
        this.properties = properties;
        this.json = json;
        this.app = app;
        this.clock = clock;
        this.http = HttpClient.newBuilder().connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    /**
     * Whether a key is kept.
     *
     * @return {@code true} when OMDb can be asked
     */
    public boolean configured() {
        return !key().isEmpty();
    }

    /**
     * What Settings shows: whether a key is kept (never the key), and today's requests.
     *
     * @return {@code apiKey} ({@value #MASK} or empty), {@code usedToday} and {@code dailyBudget}
     */
    public Map<String, Object> view() {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("apiKey", configured() ? MASK : "");
        v.put("usedToday", usedToday());
        v.put("dailyBudget", properties.omdbDailyBudget());
        return v;
    }

    /**
     * Keeps the key, after testing it. Audited ({@code omdb.saved}), without the key.
     *
     * @param apiKey the key; {@value #MASK} keeps the one kept, empty removes it
     * @param actor who
     */
    public void save(String apiKey, String actor) {
        String old = key();
        String key = apiKey == null ? "" : apiKey.strip();
        if (MASK.equals(key)) {
            return;
        }
        if (!key.isEmpty()) {
            test(key);
        }
        mongo.save(new OmdbSettings(OmdbSettings.ID, key));
        events.change("omdb", "saved", "OMDb", actor, Map.of("apiKey", old.isEmpty() ? "none" : "set"),
                Map.of("apiKey", key.isEmpty() ? "none" : "set"));
    }

    /**
     * Tests a key with one request (it counts in today's).
     *
     * @param apiKey the key; {@value #MASK} or empty tests the one kept
     * @throws BadRequestException if OMDb refuses it or does not answer
     */
    public void test(String apiKey) {
        String key = apiKey == null || apiKey.isBlank() || MASK.equals(apiKey.strip()) ? key() : apiKey.strip();
        if (key.isEmpty()) {
            throw new BadRequestException("apiKey", "No OMDb key");
        }
        spend();
        JsonNode answer = ask(key, "i=" + TEST_ID);
        if (!"True".equals(answer.path("Response").asText())) {
            throw new BadRequestException("apiKey", "OMDb: " + answer.path("Error").asText("refused the key"));
        }
    }

    /**
     * A season's episodes: the answer kept when not older than {@code maxAge}, else OMDb's (within today's budget);
     * when OMDb cannot be asked, the answer kept however old.
     *
     * @param imdbId the series
     * @param season the season
     * @param maxAge how old an answer kept may be
     * @return the episodes; empty when OMDb was never asked about it, or cannot be
     */
    public Optional<List<OmdbEpisode>> season(String imdbId, int season, Duration maxAge) {
        String id = imdbId + ":S" + season;
        MongoCollection<Document> cache = cache();
        Document kept = cache.find(Filters.eq("_id", id)).first();
        Instant fetched = kept == null || kept.getDate("fetchedAt") == null ? null
                : kept.getDate("fetchedAt").toInstant();
        if (fetched != null && fetched.plus(maxAge).isAfter(clock.instant())) {
            return Optional.of(episodes(kept.getString("body")));
        }
        String key = key();
        if (key.isEmpty() || !spend()) {
            return kept == null ? Optional.empty() : Optional.of(episodes(kept.getString("body")));
        }
        try {
            JsonNode answer = ask(key, "i=" + enc(imdbId) + "&Season=" + season);
            boolean found = "True".equals(answer.path("Response").asText());
            String error = answer.path("Error").asText("");
            if (!found && !error.toLowerCase(java.util.Locale.ROOT).contains("not found")) {
                LOG.warn("OMDb did not give season {} of {}: {}", season, imdbId, error);
                return kept == null ? Optional.empty() : Optional.of(episodes(kept.getString("body")));
            }
            String body = found ? json.writeValueAsString(answer.path("Episodes")) : "[]";
            cache.replaceOne(Filters.eq("_id", id), new Document("_id", id).append("body", body)
                    .append("fetchedAt", Date.from(clock.instant())), new ReplaceOptions().upsert(true));
            return Optional.of(episodes(body));
        } catch (IOException | BadRequestException e) {
            LOG.warn("OMDb not asked for season {} of {}: {}", season, imdbId, e.getMessage());
            return kept == null ? Optional.empty() : Optional.of(episodes(kept.getString("body")));
        }
    }

    /**
     * How many requests were made today (UTC).
     *
     * @return the count
     */
    public int usedToday() {
        Document d = cache().find(Filters.eq("_id", budgetId())).first();
        return d == null || d.getInteger("used") == null ? 0 : d.getInteger("used");
    }

    /** Counts one request; {@code false} when today's are spent. */
    private boolean spend() {
        Document d = cache().findOneAndUpdate(Filters.eq("_id", budgetId()), Updates.inc("used", 1),
                new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER));
        return d != null && d.getInteger("used", 0) <= properties.omdbDailyBudget();
    }

    private String budgetId() {
        return "budget:" + LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private String key() {
        OmdbSettings s = mongo.findById(OmdbSettings.ID, OmdbSettings.class);
        return s == null || s.apiKey() == null ? "" : s.apiKey();
    }

    private MongoCollection<Document> cache() {
        return mongo.getCollection(collections.name("omdb_cache"));
    }

    /** Asks OMDb; the address, which holds the key, is never logged nor put in an error. */
    private JsonNode ask(String key, String query) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(properties.omdbUrl() + "?apikey=" + enc(key) + "&"
                        + query)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", app.name() + " (https://github.com/ThePeewee69/catacumbas69)").GET().build();
        try {
            HttpResponse<String> answer = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (answer.statusCode() == 401) {
                return json.readTree(answer.body());
            }
            if (answer.statusCode() != 200) {
                throw new BadRequestException("apiKey", "OMDb answered HTTP " + answer.statusCode());
            }
            return json.readTree(answer.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadRequestException("apiKey", "OMDb: interrupted");
        } catch (IOException e) {
            throw new BadRequestException("apiKey", "OMDb did not answer (" + e.getClass().getSimpleName() + ")");
        }
    }

    private List<OmdbEpisode> episodes(String body) {
        List<OmdbEpisode> list = new ArrayList<>();
        try {
            for (JsonNode e : json.readTree(body == null ? "[]" : body)) {
                int number = e.path("Episode").asInt(0);
                if (number > 0) {
                    list.add(new OmdbEpisode(e.path("imdbID").asText(null), number, text(e, "Title"),
                            day(text(e, "Released")), rating(text(e, "imdbRating"))));
                }
            }
        } catch (IOException e) {
            LOG.debug("An OMDb answer kept could not be read: {}", e.getMessage());
        }
        return list;
    }

    private static String text(JsonNode node, String field) {
        String v = node.path(field).asText(null);
        return v == null || v.isBlank() || "N/A".equals(v) ? null : v;
    }

    private static LocalDate day(String value) {
        try {
            return value == null ? null : LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Double rating(String value) {
        try {
            return value == null ? null : Double.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
