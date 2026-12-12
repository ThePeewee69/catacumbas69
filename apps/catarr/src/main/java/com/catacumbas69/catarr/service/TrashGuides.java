package com.catacumbas69.catarr.service;

import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.config.CatarrProperties;
import com.catacumbas69.catarr.model.CustomFormat;
import com.catacumbas69.catarr.model.Specification;
import com.catacumbas69.catarr.tasks.TaskTracker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The TRaSH Guides' custom formats for Sonarr (orch.md decision 152): their {@code trash_id}, name, conditions and
 * scores, read from the guides' repository on GitHub and kept in MongoDB for a day. recyclarr.yml names custom
 * formats by {@code trash_id}; Catasonarr finds it by the format's name.
 */
@Service
public class TrashGuides {

    private static final Logger LOG = LoggerFactory.getLogger(TrashGuides.class);
    private static final String KEPT = "trashCatalogue";
    private static final String FOLDER = "docs/json/sonarr/cf/";

    /**
     * One of the guides' custom formats.
     *
     * @param trashId its id
     * @param name its name
     * @param includeCustomFormatWhenRenaming whether its name goes into file names
     * @param specifications its conditions
     * @param scores its scores by score set ({@code default}, {@code anime-sonarr}, …)
     */
    public record TrashFormat(String trashId, String name, boolean includeCustomFormatWhenRenaming,
                              List<Specification> specifications, Map<String, Integer> scores) {

        /**
         * The format as Catasonarr keeps it.
         *
         * @param id the id in Catasonarr, or 0 to add it
         * @return the format, with its {@code trash_id}
         */
        public CustomFormat toFormat(int id) {
            return new CustomFormat(id, name, includeCustomFormatWhenRenaming, specifications, trashId);
        }

        /**
         * Its score in a score set, else the default one.
         *
         * @param set the score set, or {@code null}
         * @return the score; 0 when the guides give none
         */
        public int score(String set) {
            Integer score = set == null ? null : scores.get(set);
            return score != null ? score : scores.getOrDefault("default", 0);
        }
    }

    /**
     * What a match by name did.
     *
     * @param matched the formats given a {@code trash_id}: name → id
     * @param unmatched the formats the guides do not have, by name
     */
    public record Match(Map<String, String> matched, List<String> unmatched) {
    }

    private final RestClient http;
    private final CatarrProperties.Trash trash;
    private final MongoTemplate mongo;
    private final QualityService quality;
    private final CatarrEvents events;
    private final Clock clock;
    private final TaskTracker tracker;
    private final String trashFormats;
    private final String config;
    private final ObjectMapper json = new ObjectMapper();

    /**
     * Creates the service.
     *
     * @param http the client for GitHub
     * @param properties where the guides are
     * @param mongo MongoDB
     * @param quality the custom formats
     * @param events events
     * @param clock the time
     * @param tracker the runs System → Tasks shows
     * @param collections the collections' names (orch.md decision 180)
     */
    public TrashGuides(@Qualifier("trashRestClient") RestClient http, CatarrProperties properties,
                       MongoTemplate mongo, QualityService quality, CatarrEvents events, Clock clock,
                       TaskTracker tracker, CatarrCollections collections) {
        this.tracker = tracker;
        this.http = http;
        this.trash = properties.trash();
        this.mongo = mongo;
        this.quality = quality;
        this.events = events;
        this.clock = clock;
        this.trashFormats = collections.name("trashformats");
    this.config = collections.name("config");
    }

    /**
     * The guides' custom formats, fetched again when the kept ones are older than a day. When GitHub fails, the kept
     * ones; with none kept, the failure.
     *
     * @param actor who asked, for the event
     * @return the formats
     * @throws BadRequestException when GitHub cannot be reached and nothing is kept
     */
    public List<TrashFormat> catalogue(String actor) {
        Document kept = mongo.findById(KEPT, Document.class, config);
        Date fetched = kept == null ? null : kept.getDate("fetchedAt");
        if (fetched != null && fetched.toInstant().plus(trash.maxAge()).isAfter(clock.instant())) {
            return keptFormats();
        }
        try {
            List<TrashFormat> read = new ArrayList<>();
            // A run in System → Tasks (orch.md decision 153)
            tracker.run("trash-guides", "Read the TRaSH Guides", "internal", "manual", actor, () -> {
                read.addAll(refresh(actor));
                return read.size() + " custom formats read from " + trash.repository();
            });
            return read;
        } catch (RestClientException | IllegalStateException e) {
            LOG.warn("TRaSH Guides could not be read: {}", e.getMessage());
            events.action("trash", "fetchFailed", trash.repository(), actor, Map.of("error", e.getMessage()));
            List<TrashFormat> old = keptFormats();
            if (old.isEmpty()) {
                throw new BadRequestException(null, "The TRaSH Guides could not be read from GitHub: "
                        + e.getMessage());
            }
            return old;
        }
    }

    /**
     * A guide format by its {@code trash_id}.
     *
     * @param trashId the id
     * @param actor who asked
     * @return the format, if the guides have it
     */
    public Optional<TrashFormat> byId(String trashId, String actor) {
        return catalogue(actor).stream().filter(f -> f.trashId().equalsIgnoreCase(trashId)).findFirst();
    }

