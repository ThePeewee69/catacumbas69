package com.catacumbas69.catarr.tautulli;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.model.TautulliSettings;
import com.catacumbas69.catarr.model.TautulliState;
import com.catacumbas69.catarr.model.Viewing;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOneModel;
import com.mongodb.client.model.ReplaceOptions;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * Tautulli's key and what it tells (orch.md decision 217). The address and the key are kept only once Tautulli
 * accepted them; then who watched what is read every hour: everything the first time, later the last days again, since
 * a viewing left halfway may have been finished since. Each viewing has Tautulli's id, so reading it twice keeps it
 * once. Every step is an event: people's names and what they watched are in none.
 */
@Service
public class TautulliService {

    /** What the API and the events show instead of the key. */
    public static final String MASK = "********";

    /** How far back each reading goes again. */
    static final Duration AGAIN = Duration.ofDays(7);
    /** How many rows are asked for at once. */
    static final int PAGE = 500;

    private static final Logger LOG = LoggerFactory.getLogger(TautulliService.class);
    private static final String ENTITY = "tautulli";
    private static final String SUBJECT = "Tautulli";
    private static final String KEY = "apiKey";
    private static final String URL = "url";

    private final MongoTemplate mongo;
    private final CatarrCollections collections;
    private final CatarrEvents events;
    private final TautulliClient client;
    private final CatarrApp app;
    private final Clock clock;
    private final ReentrantLock reading = new ReentrantLock();

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param collections the app's collections
     * @param events events
     * @param client Tautulli's API
     * @param app the application, the actor of the hourly readings
     * @param clock the time
     */
    public TautulliService(MongoTemplate mongo, CatarrCollections collections, CatarrEvents events,
                           TautulliClient client, CatarrApp app, Clock clock) {
        this.mongo = mongo;
        this.collections = collections;
        this.events = events;
        this.client = client;
        this.app = app;
        this.clock = clock;
    }

    /**
     * Whether a key that Tautulli accepted is kept.
     *
     * @return {@code true} once saved, also while Tautulli does not answer
     */
    public boolean configured() {
        return settings() != null;
    }

    /**
     * What the pages show; never the key.
     *
     * @return {@code configured}, {@code url}, {@code apiKey} ({@value #MASK} or empty), {@code lastSuccess},
     *         {@code failedSince}, {@code error} and {@code refused}
     */
    public Map<String, Object> view() {
        TautulliSettings s = settings();
        TautulliState state = state();
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("configured", s != null);
        v.put(URL, s == null ? "" : s.url());
        v.put(KEY, s == null ? "" : MASK);
        v.put("lastSuccess", state.lastSuccess());
        v.put("failedSince", s == null ? null : state.failedSince());
        v.put("error", s == null ? null : state.error());
        v.put("refused", s != null && Boolean.TRUE.equals(state.refused()));
        return v;
    }

    /**
     * Keeps the address and the key, once Tautulli accepts them. Audited ({@code tautulli.updated}).
     *
     * @param url Tautulli's address
     * @param apiKey its key; {@value #MASK} keeps the one kept, for the same address
     * @param actor who
     * @throws BadRequestException if Tautulli does not accept them
     */
    public void save(String url, String apiKey, String actor) {
        TautulliSettings before = settings();
        TautulliSettings after = asked(url, apiKey, before);
        try {
            client.history(after.url(), after.apiKey(), 0, 1);
        } catch (TautulliException e) {
            throw new BadRequestException(KEY, e.getMessage());
        }
        mongo.save(after);
        // Another address, or a key after none: its whole history is read
        boolean same = before != null && before.url().equals(after.url());
        mongo.save(new TautulliState(TautulliState.ID, same ? state().lastSuccess() : null, null, null, false));
        events.change(ENTITY, "updated", SUBJECT, actor, described(before), described(after));
    }

    /**
     * Forgets the address and the key; the viewings read stay. Audited ({@code tautulli.removed}).
     *
     * @param actor who
     */
    public void remove(String actor) {
        TautulliSettings before = settings();
        if (before == null) {
            return;
        }
        mongo.remove(before);
        events.change(ENTITY, "removed", SUBJECT, actor, described(before), described(null));
    }

    /**
     * Tests an address and a key. Audited ({@code tautulli.tested}), with how it went.
     *
     * @param url the address
     * @param apiKey the key; {@value #MASK} tests the one kept
     * @param actor who
     * @throws BadRequestException if Tautulli does not accept them
     */
    public void test(String url, String apiKey, String actor) {
        TautulliSettings tested = asked(url, apiKey, settings());
        try {
            client.history(tested.url(), tested.apiKey(), 0, 1);
            events.action(ENTITY, "tested", SUBJECT, actor, Map.of(URL, tested.url(), "result", "accepted"));
        } catch (TautulliException e) {
            events.action(ENTITY, "tested", SUBJECT, actor, Map.of(URL, tested.url(), "result", e.getMessage()));
            throw new BadRequestException(KEY, e.getMessage());
        }
    }

    /**
     * Checks the connection kept, for the Connections of Catapulsar: no event.
     *
     * @throws TautulliException if Tautulli does not answer to its key
     */
    public void probe() {
        TautulliSettings s = settings();
        if (s != null) {
            client.check(s.url(), s.apiKey());
        }
    }

