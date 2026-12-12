package com.catacumbas69.catarr.jackett;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.indexers.IndexerService;
import com.catacumbas69.catarr.model.Indexer;
import com.catacumbas69.catarr.model.JackettSettings;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Jackett, read by Catasonarr itself (orch.md decision 132), as Prowlarr's full sync: every indexer configured in
 * Jackett that searches TV is kept as a Torznab indexer named "&lt;title&gt; (Jackett)" (its categories from its
 * capabilities); those no longer in Jackett are deleted, and changes made to them in Catasonarr are put back. Every
 * hour and on each save. Jackett's API key can be read from Jackett itself when it has no admin password. The key is
 * never in an answer, a log or an event.
 */
@Service
public class JackettService {

    /** The setting that marks an indexer as Jackett's, with Jackett's id of it. */
    public static final String JACKETT_ID = "jackettId";

    private static final Logger LOG = LoggerFactory.getLogger(JackettService.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final MongoTemplate mongo;
    private final IndexerService indexers;
    private final CatarrEvents events;
    private final ObjectMapper json;
    private final Clock clock;
    private final CatarrApp app;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param indexers the indexers
     * @param events events
     * @param json JSON
     * @param clock the time
     * @param app the application, whose name the requests carry
     */
    public JackettService(MongoTemplate mongo, IndexerService indexers, CatarrEvents events, ObjectMapper json,
                          Clock clock, CatarrApp app) {
        this.mongo = mongo;
        this.indexers = indexers;
        this.events = events;
        this.json = json;
        this.clock = clock;
        this.app = app;
    }

    /**
     * One of Jackett's configured indexers.
     *
     * @param id Jackett's id, e.g. {@code 1337x}
     * @param title its name
     * @param categories its TV categories (5000 to 5999, anime aside)
     * @param animeCategories its anime categories (5070)
     */
    public record JackettIndexer(String id, String title, List<Integer> categories, List<Integer> animeCategories) {
    }

    /**
     * What a sync did.
     *
     * @param added indexers added
     * @param updated indexers put back as Jackett has them
     * @param removed indexers deleted, no longer in Jackett
     * @param total Jackett's indexers that search TV
     */
    public record SyncResult(int added, int updated, int removed, int total) {

        /**
         * As a person reads it.
         *
         * @return e.g. "12 indexers: 1 added, 0 updated, 2 removed"
         */
        public String message() {
            return total + " indexers: " + added + " added, " + updated + " updated, " + removed + " removed";
        }
    }

    /**
     * The settings (with the key).
     *
     * @return the settings, empty when never saved
     */
    public JackettSettings settings() {
        JackettSettings s = mongo.findById(JackettSettings.ID, JackettSettings.class);
        return s != null ? s : new JackettSettings(JackettSettings.ID, "", "", false, null, null);
    }

    /**
     * Saves the settings and syncs at once (or deletes Jackett's indexers when it is turned off).
     *
     * @param url Jackett's address
     * @param apiKey its API key; {@code ********} or empty keeps the one kept
     * @param enabled whether its indexers are kept
     * @param actor who
     * @return the settings
     */
    public synchronized JackettSettings save(String url, String apiKey, boolean enabled, String actor) {
        JackettSettings old = settings();
        String key = apiKey == null || apiKey.isBlank() || apiKey.equals("********") ? old.apiKey() : apiKey.strip();
        String address = clean(url);
        if (enabled && (address.isEmpty() || key == null || key.isEmpty())) {
            throw new BadRequestException("url", "Jackett's address and API key are needed to turn it on");
        }
        JackettSettings saved = new JackettSettings(JackettSettings.ID, address, key, enabled, old.lastSync(),
                old.lastResult());
        mongo.save(saved);
        events.action("jackett", "saved", "Jackett", actor, Map.of("url", address, "enabled", enabled));
        if (enabled) {
            return sync(actor);
        }
        int removed = removeAll(actor);
        return record(saved, removed == 0 ? "Off" : "Off: " + removed + " indexers removed");
    }

    /**
     * Reads Jackett's API key from Jackett itself ({@code /api/v2.0/server/config}, open when Jackett has no admin
     * password) and keeps it with the address.
     *
     * @param url Jackett's address
     * @param actor who
     * @return the settings
     */
    public synchronized JackettSettings fetchApiKey(String url, String actor) {
        String address = clean(url);
        if (address.isEmpty()) {
            throw new BadRequestException("url", "Jackett's address is needed");
        }
        HttpResponse<String> response = send(address + "/api/v2.0/server/config", "application/json");
        if (response.statusCode() >= 300 && response.statusCode() < 400 || response.statusCode() == 401
                || response.statusCode() == 403) {
            throw new BadRequestException("url", "Jackett asks for its admin password: copy the API key from"
                    + " Jackett's dashboard instead");
        }
        if (response.statusCode() >= 400) {
            throw new BadRequestException("url", "Jackett answered HTTP " + response.statusCode());
        }
        String key;
        try {
            JsonNode config = json.readTree(response.body());
            key = config.path("api_key").asText("");
        } catch (IOException e) {
            throw new BadRequestException("url", "Jackett did not answer with its configuration (is the address"
                    + " right, with its base path?)");
        }
        if (key.isEmpty()) {
            throw new BadRequestException("url", "Jackett's configuration has no API key");
        }
        JackettSettings old = settings();
        JackettSettings saved = new JackettSettings(JackettSettings.ID, address, key, old.enabled(), old.lastSync(),
                old.lastResult());
        mongo.save(saved);
        events.action("jackett", "apiKeyRead", "Jackett", actor, Map.of("url", address));
        return saved;
    }

    /**
     * Tests an address and key: Jackett's configured indexers that search TV.
     *
     * @param url Jackett's address
     * @param apiKey its key; {@code ********} or empty uses the one kept
     * @return how many
     */
    public int test(String url, String apiKey) {
        String key = apiKey == null || apiKey.isBlank() || apiKey.equals("********") ? settings().apiKey() : apiKey;
        return configured(clean(url), key).size();
    }

    /**
     * Syncs every hour, when Jackett is on (System → Tasks, orch.md decision 153). A failure is thrown: the task's
     * run keeps it.
     *
     * @return what it did, or {@code null} when Jackett is off
     */
    public String hourly() {
        if (!settings().enabled()) {
            return null;
        }
        JackettSettings after = sync(app.id());
        return after.lastResult();
    }

    /**
     * Prowlarr's full sync, from Jackett: adds, puts back and deletes Catasonarr's indexers so they are Jackett's.
     *
     * @param actor who
     * @return the settings, with what it did
     */
    public synchronized JackettSettings sync(String actor) {
        JackettSettings s = settings();
        if (!s.enabled()) {
            throw new BadRequestException("enabled", "Jackett is off");
        }
        List<JackettIndexer> found;
        try {
            found = configured(s.url(), s.apiKey());
        } catch (BadRequestException e) {
            record(s, "Failed: " + e.getMessage());
            throw e;
        }
        Map<String, Indexer> mine = new LinkedHashMap<>();
        indexers.all().stream().filter(i -> i.settings().get(JACKETT_ID) != null)
                .forEach(i -> mine.put(String.valueOf(i.settings().get(JACKETT_ID)), i));
        int added = 0;
        int updated = 0;
        for (JackettIndexer j : found) {
            Indexer old = mine.remove(j.id());
            Indexer wanted = indexer(old == null ? 0 : old.id(), s, j);
            if (old == null) {
                indexers.keep(wanted, actor);
                added++;
            } else if (!old.equals(wanted)) {
                indexers.keep(wanted, actor);
                updated++;
            }
        }
        for (Indexer gone : mine.values()) {
            indexers.delete(gone.id(), actor);
        }
        SyncResult result = new SyncResult(added, updated, mine.size(), found.size());
        LOG.info("Jackett sync: {}", result.message());
        if (added + updated + mine.size() > 0) {
            events.action("jackett", "synced", "Jackett", actor, Map.of("added", added, "updated", updated,
                    "removed", mine.size(), "total", found.size()));
        }
        return record(s, result.message());
    }

    /** The indexer Catasonarr keeps for one of Jackett's. */
    static Indexer indexer(int id, JackettSettings s, JackettIndexer j) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("baseUrl", s.url() + "/api/v2.0/indexers/" + j.id() + "/results/torznab");
        settings.put("apiPath", "/api");
        settings.put("apiKey", s.apiKey());
        settings.put("categories", j.categories());
        settings.put("animeCategories", j.animeCategories());
        settings.put("minimumSeeders", 1);
        settings.put(JACKETT_ID, j.id());
        return new Indexer(id, j.title() + " (Jackett)", "Torznab", settings, true, true, true, 25, 0, 0, Set.of());
    }

