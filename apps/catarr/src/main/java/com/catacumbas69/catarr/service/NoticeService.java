package com.catacumbas69.catarr.service;

import com.catacumbas69.catarr.model.NoticeRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Which changes the page tells in a notice (orch.md decision 198): kinds of change, {@code <entity>.<action>}, by
 * who made them, {@code user}, {@code apiKey} or {@code app}. Kept in MongoDB, so the choice holds in any browser;
 * the kinds seen are kept too, for Settings → General → Notices to list. By default the commands sent with the API
 * key are not told (Seerr's {@code RefreshMonitoredDownloads}, every minute).
 */
@Service
public class NoticeService {

    /** The kinds not told until changed. */
    public static final List<String> DEFAULT_HIDDEN = List.of("command.received@apiKey", "command.cancelled@apiKey");

    private static final Logger LOG = LoggerFactory.getLogger(NoticeService.class);
    private static final Pattern RULE = Pattern.compile("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+@(user|apiKey|app)");
    /** Never told in a notice: the background runs have their badge (decision 153). */
    private static final Set<String> NEVER_TOLD = Set.of("task");

    private final MongoTemplate mongo;
    private final CatarrEvents events;
    /** The kinds known to be kept, so a kind is written once. */
    private final Set<String> known = ConcurrentHashMap.newKeySet();

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param events events, for the change of the rules
     */
    public NoticeService(MongoTemplate mongo, CatarrEvents events) {
        this.mongo = mongo;
        this.events = events;
    }

    /**
     * The rules: the kinds hidden, and every kind seen, sorted.
     *
     * @return {@code hidden} and {@code kinds}
     */
    public Map<String, List<String>> rules() {
        NoticeRules r = mongo.findById(NoticeRules.ID, NoticeRules.class);
        List<String> hidden = r == null || r.hidden() == null ? DEFAULT_HIDDEN : r.hidden();
        Set<String> kinds = new TreeSet<>(r == null || r.kinds() == null ? List.of() : r.kinds());
        hidden.forEach(h -> kinds.add(h.substring(0, h.indexOf('@'))));
        return Map.of("hidden", hidden, "kinds", new ArrayList<>(kinds));
    }

    /**
     * Sets the kinds hidden. Audited ({@code notices.changed}).
     *
     * @param hidden each {@code <entity>.<action>@<who>}
     * @param actor who
     * @throws BadRequestException if one is not such a kind
     */
    public void hide(List<String> hidden, String actor) {
        for (String h : hidden) {
            if (h == null || !RULE.matcher(h).matches()) {
                throw new BadRequestException("hidden", "Not a kind of notice: " + h);
            }
        }
        List<String> before = rules().get("hidden");
        List<String> after = new ArrayList<>(new TreeSet<>(hidden));
        mongo.upsert(Query.query(Criteria.where("_id").is(NoticeRules.ID)), new Update().set("hidden", after),
                NoticeRules.class);
        events.change("notices", "changed", "Notices", actor, Map.of("hidden", String.join(", ", before)),
                Map.of("hidden", String.join(", ", after)));
    }

    /**
     * Keeps each kind of change seen, once, for Settings to list.
     *
     * @param told an event told
     */
    @EventListener
    public void seen(CatarrEvents.Told told) {
        if (told.entity() == null || told.action() == null || NEVER_TOLD.contains(told.entity())
                || "notices".equals(told.entity())) {
            return;
        }
        String kind = told.entity() + "." + told.action();
        if (!known.add(kind)) {
            return;
        }
        try {
            mongo.upsert(Query.query(Criteria.where("_id").is(NoticeRules.ID)), new Update().addToSet("kinds", kind),
                    NoticeRules.class);
        } catch (RuntimeException e) {
            known.remove(kind); // kept the next time it is seen
            LOG.debug("Kind of notice {} not kept: {}", kind, e.getMessage());
        }
    }
}
