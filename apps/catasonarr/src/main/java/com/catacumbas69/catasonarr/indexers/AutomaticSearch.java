package com.catacumbas69.catasonarr.indexers;

import com.catacumbas69.catarr.indexers.IndexerService;
import com.catacumbas69.catarr.indexers.IndexerStatusService;
import com.catacumbas69.catarr.indexers.TorznabClient;
import com.catacumbas69.catarr.model.Indexer;
import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.model.ReleaseInfo;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.DownloadDecision;
import com.catacumbas69.catasonarr.decision.DownloadDecisionMaker;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.decision.Upgradable;
import com.catacumbas69.catasonarr.download.DecisionProcessor;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.PendingRelease;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.model.Settings;
import com.catacumbas69.catasonarr.service.CatasonarrActor;
import com.catacumbas69.catasonarr.service.EpisodeFileService;
import com.catacumbas69.catasonarr.service.PendingReleaseService;
import com.catacumbas69.catasonarr.service.SettingsService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Sonarr's searches and its RSS sync (orch.md decision 122): {@code RssSync} every
 * {@link Settings#rssSyncInterval()} minutes (15 by default) and on demand, {@code SeriesSearch},
 * {@code SeasonSearch}, {@code EpisodeSearch}, {@code MissingEpisodeSearch} and {@code CutoffUnmetEpisodeSearch}.
 * Each grabs the best release of each episode and holds back the delayed ones. The RSS sync also looks again at
 * the releases held back, and forgets those two weeks old.
 */
@Service
public class AutomaticSearch {

    private static final Logger LOG = LoggerFactory.getLogger(AutomaticSearch.class);
    private static final Duration PENDING_KEPT = Duration.ofDays(14);

    /**
     * What a search or a sync did.
     *
     * @param releases releases looked at
     * @param grabbed releases grabbed
     * @param pending releases held back
     */
    public record Result(int releases, List<String> grabbed, List<String> pending) {

        /**
         * Sonarr's message for it.
         *
         * @return e.g. {@code 200 releases, 1 grabbed, 0 pending}
         */
        public String message() {
            return releases + " releases, " + grabbed.size() + " grabbed, " + pending.size() + " pending";
        }
    }

    private final IndexerService indexers;
    private final TorznabClient torznab;
    private final ReleaseSearchService search;
    private final DownloadDecisionMaker decisions;
    private final DecisionProcessor processor;
    private final PendingReleaseService pending;
    private final Library library;
    private final EpisodeFileService files;
    private final CustomFormatCalculator formats;
    private final SettingsService settings;
    private final CatarrEvents events;
    private final Clock clock;
    private final IndexerStatusService status;
    private final AtomicBoolean syncing = new AtomicBoolean();
    private volatile Instant lastSync = Instant.EPOCH;

    /**
     * Creates the service.
     *
     * @param indexers the indexers
     * @param torznab the feeds
     * @param search the searches
     * @param decisions the decision maker
     * @param processor what grabs and holds back
     * @param pending held-back releases
     * @param library the series and episodes
     * @param files the episodes' files
     * @param formats custom formats
     * @param settings the settings
     * @param events events
     * @param clock the time
     * @param status the indexers that failed lately
     */
    public AutomaticSearch(IndexerService indexers, TorznabClient torznab, ReleaseSearchService search,
                           DownloadDecisionMaker decisions, DecisionProcessor processor, PendingReleaseService pending,
                           Library library, EpisodeFileService files, CustomFormatCalculator formats,
                           SettingsService settings, CatarrEvents events, Clock clock,
                           IndexerStatusService status) {
        this.status = status;
        this.indexers = indexers;
        this.torznab = torznab;
        this.search = search;
        this.decisions = decisions;
        this.processor = processor;
        this.pending = pending;
        this.library = library;
        this.files = files;
        this.formats = formats;
        this.settings = settings;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Runs the RSS sync when its interval has passed (checked every minute; System → Tasks, orch.md decision 153).
     * A failure is thrown: the task's run keeps it, and it is tried again in a minute.
     *
     * @return what it did, or {@code null} when it was not due
     */
    public String tick() {
        int interval = settings.get().rssSyncInterval();
        if (interval > 0 && lastSync.plus(interval, ChronoUnit.MINUTES).isBefore(clock.instant())) {
            Result r = rssSync(CatasonarrActor.SELF);
            return r == null ? "A sync was already running" : r.message();
        }
        return null;
    }

    /**
     * Reads every RSS indexer's newest releases, plus those held back, and grabs what is wanted.
     *
     * @param actor who asked
     * @return what it did, or {@code null} when a sync was already running
     */
    public Result rssSync(String actor) {
        if (!syncing.compareAndSet(false, true)) {
            return null;
        }
        try {
            lastSync = clock.instant();
            List<ReleaseInfo> releases = new ArrayList<>();
            // Only the indexers whose last test passed, and that no failure keeps out (decisions 131 and 136)
            for (Indexer indexer : indexers.all().stream().filter(Indexer::enableRss)
                    .filter(i -> status.usable(i.id())).toList()) {
                try {
                    releases.addAll(torznab.rss(indexer));
                    status.success(indexer.id());
                } catch (RuntimeException e) {
                    status.failure(indexer.id(), e.getMessage());
                    LOG.warn("RSS of {} failed: {}", indexer.name(), e.getMessage());
                }
            }
            Instant forget = clock.instant().minus(PENDING_KEPT);
            List<PendingRelease> held = pending.all();
            pending.remove(held.stream().filter(p -> p.added().isBefore(forget)).map(PendingRelease::id).toList(),
                    PendingReleaseService.REMOVED_EXPIRED, actor);
            List<String> known = releases.stream().map(ReleaseInfo::guid).toList();
            List<PendingRelease> stillHeld = held.stream().filter(p -> !p.added().isBefore(forget)).toList();
            stillHeld.stream().map(PendingRelease::release).filter(r -> !known.contains(r.guid()))
                    .forEach(releases::add);
            // Held again, a release keeps its flow and when it was first held; told only if it goes (decision 156)
            pending.carry(stillHeld);
            Result result;
            try {
                result = process(decisions.rss(releases), releases.size(), actor);
            } finally {
                pending.endCarry(actor);
            }
            events.action("rss", "synced", "RSS sync", actor, details(result));
            LOG.info("RSS sync: {}", result.message());
            return result;
        } finally {
            syncing.set(false);
        }
    }

    /**
     * Searches for episodes.
     *
     * @param episodeIds the episodes
     * @param actor who asked
     * @return what it did
     */
    public Result episodeSearch(List<Integer> episodeIds, String actor) {
        List<DownloadDecision> all = new ArrayList<>();
        for (int id : episodeIds) {
            all.addAll(search.episodeSearch(id, true, false));
        }
        return process(all, all.size(), actor);
    }

    /**
     * Searches for a season.
     *
     * @param seriesId the series
     * @param seasonNumber the season
     * @param actor who asked
     * @return what it did
     */
    public Result seasonSearch(int seriesId, int seasonNumber, String actor) {
        return seasonSearch(seriesId, seasonNumber, true, actor);
    }

    /**
     * Searches for a season, upgrades or not (orch.md decision 161).
     *
     * @param seriesId the series
     * @param seasonNumber the season
     * @param upgrades also releases that replace files already there; else only what is missing
     * @param actor who asked
     * @return what it did
     */
    public Result seasonSearch(int seriesId, int seasonNumber, boolean upgrades, String actor) {
        List<DownloadDecision> found = search.seasonSearch(seriesId, seasonNumber, true, true, false);
        List<DownloadDecision> all = upgrades ? found : onlyMissing(found, missingIds(seriesId, seasonNumber));
        return process(all, found.size(), actor);
    }

    /**
     * Searches every monitored season of a series, as Sonarr's {@code SeriesSearch}.
     *
     * @param seriesId the series
     * @param userInvoked asked by someone
     * @param actor who asked
     * @return what it did
     */
    public Result seriesSearch(int seriesId, boolean userInvoked, String actor) {
        return seriesSearch(seriesId, userInvoked, true, actor);
    }

    /**
     * Searches every monitored season of a series, upgrades or not (orch.md decision 161: the page asks, only what
     * is missing by default).
     *
     * @param seriesId the series
     * @param userInvoked asked by someone
     * @param upgrades also releases that replace files already there; else only what is missing
     * @param actor who asked
     * @return what it did
     */
    public Result seriesSearch(int seriesId, boolean userInvoked, boolean upgrades, String actor) {
        Series series = library.series(seriesId).orElseThrow(() -> new NotFoundException("Series " + seriesId));
        List<DownloadDecision> found = new ArrayList<>();
        series.seasons().stream().filter(s -> s.monitored()).sorted(Comparator.comparingInt(s -> s.seasonNumber()))
                .forEach(s -> found.addAll(search.seasonSearch(seriesId, s.seasonNumber(), true, userInvoked,
                        false)));
        List<DownloadDecision> all = upgrades ? found : onlyMissing(found, missingIds(seriesId, null));
        return process(all, found.size(), actor);
    }

    /** A series' episodes without a file, of one season or all. */
    private Set<Integer> missingIds(int seriesId, Integer seasonNumber) {
        Map<Integer, EpisodeFile> withFiles = files.byEpisode(List.of(seriesId));
        return library.episodes(seriesId).stream()
                .filter(e -> seasonNumber == null || e.seasonNumber() == seasonNumber)
                .map(Episode::id).filter(id -> !withFiles.containsKey(id)).collect(Collectors.toSet());
    }

    /**
     * Searches the monitored, aired episodes without a file, of a series or of all, as Sonarr's
     * {@code MissingEpisodeSearch}: a season search where two or more of a season are missing, else an episode
     * search. Only what is missing is grabbed (orch.md decision 141): a release is taken only when every episode it
     * holds is missing, so a season pack that would also replace files already there is left out, and the missing
     * episodes no release found covers are then searched one by one.
     *
     * @param seriesId the series, or {@code null} for all
     * @param actor who asked
     * @return what it did
     */
    public Result missingSearch(Integer seriesId, String actor) {
        return missingSearch(seriesId, null, actor);
    }

    /**
     * Searches the missing episodes of a series, or of one of its seasons (orch.md decision 141).
     *
     * @param seriesId the series, or {@code null} for all
     * @param seasonNumber only this season (with a series), or {@code null}
     * @param actor who asked
     * @return what it did
     */
    public Result missingSearch(Integer seriesId, Integer seasonNumber, String actor) {
        List<Series> series = seriesId == null ? library.allSeries()
                : List.of(library.series(seriesId).orElseThrow(() -> new NotFoundException("Series " + seriesId)));
        return missingOf(series, seasonNumber, actor);
    }

    /**
     * Searches the missing episodes of some series: Wanted's Search all with its filter by name (orch.md decision
     * 158).
     *
     * @param seriesIds the series; those not in the library are left out
     * @param actor who asked
     * @return what it did
     */
    public Result missingSearchIn(Collection<Integer> seriesIds, String actor) {
        Set<Integer> wanted = Set.copyOf(seriesIds);
        return missingOf(library.allSeries().stream().filter(s -> wanted.contains(s.id())).toList(), null, actor);
    }

    private Result missingOf(List<Series> series, Integer seasonNumber, String actor) {
        Instant now = clock.instant();
        List<DownloadDecision> all = new ArrayList<>();
        for (Series s : series.stream().filter(Series::monitored).toList()) {
            Map<Integer, EpisodeFile> withFiles = files.byEpisode(List.of(s.id()));
            Map<Integer, List<Episode>> missing = library.episodes(s.id()).stream()
                    .filter(Episode::monitored).filter(e -> e.airDateUtc() != null && e.airDateUtc().isBefore(now))
                    .filter(e -> !withFiles.containsKey(e.id()))
                    .filter(e -> seasonNumber == null || e.seasonNumber() == seasonNumber)
                    .filter(e -> s.seasons().stream().anyMatch(x -> x.seasonNumber() == e.seasonNumber()
                            && x.monitored()))
                    .collect(Collectors.groupingBy(Episode::seasonNumber, LinkedHashMap::new, Collectors.toList()));
            missing.forEach((season, episodes) -> all.addAll(missingOfSeason(s, season, episodes)));
        }
        return process(all, all.size(), actor);
    }

    /** A season's missing episodes: its pack when every episode in it is missing, else each episode by itself. */
    private List<DownloadDecision> missingOfSeason(Series s, int season, List<Episode> episodes) {
        Set<Integer> wanted = episodes.stream().map(Episode::id).collect(Collectors.toSet());
        List<DownloadDecision> found = new ArrayList<>();
        if (episodes.size() > 1 && !"daily".equals(s.seriesType())) {
            found.addAll(onlyMissing(search.seasonSearch(s.id(), season, true, false, false), wanted));
        }
        Set<Integer> covered = found.stream().filter(DownloadDecision::approved)
                .flatMap(d -> d.remoteEpisode().episodeIds().stream()).collect(Collectors.toSet());
        episodes.stream().filter(e -> !covered.contains(e.id()))
                .forEach(e -> found.addAll(onlyMissing(search.episodeSearch(e.id(), false, false), wanted)));
        return found;
    }

    /** The releases whose every episode is missing: nothing already on disk is replaced. */
    private static List<DownloadDecision> onlyMissing(List<DownloadDecision> found, Set<Integer> wanted) {
        return found.stream().filter(d -> {
            List<Integer> ids = d.remoteEpisode().episodeIds();
            return !ids.isEmpty() && wanted.containsAll(ids);
        }).toList();
    }

    /**
     * Searches the monitored episodes whose file is below the profile's cutoff, as Sonarr's
     * {@code CutoffUnmetEpisodeSearch}.
     *
     * @param actor who asked
     * @return what it did
     */
    public Result cutoffUnmetSearch(String actor) {
        return cutoffUnmetSearch(null, actor);
    }

    /**
     * Searches for better releases of one series' monitored episodes whose file has not met the cutoff (a search
     * asked when the series is added).
     *
     * @param seriesId the series, or {@code null} for all
     * @param actor who asked
     * @return what it did
     */
    public Result cutoffUnmetSearch(Integer seriesId, String actor) {
        return cutoffUnmetOf(library.allSeries().stream().filter(x -> seriesId == null || x.id() == seriesId)
                .toList(), actor);
    }

    /**
     * Searches for better releases of some series' monitored episodes whose file has not met the cutoff: Wanted's
     * Search all with its filter by name (orch.md decision 158).
     *
     * @param seriesIds the series; those not in the library are left out
     * @param actor who asked
     * @return what it did
     */
    public Result cutoffUnmetSearchIn(Collection<Integer> seriesIds, String actor) {
        Set<Integer> wanted = Set.copyOf(seriesIds);
        return cutoffUnmetOf(library.allSeries().stream().filter(s -> wanted.contains(s.id())).toList(), actor);
    }

    private Result cutoffUnmetOf(List<Series> series, String actor) {
        List<DownloadDecision> all = new ArrayList<>();
        for (Series s : series.stream().filter(Series::monitored).toList()) {
            QualityProfile profile = library.profile(s);
            if (profile == null) {
                continue;
            }
            Map<Integer, EpisodeFile> withFiles = files.byEpisode(List.of(s.id()));
            for (Episode e : library.episodes(s.id()).stream().filter(Episode::monitored).toList()) {
                EpisodeFile f = withFiles.get(e.id());
                if (f != null && Upgradable.cutoffNotMet(profile, f.quality(), formats.forFile(f, s), null)) {
                    // Asked for (Wanted, or when added): it may upgrade, whatever the series says (decision 161)
                    all.addAll(search.episodeSearch(e.id(), true, false));
                }
            }
        }
        return process(all, all.size(), actor);
    }

    private Result process(List<DownloadDecision> all, int releases, String actor) {
        DecisionProcessor.Result r = processor.process(all, actor);
        return new Result(releases, r.grabbed(), r.pending());
    }

    private static Map<String, Object> details(Result r) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("releases", r.releases());
        d.put("grabbed", r.grabbed());
        d.put("pending", r.pending());
        return d;
    }
}
