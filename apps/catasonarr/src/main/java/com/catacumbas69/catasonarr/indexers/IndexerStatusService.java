package com.catacumbas69.catasonarr.indexers;

import com.catacumbas69.catasonarr.model.Indexer;
import com.catacumbas69.catasonarr.model.IndexerStatus;
import com.catacumbas69.catasonarr.service.CatasonarrEvents;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * The indexers' health (orch.md decisions 131 and 134), as Sonarr's {@code IndexerStatusService}: each failure in a row
 * keeps the indexer out of the searches and the RSS sync a little longer (1 min, 5, 10, 15, 30 min, 1 h, 2, 4, 8,
 * 12 h, then a day); when Prowlarr answers that it disabled the indexer ("Indexer is disabled till …"), Catasonarr
 * waits at least as long. A success forgets the failures. A test keeps its result and time, and decides when the
 * indexer is asked: at once when it passed; when it failed, Prowlarr's date or an hour. Kept in memory and in MongoDB
 * ({@code catasonarr_indexerstatus}), so a restart does not forget them.
 */
@Service
public class IndexerStatusService {

    private static final Logger LOG = LoggerFactory.getLogger(IndexerStatusService.class);

    /** Sonarr's escalation, in seconds, by failures in a row. */
    static final long[] PERIODS = {0, 60, 300, 600, 900, 1800, 3600, 7200, 14400, 28800, 43200, 86400};

    private static final Pattern DISABLED_TILL = Pattern.compile(
            "disabled till (\\d{1,2})/(\\d{1,2})/(\\d{4}) (\\d{1,2}):(\\d{2}):(\\d{2})");

