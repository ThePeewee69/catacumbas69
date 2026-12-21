package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.metadata.MetadataUnavailableException;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catasonarr.media.DiskScan;
import com.catacumbas69.catasonarr.metadata.ImdbSource;
import com.catacumbas69.catasonarr.metadata.TvMazeClient;
import com.catacumbas69.catasonarr.model.Series;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Refreshes the series' metadata every {@code catasonarr.metadata.refresh-interval} (12 h, as Sonarr), in this pod
 * (orch.md decision 109: one replica; run by System → Tasks' scheduler, decision 153). TVmaze's list of changed shows
 * lets it skip the series that did not change, so a refresh costs a few calls, not three per series. Every series'
 * folder is rescanned afterwards (orch.md decision 122).
 */
@Component
public class SeriesRefresher {

    private static final Logger LOG = LoggerFactory.getLogger(SeriesRefresher.class);
    private static final Duration WEEK = Duration.ofDays(7);

    private final SeriesService series;
    private final TvMazeClient tvmaze;
    private final DiskScan disk;
    private final Clock clock;
    private final ImdbSource imdb;
    private final ReentrantLock running = new ReentrantLock();

    /**
     * Creates the refresher.
     *
     * @param series the series
     * @param tvmaze TVmaze, for its list of changed shows
     * @param disk the rescan of every series' folder after the refresh, as Sonarr's "rescan after refresh: always"
     * @param clock the time
     * @param imdb IMDb, whose changes refresh a series too (orch.md decision 200)
     */
    public SeriesRefresher(SeriesService series, TvMazeClient tvmaze, DiskScan disk, Clock clock,
                           ImdbSource imdb) {
        this.series = series;
        this.tvmaze = tvmaze;
        this.disk = disk;
        this.clock = clock;
        this.imdb = imdb;
    }

    /**
     * The 12-hourly refresh: every series TVmaze changed since its last refresh, and every series not refreshed for
     * a week. System → Tasks (orch.md decision 153).
     *
     * @return what it did
     */
    public String scheduled() {
        int done = refreshAll(false, CatasonarrActor.SELF);
        return done < 0 ? "A refresh was already running" : done + " series refreshed";
    }

    /**
     * Refreshes every series; one refresh at a time.
     *
     * @param force refresh even the series TVmaze did not change
     * @param actor who asked
     * @return how many series were refreshed, or -1 when a refresh was already running
     */
    public int refreshAll(boolean force, String actor) {
        if (!running.tryLock()) {
            LOG.info("A refresh is already running; this one is skipped");
            return -1;
        }
        try {
            List<Series> all = series.all();
            Map<Integer, Long> changed = force || all.isEmpty() ? Map.of() : tvmaze.updates("week");
            Instant weekAgo = clock.instant().minus(WEEK);
            int done = 0;
            int failed = 0;
            for (Series s : all) {
                boolean stale = s.lastInfoSync() == null || s.lastInfoSync().isBefore(weekAgo);
                Long changedAt = changed.get(s.tvMazeId());
                boolean changedSince = !stale && changedAt != null
                        && Instant.ofEpochSecond(changedAt).isAfter(s.lastInfoSync());
                // IMDb's files changed it, or OMDb is due for a season airing (orch.md decision 200)
                if (force || stale || changedSince || imdb.wantsRefresh(s)) {
                    try {
                        series.refresh(s.id(), actor);
                        done++;
                    } catch (MetadataUnavailableException | DataAccessException | NotFoundException e) {
                        failed++;
                        LOG.warn("Series {} ({}) not refreshed: {}", s.title(), s.id(), e.getMessage());
                    }
                }
            }
            LOG.info("Refresh done: {} of {} series refreshed, {} failed", done, all.size(), failed);
            for (Series s : all) {
                try {
                    disk.rescan(series.get(s.id()), actor);
                } catch (RuntimeException e) {
                    LOG.warn("Series {} ({}) not rescanned: {}", s.title(), s.id(), e.getMessage());
                }
            }
            return done;
        } catch (MetadataUnavailableException | DataAccessException e) {
            LOG.warn("Refresh not done, trying again at the next one: {}", e.getMessage());
            return 0;
        } finally {
            running.unlock();
        }
    }
}