    /**
     * Gives a {@code trash_id} to every custom format that has none and whose name the guides have (case ignored).
     *
     * @param actor who asked
     * @return what was matched and what was not
     */
    public Match match(String actor) {
        List<CustomFormat> without = quality.formats().stream()
                .filter(f -> f.trashId() == null || f.trashId().isBlank()).toList();
        Map<String, String> matched = new LinkedHashMap<>();
        List<String> unmatched = new ArrayList<>();
        if (without.isEmpty()) {
            return new Match(matched, unmatched);
        }
        Map<String, TrashFormat> byName = new LinkedHashMap<>();
        catalogue(actor).forEach(t -> byName.putIfAbsent(key(t.name()), t));
        for (CustomFormat f : without) {
            TrashFormat t = byName.get(key(f.name()));
            if (t == null) {
                unmatched.add(f.name());
                continue;
            }
            quality.setTrashId(f.id(), t.trashId());
            matched.put(f.name(), t.trashId());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("matched", matched);
        details.put("unmatched", unmatched);
        events.action("customformat", "trashMatched", matched.size() + " of " + without.size(), actor, details);
        return new Match(matched, unmatched);
    }

    private static String key(String name) {
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
    }

    /** Lists the guides' files with one call to GitHub's API, then reads each one from the raw files. */
    List<TrashFormat> refresh(String actor) {
        JsonNode tree = http.get().uri(trash.apiUrl() + "/repos/" + trash.repository() + "/git/trees/"
                + trash.branch() + "?recursive=1").retrieve().body(JsonNode.class);
        if (tree == null || !tree.path("tree").isArray()) {
            throw new IllegalStateException("GitHub sent no file list");
        }
        List<TrashFormat> formats = new ArrayList<>();
        for (JsonNode entry : tree.path("tree")) {
            String path = entry.path("path").asText();
            if (!path.startsWith(FOLDER) || !path.endsWith(".json") || path.substring(FOLDER.length()).contains("/")) {
                continue;
            }
            String text = http.get().uri(trash.rawUrl() + "/" + trash.repository() + "/" + trash.branch() + "/"
                    + path).retrieve().body(String.class);
            formats.add(parse(text));
        }
        if (formats.isEmpty()) {
            throw new IllegalStateException("GitHub listed no custom formats in " + FOLDER);
        }
        mongo.remove(new Query(), trashFormats);
        List<Document> docs = formats.stream().map(TrashGuides::toDocument).toList();
        mongo.insert(docs, trashFormats);
        mongo.save(new Document("_id", KEPT).append("fetchedAt", Date.from(clock.instant()))
                .append("count", formats.size()), config);
        events.action("trash", "fetched", trash.repository(), actor, Map.of("customFormats", formats.size()));
        return formats;
    }

    /**
     * Reads one of the guides' JSON files.
     *
     * @param text the file
     * @return the format
     */
    TrashFormat parse(String text) {
        try {
            JsonNode root = json.readTree(text);
            List<Specification> specs = new ArrayList<>();
            for (JsonNode s : root.path("specifications")) {
                Map<String, Object> values = new LinkedHashMap<>();
                s.path("fields").properties().forEach(e -> values.put(e.getKey(), value(e.getValue())));
                specs.add(new Specification(s.path("implementation").asText(), s.path("name").asText(),
                        s.path("negate").asBoolean(), s.path("required").asBoolean(), values));
            }
            Map<String, Integer> scores = new LinkedHashMap<>();
            root.path("trash_scores").properties().forEach(e -> scores.put(e.getKey(), e.getValue().asInt()));
            return new TrashFormat(root.path("trash_id").asText(), root.path("name").asText(),
                    root.path("includeCustomFormatWhenRenaming").asBoolean(), specs, scores);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("A TRaSH Guides file is not JSON: " + e.getOriginalMessage(), e);
        }
    }

    private static Object value(JsonNode v) {
        if (v.isIntegralNumber()) {
            return v.asLong() <= Integer.MAX_VALUE && v.asLong() >= Integer.MIN_VALUE ? (Object) v.asInt()
                    : (Object) v.asLong();
        }
        if (v.isNumber()) {
            return v.asDouble();
        }
        if (v.isBoolean()) {
            return v.asBoolean();
        }
        return v.isNull() ? null : v.asText();
    }

    private static Document toDocument(TrashFormat f) {
        List<Document> specs = f.specifications().stream().map(s -> new Document("implementation", s.implementation())
                .append("name", s.name()).append("negate", s.negate()).append("required", s.required())
                .append("values", new Document(s.values()))).toList();
        return new Document("_id", f.trashId()).append("name", f.name())
                .append("includeCustomFormatWhenRenaming", f.includeCustomFormatWhenRenaming())
                .append("specifications", specs).append("scores", new Document(new LinkedHashMap<>(f.scores())));
    }

    private List<TrashFormat> keptFormats() {
        List<TrashFormat> formats = new ArrayList<>();
        for (Document d : mongo.findAll(Document.class, trashFormats)) {
            List<Specification> specs = new ArrayList<>();
            for (Document s : d.getList("specifications", Document.class, List.of())) {
                Document values = s.get("values", Document.class);
                specs.add(new Specification(s.getString("implementation"), s.getString("name"),
                        Boolean.TRUE.equals(s.getBoolean("negate")), Boolean.TRUE.equals(s.getBoolean("required")),
                        values == null ? Map.of() : new LinkedHashMap<>(values)));
            }
            Map<String, Integer> scores = new LinkedHashMap<>();
            Document kept = d.get("scores", Document.class);
            if (kept != null) {
                kept.forEach((k, v) -> scores.put(k, v instanceof Number n ? n.intValue() : 0));
            }
            formats.add(new TrashFormat(d.getString("_id"), d.getString("name"),
                    Boolean.TRUE.equals(d.getBoolean("includeCustomFormatWhenRenaming")), specs, scores));
        }
        return formats;
    }

    /**
     * When the guides were last read.
     *
     * @return the time, or {@code null} when never
     */
    public Instant fetchedAt() {
        Document kept = mongo.findById(KEPT, Document.class, config);
        Date fetched = kept == null ? null : kept.getDate("fetchedAt");
        return fetched == null ? null : fetched.toInstant();
    }
}