    /** The first reading after a key is kept, at once and on its own thread. */
    public void readSoon() {
        Thread.ofVirtual().name("tautulli-first").start(() -> {
            try {
                read();
            } catch (RuntimeException e) {
                LOG.warn("Tautulli not read: {}", e.getMessage());
            }
        });
    }

    /**
     * Reads what was watched. Audited: {@code tautulli.synced} each time, {@code tautulli.lost} when it stops
     * answering and {@code tautulli.restored} when it answers again.
     *
     * @return what it did, or {@code null} without a key or while another reading goes on
     * @throws TautulliException if Tautulli does not answer well
     */
    public String read() {
        TautulliSettings s = settings();
        if (s == null || !reading.tryLock()) {
            return null;
        }
        try {
            TautulliState before = state();
            int[] counts;
            try {
                counts = readFrom(s, before.lastSuccess());
            } catch (TautulliException e) {
                lost(before, e);
                throw e;
            }
            mongo.save(new TautulliState(TautulliState.ID, clock.instant(), null, null, false));
            if (before.failedSince() != null) {
                events.action(ENTITY, "restored", SUBJECT, app.id(),
                        Map.of("lostSince", before.failedSince().toString()));
            }
            events.action(ENTITY, "synced", SUBJECT, app.id(), Map.of("read", counts[0], "new", counts[1]));
            return counts[1] + " new viewings, " + counts[0] + " read";
        } finally {
            reading.unlock();
        }
    }

    /** Pages from the newest until one older than what was read before; returns the viewings read and the new ones. */
    private int[] readFrom(TautulliSettings s, Instant lastSuccess) {
        Instant until = lastSuccess == null ? Instant.EPOCH : lastSuccess.minus(AGAIN);
        MongoCollection<Document> kept = mongo.getCollection(collections.name("viewings"));
        kept.createIndex(Indexes.descending("startedAt"), new IndexOptions().name("viewings_started"));
        int read = 0;
        int fresh = 0;
        int start = 0;
        TautulliClient.Page page;
        do {
            page = client.history(s.url(), s.apiKey(), start, PAGE);
            start += page.rows();
            read += page.viewings().size();
            if (!page.viewings().isEmpty()) {
                fresh += kept.bulkWrite(page.viewings().stream().map(TautulliService::write).toList())
                        .getUpserts().size();
            }
        } while (page.rows() == PAGE && !page.oldest().isBefore(until));
        return new int[] {read, fresh};
    }

    private static ReplaceOneModel<Document> write(Viewing v) {
        Document d = new Document("_id", v.id()).append("userId", v.userId()).append("person", v.person())
                .append("title", v.title()).append("season", v.season()).append("episode", v.episode())
                .append("episodeTitle", v.episodeTitle()).append("startedAt", Date.from(v.startedAt()))
                .append("seconds", v.seconds());
        return new ReplaceOneModel<>(Filters.eq("_id", v.id()), d, new ReplaceOptions().upsert(true));
    }

    private void lost(TautulliState before, TautulliException e) {
        boolean first = before.failedSince() == null;
        mongo.save(new TautulliState(TautulliState.ID, before.lastSuccess(),
                first ? clock.instant() : before.failedSince(), e.getMessage(), e.refused()));
        if (first || Boolean.TRUE.equals(before.refused()) != e.refused()) {
            events.action(ENTITY, "lost", SUBJECT, app.id(), Map.of("reason", e.getMessage()));
        }
    }

    /** What the form asks for, with the key kept when it is masked: only for the address it was accepted at. */
    private TautulliSettings asked(String url, String apiKey, TautulliSettings kept) {
        String address = address(url);
        String key = apiKey == null ? "" : apiKey.strip();
        if (MASK.equals(key)) {
            if (kept == null || !address.equals(kept.url())) {
                throw new BadRequestException(KEY, "The address is another: type its key again");
            }
            key = kept.apiKey();
        }
        if (key.isEmpty()) {
            throw new BadRequestException(KEY, "Tautulli's key is missing (Tautulli → Settings → Web Interface)");
        }
        return new TautulliSettings(TautulliSettings.ID, address, key, clock.instant());
    }

    /** An address as kept: without a slash at its end; one with a user or a query is refused. */
    static String address(String url) {
        String a = url == null ? "" : url.strip().replaceAll("/+$", "");
        try {
            URI uri = URI.create(a);
            if (a.matches("https?://.+") && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getQuery() == null && uri.getFragment() == null) {
                return a;
            }
        } catch (IllegalArgumentException e) {
            LOG.debug("Not an address: {}", e.getMessage());
        }
        throw new BadRequestException(URL, "Tautulli's address is like http://tautulli:8181");
    }

    private static Map<String, String> described(TautulliSettings s) {
        return Map.of(URL, s == null ? "none" : s.url(), KEY, s == null ? "none" : MASK);
    }

    private TautulliSettings settings() {
        return mongo.findById(TautulliSettings.ID, TautulliSettings.class);
    }

    private TautulliState state() {
        TautulliState s = mongo.findById(TautulliState.ID, TautulliState.class);
        return s == null ? TautulliState.NONE : s;
    }
}
