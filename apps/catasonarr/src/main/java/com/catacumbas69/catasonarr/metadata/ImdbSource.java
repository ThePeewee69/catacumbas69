package com.catacumbas69.catasonarr.metadata;

import com.catacumbas69.catarr.imdb.ImdbDatasets;
import com.catacumbas69.catarr.imdb.ImdbWanted;
import com.catacumbas69.catarr.imdb.OmdbEpisode;
import com.catacumbas69.catarr.imdb.OmdbService;
import com.catacumbas69.catarr.model.ImdbTitle;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catasonarr.model.ImdbOverlay;
import com.catacumbas69.catasonarr.model.Series;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * IMDb as Catasonarr's second source (orch.md decision 200): joins IMDb's files and OMDb to what TVmaze says
 * ({@link ImdbMerge}) each time a series is added or refreshed, and keeps what came from IMDb in
 * {@code catasonarr_imdbseries}. It also says which series IMDb's files changed since, so the refresh reads them
 * again, and gives IMDb's files the series to read in full. A failure here never stops an add or a refresh: TVmaze's
 * values stay.
 */
@Service
public class ImdbSource implements ImdbWanted {

    private static final Logger LOG = LoggerFactory.getLogger(ImdbSource.class);
    /** How old OMDb's answer for a season airing may be. */
    private static final Duration AIRING = Duration.ofDays(1);
    /** How old for any other season: asked once, then kept. */
    private static final Duration AIRED = Duration.ofDays(3650);

    private final ImdbDatasets datasets;
    private final OmdbService omdb;
    private final MongoTemplate mongo;
    private final CatarrEvents events;
    private final Clock clock;

    /**
     * Creates the service.
     *
     * @param datasets IMDb's files
     * @param omdb OMDb
     * @param mongo MongoDB
     * @param events events
     * @param clock the time
     */
    public ImdbSource(ImdbDatasets datasets, OmdbService omdb, MongoTemplate mongo, CatarrEvents events,
                      Clock clock) {
        this.datasets = datasets;
        this.omdb = omdb;
        this.mongo = mongo;
        this.events = events;
        this.clock = clock;
    }