    /**
     * Jackett's configured indexers that search TV, from its "all" feed ({@code t=indexers&configured=true}).
     *
     * @param url Jackett's address
     * @param apiKey its key
     * @return the indexers
     */
    List<JackettIndexer> configured(String url, String apiKey) {
        if (url.isEmpty() || apiKey == null || apiKey.isEmpty()) {
            throw new BadRequestException("url", "Jackett's address and API key are needed");
        }
        HttpResponse<String> response = send(url + "/api/v2.0/indexers/all/results/torznab/api?t=indexers"
                + "&configured=true&apikey=" + URLEncoder.encode(apiKey, StandardCharsets.UTF_8), "application/xml");
        if (response.statusCode() == 401 || response.statusCode() == 403) {
            throw new BadRequestException("apiKey", "Jackett refused the API key");
        }
        if (response.statusCode() >= 400) {
            throw new BadRequestException("url", "Jackett answered HTTP " + response.statusCode()
                    + " (is the address right, with its base path?)");
        }
        return parse(response.body());
    }

    /** Jackett's answer to {@code t=indexers}: those configured that search TV, with their TV categories. */
    static List<JackettIndexer> parse(String xml) {
        Document doc;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setExpandEntityReferences(false);
            doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new BadRequestException("url", "Jackett did not answer with its indexers (is the address right?)");
        }
        NodeList error = doc.getElementsByTagName("error");
        if (error.getLength() > 0) {
            String description = ((Element) error.item(0)).getAttribute("description");
            throw new BadRequestException("apiKey", "Jackett: " + description);
        }
        List<JackettIndexer> out = new ArrayList<>();
        NodeList list = doc.getElementsByTagName("indexer");
        for (int n = 0; n < list.getLength(); n++) {
            Element e = (Element) list.item(n);
            if ("false".equalsIgnoreCase(e.getAttribute("configured"))) {
                continue;
            }
            if (!searchesTv(e)) {
                continue;
            }
            Set<Integer> tv = new LinkedHashSet<>();
            Set<Integer> anime = new LinkedHashSet<>();
            for (String id : categoryIds(e)) {
                int c = parseInt(id);
                if (c == 5070) {
                    anime.add(c);
                } else if (c >= 5000 && c <= 5999) {
                    tv.add(c);
                }
            }
            if (tv.isEmpty() && anime.isEmpty()) {
                continue;
            }
            NodeList title = e.getElementsByTagName("title");
            String name = title.getLength() > 0 ? title.item(0).getTextContent().strip() : e.getAttribute("id");
            out.add(new JackettIndexer(e.getAttribute("id"), name, List.copyOf(tv), List.copyOf(anime)));
        }
        return out;
    }

    private static boolean searchesTv(Element indexer) {
        NodeList tv = indexer.getElementsByTagName("tv-search");
        return tv.getLength() == 0 || "yes".equalsIgnoreCase(((Element) tv.item(0)).getAttribute("available"));
    }

    private static List<String> categoryIds(Element indexer) {
        List<String> ids = new ArrayList<>();
        for (String tag : List.of("category", "subcat")) {
            NodeList cats = indexer.getElementsByTagName(tag);
            for (int n = 0; n < cats.getLength(); n++) {
                ids.add(((Element) cats.item(n)).getAttribute("id"));
            }
        }
        return ids;
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.strip());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private int removeAll(String actor) {
        List<Indexer> mine = indexers.all().stream().filter(i -> i.settings().get(JACKETT_ID) != null).toList();
        mine.forEach(i -> indexers.delete(i.id(), actor));
        return mine.size();
    }

    private JackettSettings record(JackettSettings s, String result) {
        JackettSettings saved = new JackettSettings(JackettSettings.ID, s.url(), s.apiKey(), s.enabled(),
                clock.instant(), result);
        mongo.save(saved);
        return saved;
    }

    private HttpResponse<String> send(String url, String accept) {
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).header("Accept", accept)
                    .header("User-Agent", app.name()).GET().build();
        } catch (IllegalArgumentException e) {
            // Not e's message: the address may carry the API key
            throw new BadRequestException("url", "Jackett's address is not a valid address");
        }
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BadRequestException("url", "Unable to connect to Jackett: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " " + e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BadRequestException("url", "Interrupted");
        }
    }

    /** An address without spaces or a trailing slash. */
    static String clean(String url) {
        return url == null ? "" : url.strip().replaceAll("/+$", "");
    }
}
