package com.catacumbas69.catarr.service;

import com.catacumbas69.catarr.config.CatarrCollections;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * The quality profiles and custom formats that are Recyclarr's (orch.md decision 152): those Recyclarr created or
 * changed through {@code /recyclarr}, or an import of recyclarr.yml did. recyclarr.yml is exported with only these,
 * and catasonarr.yml with these profiles' own settings, so the repository holds what is its. Kept by id (a rename
 * keeps the mark) in one document of {@code catasonarr_config}; the page can also mark or unmark one by hand.
 */
@Service
public class RecyclarrMarks {

    private static final String ID = "recyclarrManaged";
    private static final String PROFILES = "profiles";
    private static final String FORMATS = "formats";

    /**
     * What is Recyclarr's.
     *
     * @param profiles the quality profiles' ids
     * @param formats the custom formats' ids
     */
    public record Marked(Set<Integer> profiles, Set<Integer> formats) {
    }

    private final MongoTemplate mongo;
    private final String config;
    private final CatarrEvents events;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param events events
     * @param collections the collections' names (orch.md decision 180)
     */
    public RecyclarrMarks(MongoTemplate mongo, CatarrEvents events, CatarrCollections collections) {
        this.mongo = mongo;
        this.events = events;
        this.config = collections.name("config");
    }

    /**
     * What is marked now. Ids of profiles or formats deleted since may still be there: they match nothing.
     *
     * @return the ids
     */
    public Marked marked() {
        Document d = mongo.findById(ID, Document.class, config);
        return new Marked(ids(d, PROFILES), ids(d, FORMATS));
    }

    /**
     * Marks a quality profile as Recyclarr's, or unmarks it.
     *
     * @param id the profile
     * @param subject its name, for the event
     * @param mark {@code true} to mark
     * @param actor who did it
     */
    public void profile(int id, String subject, boolean mark, String actor) {
        set(PROFILES, "qualityprofile", id, subject, mark, actor);
    }

    /**
     * Marks a custom format as Recyclarr's, or unmarks it.
     *
     * @param id the format
     * @param subject its name, for the event
     * @param mark {@code true} to mark
     * @param actor who did it
     */
    public void format(int id, String subject, boolean mark, String actor) {
        set(FORMATS, "customformat", id, subject, mark, actor);
    }

    /** Sends an event only when the mark changes: Recyclarr's weekly sync of what is marked already sends none. */
    private synchronized void set(String field, String entity, int id, String subject, boolean mark, String actor) {
        Document d = mongo.findById(ID, Document.class, config);
        Set<Integer> profiles = ids(d, PROFILES);
        Set<Integer> formats = ids(d, FORMATS);
        Set<Integer> changed = PROFILES.equals(field) ? profiles : formats;
        if (mark ? !changed.add(id) : !changed.remove(id)) {
            return;
        }
        mongo.save(new Document("_id", ID).append(PROFILES, new ArrayList<>(profiles))
                .append(FORMATS, new ArrayList<>(formats)), config);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("entity", entity);
        details.put("id", id);
        events.action("recyclarr", mark ? "marked" : "unmarked", subject + " (" + id + ")", actor, details);
    }

    private static Set<Integer> ids(Document d, String field) {
        Set<Integer> ids = new TreeSet<>();
        if (d != null) {
            List<?> kept = d.get(field, List.class);
            if (kept != null) {
                kept.stream().filter(Number.class::isInstance).forEach(n -> ids.add(((Number) n).intValue()));
            }
        }
        return ids;
    }
}