    /**
     * The series' IMDb ids: IMDb's files keep their episodes, ratings and names in full.
     *
     * @return the ids
     */
    @Override
    public Set<String> imdbIds() {
        return mongo.findDistinct(new Query(), "imdbId", Series.class, String.class).stream()
                .filter(id -> id != null && !id.isBlank()).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Joins IMDb to a series read from TVmaze, and keeps what came from IMDb.
     *
     * @param seriesId the series
     * @param tv what TVmaze (and TMDB) say
     * @return the series joined; TVmaze's as it was when IMDb cannot be read
     */
    public SeriesInfo apply(int seriesId, SeriesInfo tv) {
        String imdbId = tv.imdbId();
        if (imdbId == null || imdbId.isBlank()) {
            return tv;
        }
        try {
            ImdbOverlay before = overlay(seriesId);
            boolean imdbNumbering = before != null && before.numberedAsImdb();
            Optional<ImdbTitle> series = datasets.title(imdbId);
            List<ImdbTitle> episodes = datasets.episodes(imdbId);
            Map<Integer, List<OmdbEpisode>> seasons = omdbSeasons(imdbId, tv, episodes);
            ImdbMerge.Merged m = ImdbMerge.merge(tv, series.orElse(null), episodes, seasons, imdbNumbering);
            Instant now = clock.instant();
            mongo.save(new ImdbOverlay(seriesId, imdbId, before == null ? null : before.imdbNumbering(),
                    m.differingSeasons(), m.seriesFields(), m.episodes(), fingerprint(series.orElse(null), episodes),
                    now, omdb.configured() && !m.activeSeasons().isEmpty() ? now.plus(AIRING) : null));
            return m.info();
        } catch (RuntimeException e) {
            LOG.warn("IMDb not joined to {}, TVmaze's values kept: {}", tv.title(), e.getMessage());
            return tv;
        }
    }

    /**
     * Whether the series should be read again for IMDb: never joined, IMDb's files changed since, or a season
     * airing whose OMDb answer is a day old.
     *
     * @param s the series
     * @return {@code true} to refresh it
     */
    public boolean wantsRefresh(Series s) {
        if (s.imdbId() == null || s.imdbId().isBlank() || datasets.loading()) {
            return false;
        }
        try {
            ImdbOverlay o = overlay(s.id());
            if (o == null || !s.imdbId().equals(o.imdbId())) {
                return true;
            }
            if (o.nextCheck() != null && clock.instant().isAfter(o.nextCheck())) {
                return true;
            }
            String now = fingerprint(datasets.title(s.imdbId()).orElse(null), datasets.episodes(s.imdbId()));
            return !now.equals(o.fingerprint());
        } catch (RuntimeException e) {
            LOG.debug("IMDb not checked for {}: {}", s.title(), e.getMessage());
            return false;
        }
    }

    /**
     * What came from IMDb for a series.
     *
     * @param seriesId the series
     * @return it, or {@code null} when never joined
     */
    public ImdbOverlay overlay(int seriesId) {
        return mongo.findById(seriesId, ImdbOverlay.class);
    }

    /**
     * Numbers a series as IMDb, or as TVmaze again. Audited ({@code series.numberingChanged}); the caller refreshes
     * it so the numbering applies.
     *
     * @param s the series
     * @param imdb {@code true}: as IMDb
     * @param actor who
     */
    public void numbering(Series s, boolean imdb, String actor) {
        ImdbOverlay o = overlay(s.id());
        boolean was = o != null && o.numberedAsImdb();
        ImdbOverlay after = o == null ? new ImdbOverlay(s.id(), s.imdbId(), imdb, List.of(), List.of(), List.of(),
                null, null, null) : new ImdbOverlay(o.id(), o.imdbId(), imdb, o.differingSeasons(), o.seriesFields(),
                o.episodes(), o.fingerprint(), o.joinedAt(), o.nextCheck());
        mongo.save(after);
        events.change("series", "numberingChanged", s.title() + " (" + s.id() + ")", actor,
                Map.of("numbering", was ? "imdb" : "tvmaze"), Map.of("numbering", imdb ? "imdb" : "tvmaze"));
    }

    /**
     * Forgets a series deleted.
     *
     * @param seriesId the series
     */
    public void forget(int seriesId) {
        mongo.remove(Query.query(Criteria.where("id").is(seriesId)), ImdbOverlay.class);
    }

    /** OMDb's seasons: daily for those airing, once for the others; none without a key. */
    private Map<Integer, List<OmdbEpisode>> omdbSeasons(String imdbId, SeriesInfo tv, List<ImdbTitle> episodes) {
        Map<Integer, List<OmdbEpisode>> seasons = new LinkedHashMap<>();
        if (!omdb.configured()) {
            return seasons;
        }
        Set<Integer> numbers = new TreeSet<>(Comparator.reverseOrder());
        tv.episodes().stream().map(EpisodeInfo::seasonNumber).filter(n -> n > 0).forEach(numbers::add);
        episodes.stream().map(ImdbTitle::season).filter(n -> n != null && n > 0).forEach(numbers::add);
        Set<Integer> airing = Set.copyOf(ImdbMerge.merge(tv, null, episodes, Map.of(), false).activeSeasons());
        for (int n : numbers) {
            omdb.season(imdbId, n, airing.contains(n) ? AIRING : AIRED).ifPresent(list -> seasons.put(n, list));
        }
        return seasons;
    }

    /** What IMDb's files say of a series, in short: votes left out, as they change every day. */
    static String fingerprint(ImdbTitle series, List<ImdbTitle> episodes) {
        StringBuilder text = new StringBuilder();
        if (series != null) {
            text.append(series.title()).append('|').append(series.startYear()).append('|').append(series.endYear())
                    .append('|').append(series.runtime()).append('|').append(series.genres()).append('|')
                    .append(series.rating());
        }
        episodes.stream().sorted(Comparator.comparing(ImdbTitle::id)).forEach(e -> text.append(';').append(e.id())
                .append('|').append(e.season()).append('|').append(e.episode()).append('|').append(e.title())
                .append('|').append(e.runtime()).append('|').append(e.rating()));
        return Integer.toHexString(text.toString().hashCode()) + "-" + episodes.size();
    }
}
