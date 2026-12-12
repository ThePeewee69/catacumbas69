package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catasonarr.controller.SonarrResources;
import com.catacumbas69.catasonarr.dto.SeriesResource;
import com.catacumbas69.catasonarr.model.Series;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The list of every series with its statistics, as {@code GET /api/v3/series} answers it, kept in memory (orch.md
 * decision 128): made when Catasonarr starts, made again in the background after any change to series, episodes or
 * their files, and every 10 minutes (episodes that aired since count). A change while it is being made is never
 * lost: the list made then is thrown away.
 */
@Component
public class SeriesListCache {

    /** The entities whose changes change the list. */
    static final Set<String> CHANGING = Set.of("series", "episode", "episodefile", "import");

    private static final Logger LOG = LoggerFactory.getLogger(SeriesListCache.class);

    private final SeriesService series;
    private final EpisodeService episodes;
    private final AtomicLong generation = new AtomicLong();
    private final ReentrantLock making = new ReentrantLock();
    private final ExecutorService background = Executors.newSingleThreadExecutor(Thread.ofVirtual()
            .name("series-list").factory());
    private volatile List<SeriesResource> list;

    /**
     * Creates the cache.
     *
     * @param series the series
     * @param episodes their statistics
     */
    public SeriesListCache(SeriesService series, EpisodeService episodes) {
        this.series = series;
        this.episodes = episodes;
    }

    /**
     * Every series, from memory; made now when there is none yet.
     *
     * @return the list
     */
    public List<SeriesResource> get() {
        List<SeriesResource> kept = list;
        return kept != null ? kept : make();
    }

    /**
     * Throws the list away after a change, and makes it again in the background.
     *
     * @param changed what changed
     */
    @EventListener
    public void changed(CatarrEvents.Changed changed) {
        if (CHANGING.contains(changed.entity())) {
            invalidate();
        }
    }

    /**
     * When Catasonarr starts, and every 10 minutes (System → Tasks, orch.md decision 153): the list is made again in
     * the background.
     *
     * @return what it did
     */
    @EventListener(ApplicationReadyEvent.class)
    public String warm() {
        invalidate();
        return "The list of series is being made again";
    }

    private void invalidate() {
        generation.incrementAndGet();
        list = null;
        background.submit(() -> {
            try {
                make();
            } catch (RuntimeException e) {
                LOG.warn("The list of series was not made: {}", e.getMessage());
            }
        });
    }

    private List<SeriesResource> make() {
        making.lock();
        try {
            List<SeriesResource> kept = list;
            if (kept != null) {
                return kept;
            }
            long at = generation.get();
            List<Series> all = series.all();
            Map<Integer, Map<Integer, Statistics>> stats = episodes.statistics(null);
            List<SeriesResource> made = all.stream().map(s -> SonarrResources.series(s, stats.get(s.id()))).toList();
            if (generation.get() == at) {
                list = made;
            }
            return made;
        } finally {
            making.unlock();
        }
    }
}