    private final MongoTemplate mongo;
    private final Clock clock;
    private final ZoneId prowlarrZone;
    private final Map<Integer, IndexerStatus> statuses = new ConcurrentHashMap<>();
    private volatile boolean loaded;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param clock the time
     * @param prowlarrZone the time zone of Prowlarr's messages (its pod's {@code TZ})
     */
    public IndexerStatusService(MongoTemplate mongo, Clock clock,
                                @Value("${catasonarr.indexers.prowlarr-time-zone:Europe/Lisbon}") String prowlarrZone) {
        this.mongo = mongo;
        this.clock = clock;
        this.prowlarrZone = ZoneId.of(prowlarrZone);
    }

    /**
     * Every indexer that failed, the last failure first.
     *
     * @return the statuses
     */
    public List<IndexerStatus> all() {
        return statuses().values().stream().sorted(Comparator.comparing(IndexerStatus::indexerId)).toList();
    }

    /**
     * An indexer's health.
     *
     * @param indexerId the indexer
     * @return its status, if it has one
     */
    public Optional<IndexerStatus> get(int indexerId) {
        return Optional.ofNullable(statuses().get(indexerId));
    }

    /**
     * Whether an indexer may be asked (decision 136): its last test passed and no search failure keeps it out.
     *
     * @param indexerId the indexer
     * @return whether it may
     */
    public boolean usable(int indexerId) {
        IndexerStatus s = statuses().get(indexerId);
        return s != null && Boolean.TRUE.equals(s.lastTestPassed()) && disabled(indexerId).isEmpty();
    }

    /**
     * Whether an indexer's test failed and its time to be tried again has come (decision 136).
     *
     * @param indexerId the indexer
     * @return whether to test it again
     */
    public boolean dueForRetest(int indexerId) {
        IndexerStatus s = statuses().get(indexerId);
        return s != null && Boolean.FALSE.equals(s.lastTestPassed())
                && (s.disabledTill() == null || !s.disabledTill().isAfter(clock.instant()));
    }

    /**
     * Whether an indexer was ever tested (a new one is tested within a minute, decision 134).
     *
     * @param indexerId the indexer
     * @return whether it was
     */
    public boolean tested(int indexerId) {
        IndexerStatus s = statuses().get(indexerId);
        return s != null && s.lastTest() != null;
    }

    /**
     * The status of an indexer kept out now.
     *
     * @param indexerId the indexer
     * @return its status, while it is disabled
     */
    public Optional<IndexerStatus> disabled(int indexerId) {
        IndexerStatus s = statuses().get(indexerId);
        Instant now = clock.instant();
        return s != null && s.disabledTill() != null && s.disabledTill().isAfter(now) ? Optional.of(s)
                : Optional.empty();
    }

    /**
     * An indexer answered a search: its failures are forgotten (its last test is kept).
     *
     * @param indexerId the indexer
     */
    public void success(int indexerId) {
        IndexerStatus old = statuses().get(indexerId);
        if (old == null || old.escalationLevel() == 0 && old.disabledTill() == null) {
            return;
        }
        if (old.lastTest() == null) {
            statuses().remove(indexerId);
            try {
                mongo.remove(Query.query(Criteria.where("indexerId").is(indexerId)), IndexerStatus.class);
            } catch (RuntimeException e) {
                LOG.warn("The status of indexer {} was not forgotten in MongoDB: {}", indexerId, e.getMessage());
            }
            return;
        }
        keep(new IndexerStatus(indexerId, 0, null, null, null, null, old.lastTest(), old.lastTestPassed(),
                old.lastTestMessage()));
    }

    /**
     * An indexer failed in a search or the RSS sync: it is kept out a little longer than the last time, and at least
     * as long as Prowlarr disabled it.
     *
     * @param indexerId the indexer
     * @param message why
     * @return its status now
     */
    public IndexerStatus failure(int indexerId, String message) {
        Instant now = clock.instant();
        IndexerStatus old = statuses().get(indexerId);
        int level = old == null ? 1 : Math.min(old.escalationLevel() + 1, PERIODS.length - 1);
        Instant till = now.plusSeconds(PERIODS[level]);
        Instant prowlarr = prowlarrTill(message, now);
        if (prowlarr != null && prowlarr.isAfter(till)) {
            till = prowlarr;
        }
        IndexerStatus s = new IndexerStatus(indexerId, level,
                old == null || old.initialFailure() == null ? now : old.initialFailure(), now, till, message,
                old == null ? null : old.lastTest(), old == null ? null : old.lastTestPassed(),
                old == null ? null : old.lastTestMessage());
        keep(s);
        return s;
    }

    /**
     * An indexer was tested (decision 134): the result and its time are kept, and it decides when the indexer is
     * asked: at once when it passed; when it failed, when Prowlarr said it disabled it, else in {@code failedFor}.
     *
     * @param indexerId the indexer
     * @param passed whether the test passed
     * @param message why it failed
     * @param failedFor how long one that failed without Prowlarr's date is left out
     * @return its status now
     */
    public IndexerStatus tested(int indexerId, boolean passed, String message, Duration failedFor) {
        Instant now = clock.instant();
        IndexerStatus s;
        if (passed) {
            s = new IndexerStatus(indexerId, 0, null, null, null, null, now, true, null);
        } else {
            Instant prowlarr = prowlarrTill(message, now);
            s = new IndexerStatus(indexerId, 1, now, now, prowlarr != null ? prowlarr : now.plus(failedFor), message,
                    now, false, message);
        }
        keep(s);
        return s;
    }

    private void keep(IndexerStatus s) {
        statuses().put(s.indexerId(), s);
        try {
            mongo.save(s);
        } catch (RuntimeException e) {
            LOG.warn("The status of indexer {} was not kept in MongoDB: {}", s.indexerId(), e.getMessage());
        }
    }

    /**
     * Forgets a deleted indexer.
     *
     * @param change a change in Catasonarr
     */
    @EventListener
    public void changed(CatasonarrEvents.Changed change) {
        if ("indexer".equals(change.entity()) && "deleted".equals(change.action())) {
            // The event does not say which one: those no longer among the indexers are forgotten
            Set<Integer> still = mongo.findAll(Indexer.class).stream().map(Indexer::id).collect(Collectors.toSet());
            statuses().keySet().stream().filter(id -> !still.contains(id)).toList().forEach(this::forget);
        }
    }

    /**
     * When Prowlarr says until when it disabled the indexer ({@code Indexer is disabled till 12/02/2026 00:52:17},
     * month first, in its pod's time zone); at most a day ahead.
     *
     * @param message the error
     * @param now the time now
     * @return the moment, or null when the message has none or it is past
     */
    Instant prowlarrTill(String message, Instant now) {
        if (message == null) {
            return null;
        }
        Matcher m = DISABLED_TILL.matcher(message);
        if (!m.find()) {
            return null;
        }
        try {
            Instant till = LocalDateTime.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(1)),
                    Integer.parseInt(m.group(2)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)),
                    Integer.parseInt(m.group(6))).atZone(prowlarrZone).toInstant();
            if (!till.isAfter(now)) {
                return null;
            }
            Instant most = now.plus(Duration.ofDays(1));
            return till.isAfter(most) ? most : till;
        } catch (DateTimeException e) {
            return null;
        }
    }

    private void forget(int indexerId) {
        statuses().remove(indexerId);
        try {
            mongo.remove(Query.query(Criteria.where("indexerId").is(indexerId)), IndexerStatus.class);
        } catch (RuntimeException e) {
            LOG.warn("The status of indexer {} was not forgotten in MongoDB: {}", indexerId, e.getMessage());
        }
    }

    private Map<Integer, IndexerStatus> statuses() {
        if (!loaded) {
            synchronized (this) {
                if (!loaded) {
                    try {
                        mongo.findAll(IndexerStatus.class).forEach(s -> statuses.putIfAbsent(s.indexerId(), s));
                        loaded = true;
                    } catch (RuntimeException e) {
                        LOG.warn("The indexers' statuses were not read from MongoDB: {}", e.getMessage());
                    }
                }
            }
        }
        return statuses;
    }
}
