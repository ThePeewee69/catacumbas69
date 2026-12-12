package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.model.ReleaseInfo;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catarr.service.Sequences;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.PendingRelease;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * Releases held back (orch.md decision 122), as Sonarr's pending releases: by a delay profile, or because no
 * download client could take them. The RSS sync and the queue's check grab them when they may go.
 *
 * <p>Each is told (decision 156): {@code pendingrelease.added} when it is held, {@code pendingrelease.removed} when it
 * goes ({@code grabbed}, {@code removed} from the queue, {@code expired}, {@code notHeldAgain} by the RSS sync, or
 * {@code seriesDeleted}). It keeps the flow it was held in, and its grab goes on in it. The RSS sync looks at every
 * held release again: it {@link #carry carries} them meanwhile, so one held again keeps its id's flow and the time it
 * was first held, and is not told again.
 */
@Service
public class PendingReleaseService {

    /** Sequence name. */
    public static final String SEQUENCE = "pendingrelease";

    /** Grabbed: this release, or another for its episodes. */
    public static final String REMOVED_GRABBED = "grabbed";
    /** Removed from the queue by someone. */
    public static final String REMOVED_MANUAL = "removed";
    /** Held too long and forgotten by the RSS sync. */
    public static final String REMOVED_EXPIRED = "expired";
    /** Looked at again by the RSS sync and no longer held. */
    public static final String REMOVED_NOT_HELD = "notHeldAgain";
    /** Its series was deleted. */
    public static final String REMOVED_SERIES = "seriesDeleted";

    private final MongoTemplate mongo;
    private final Sequences sequences;
    private final Library library;
    private final CatarrEvents events;
    private final Clock clock;
    private final Map<String, PendingRelease> carried = new ConcurrentHashMap<>();

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param sequences ids
     * @param library series and episodes, for the events' subject
     * @param events events
     * @param clock the time
     */
    public PendingReleaseService(MongoTemplate mongo, Sequences sequences, Library library, CatarrEvents events,
                                 Clock clock) {
        this.mongo = mongo;
        this.sequences = sequences;
        this.library = library;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Every pending release.
     *
     * @return the releases
     */
    public List<PendingRelease> all() {
        return mongo.findAll(PendingRelease.class);
    }

    /**
     * A pending release.
     *
     * @param id the id
     * @return the release
     */
    public PendingRelease get(int id) {
        PendingRelease p = mongo.findById(id, PendingRelease.class);
        if (p == null) {
            throw new NotFoundException("Pending release " + id);
        }
        return p;
    }

    /**
     * Holds a release back, unless it already is; told as {@code pendingrelease.added}, in the current flow (or a new
     * one), unless the RSS sync only looked at it again.
     *
     * @param seriesId the series
     * @param episodeIds its episodes
     * @param release the release
     * @param reason {@code delay}, {@code downloadClientUnavailable} or {@code fallback}
     * @param actor who searched
     * @return whether it was held now
     */
    public boolean add(int seriesId, List<Integer> episodeIds, ReleaseInfo release, String reason, String actor) {
        boolean known = mongo.exists(Query.query(Criteria.where("seriesId").is(seriesId).and("title")
                .is(release.title()).and("release.indexerId").is(release.indexerId())), PendingRelease.class);
        if (known) {
            return false;
        }
        PendingRelease before = carried.remove(key(seriesId, release.title(), release.indexerId()));
        String flow = before != null && before.trackingId() != null ? before.trackingId()
                : Flow.current() != null ? Flow.current() : Flow.newId();
        Instant added = before != null && before.added() != null ? before.added() : clock.instant();
        PendingRelease p = new PendingRelease(sequences.next(SEQUENCE), seriesId, episodeIds, release.title(), added,
                release, reason, flow);
        mongo.insert(p);
        if (before == null) {
            tell("added", p, Map.of(), actor);
        }
        return true;
    }

    /**
     * The flow of a held release, so its grab goes on in it.
     *
     * @param seriesId its series
     * @param title its name
     * @param indexerId its indexer
     * @return the flow's id, if it is held and has one
     */
    public Optional<String> flowOf(int seriesId, String title, int indexerId) {
        PendingRelease p = carried.get(key(seriesId, title, indexerId));
        if (p == null) {
            p = mongo.findOne(Query.query(Criteria.where("seriesId").is(seriesId).and("title").is(title)
                    .and("release.indexerId").is(indexerId)), PendingRelease.class);
        }
        return Optional.ofNullable(p).map(PendingRelease::trackingId);
    }

    /**
     * The oldest pending release of some episodes, for the delay.
     *
     * @param seriesId the series
     * @param episodeIds the episodes
     * @return the oldest, if any
     */
    public Optional<PendingRelease> oldest(int seriesId, Collection<Integer> episodeIds) {
        return mongo.find(Query.query(Criteria.where("seriesId").is(seriesId).and("episodeIds").in(episodeIds)),
                PendingRelease.class).stream()
                .min((a, b) -> a.release().publishDate().compareTo(b.release().publishDate()));
    }

    /**
     * Forgets pending releases, each told as {@code pendingrelease.removed} in its flow.
     *
     * @param ids the ids
     * @param reason why: {@link #REMOVED_MANUAL}, {@link #REMOVED_EXPIRED}, …
     * @param actor who
     */
    public void remove(Collection<Integer> ids, String reason, String actor) {
        if (ids.isEmpty()) {
            return;
        }
        Query query = Query.query(Criteria.where("id").in(ids));
        List<PendingRelease> gone = mongo.find(query, PendingRelease.class);
        mongo.remove(query, PendingRelease.class);
        gone.forEach(p -> tell("removed", p, Map.of("reason", reason), actor));
    }

    /**
     * Forgets the pending releases of some episodes, once one of them was grabbed; each told as
     * {@code pendingrelease.removed} ({@link #REMOVED_GRABBED}).
     *
     * @param seriesId the series
     * @param episodeIds the episodes
     * @param actor who grabbed
     */
    public void removeForEpisodes(int seriesId, Collection<Integer> episodeIds, String actor) {
        Query query = Query.query(Criteria.where("seriesId").is(seriesId).and("episodeIds").in(episodeIds));
        List<PendingRelease> gone = new ArrayList<>(mongo.find(query, PendingRelease.class));
        mongo.remove(query, PendingRelease.class);
        carried.values().stream().filter(p -> p.seriesId() == seriesId && p.episodeIds() != null
                && p.episodeIds().stream().anyMatch(episodeIds::contains)).toList().forEach(p -> {
                    carried.remove(key(p.seriesId(), p.title(), p.release().indexerId()));
                    gone.add(p);
                });
        gone.forEach(p -> tell("removed", p, Map.of("reason", REMOVED_GRABBED), actor));
    }

    /**
     * For the RSS sync: takes held releases out while it looks at them again, without telling; each held again keeps
     * its flow and when it was first held. {@link #endCarry} tells the others.
     *
     * @param held the releases looked at again
     */
    public void carry(Collection<PendingRelease> held) {
        if (held.isEmpty()) {
            return;
        }
        held.forEach(p -> carried.put(key(p.seriesId(), p.title(), p.release().indexerId()), p));
        mongo.remove(Query.query(Criteria.where("id").in(held.stream().map(PendingRelease::id).toList())),
                PendingRelease.class);
    }

    /**
     * After the RSS sync: the releases carried and not held again are told as {@code pendingrelease.removed}
     * ({@link #REMOVED_NOT_HELD}).
     *
     * @param actor who synced
     */
    public void endCarry(String actor) {
        List<PendingRelease> left = List.copyOf(carried.values());
        carried.clear();
        left.forEach(p -> tell("removed", p, Map.of("reason", REMOVED_NOT_HELD), actor));
    }

    /**
     * Forgets a series' pending releases.
     *
     * @param seriesId the series
     */
    public void deleteBySeries(int seriesId) {
        Query query = Query.query(Criteria.where("seriesId").is(seriesId));
        List<PendingRelease> gone = mongo.find(query, PendingRelease.class);
        mongo.remove(query, PendingRelease.class);
        gone.forEach(p -> tell("removed", p, Map.of("reason", REMOVED_SERIES), CatasonarrActor.SELF));
    }

    /** {@code pendingrelease.<action>}, in the release's flow; one held before flows gets one of its own. */
    private void tell(String action, PendingRelease p, Map<String, Object> extra, String actor) {
        ReleaseInfo r = p.release();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("pendingId", p.id());
        details.put("release", p.title());
        details.put("indexer", r == null ? null : r.indexer());
        details.put("size", r == null ? null : r.size());
        details.put("publishedDate", r == null || r.publishDate() == null ? null : r.publishDate().toString());
        details.put("infoUrl", r == null ? null : r.infoUrl());
        details.put("heldBecause", p.reason());
        details.put("heldAt", String.valueOf(p.added()));
        details.put("seriesId", p.seriesId());
        details.put("episodeIds", p.episodeIds());
        details.putAll(extra);
        List<Integer> episodeIds = p.episodeIds() == null ? List.of() : p.episodeIds();
        String subject = library.series(p.seriesId())
                .map(s -> FlowSubjects.subject(s.title(), library.episodes(episodeIds))).orElse(p.title());
        Flow.run(p.trackingId() != null ? p.trackingId() : Flow.newId(),
                () -> events.action("pendingrelease", action, subject, actor, details));
    }

    private static String key(int seriesId, String title, int indexerId) {
        return seriesId + "|" + indexerId + "|" + title;
    }
}
