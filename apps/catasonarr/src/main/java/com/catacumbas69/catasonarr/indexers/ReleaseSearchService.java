package com.catacumbas69.catasonarr.indexers;

import com.catacumbas69.catarr.indexers.IndexerService;
import com.catacumbas69.catarr.indexers.IndexerStatusService;
import com.catacumbas69.catarr.indexers.TorznabClient;
import com.catacumbas69.catarr.model.Indexer;
import com.catacumbas69.catarr.model.IndexerStatus;
import com.catacumbas69.catarr.model.ReleaseInfo;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catasonarr.decision.DownloadDecision;
import com.catacumbas69.catasonarr.decision.DownloadDecisionMaker;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.decision.SearchCriteria;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.SeriesNames;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Searches the indexers, as Sonarr's {@code ReleaseSearchService} and {@code NewznabRequestGenerator} (GPL-3.0,
 * orch.md decision 122): a single episode ({@code season} and {@code ep}), a season, a daily episode (the date as
 * season and month/day), an anime episode (its absolute number) or a special (its title); by TheTVDB's, IMDb's and
 * TVmaze's ids when the feed supports them, else by title. Every indexer at once, each on a virtual thread; those
 * that failed lately are not asked, and the interactive search waits for the others at most 45 s (decision 131).
 */
@Service
public class ReleaseSearchService implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ReleaseSearchService.class);
    private static final int MAX_PAGES = 10;

    private final IndexerService indexers;
    private final TorznabClient torznab;
    private final DownloadDecisionMaker decisions;
    private final Library library;
    private final IndexerStatusService status;
    private final Duration interactiveLimit;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * How an indexer answered a search (orch.md decision 131).
     *
     * @param indexerId the indexer
     * @param name its name
     * @param state {@code ok}, {@code failed}, {@code timedOut} (the interactive search did not wait longer) or
     *              {@code disabled} (not asked: it failed lately)
     * @param releases releases it gave
     * @param message why it failed or was not asked
     * @param disabledTill when it is asked again, when it is kept out
     * @param millis how long it took to answer or fail, when it did
     */
    public record IndexerOutcome(int indexerId, String name, String state, int releases, String message,
                                 Instant disabledTill, Long millis) {

        /**
         * An answer without its time.
         *
         * @param indexerId the indexer
         * @param name its name
         * @param state its state
         * @param releases releases it gave
         * @param message why it failed or was not asked
         * @param disabledTill when it is asked again
         */
        public IndexerOutcome(int indexerId, String name, String state, int releases, String message,
                              Instant disabledTill) {
            this(indexerId, name, state, releases, message, disabledTill, null);
        }
    }

    /**
     * A search's decisions, and how each indexer answered.
     *
     * @param decisions the decisions
     * @param indexers each indexer's answer
     */
    public record Search(List<DownloadDecision> decisions, List<IndexerOutcome> indexers) {
    }

    private record Fetched(List<ReleaseInfo> releases, IndexerOutcome outcome) {
    }

    /** Follows a search while it runs (orch.md decision 133): the page shows each indexer as it answers. */
    public interface Progress {

        /** No one follows. */
        Progress NONE = new Progress() {
        };

        /**
         * The indexers asked (state {@code searching}) and those not asked ({@code disabled}).
         *
         * @param indexers each indexer
         */
        default void started(List<IndexerOutcome> indexers) {
        }

        /**
         * An indexer answered, failed or was given up.
         *
         * @param answer its answer
         */
        default void answered(IndexerOutcome answer) {
        }

        /**
         * Whether the person asked to stop waiting: the search decides on what came.
         *
         * @return whether to stop
         */
        default boolean stopped() {
            return false;
        }
    }

    /**
     * Creates the service.
     *
     * @param indexers the indexers
     * @param torznab the feeds
     * @param decisions the decision maker
     * @param library the series and episodes
     * @param status the indexers that failed lately
     * @param interactiveLimit how long the interactive search waits for the indexers, in all
     */
    public ReleaseSearchService(IndexerService indexers, TorznabClient torznab, DownloadDecisionMaker decisions,
                                Library library, IndexerStatusService status,
                                @Value("${catasonarr.search.interactive-limit:45s}") Duration interactiveLimit) {
        this.indexers = indexers;
        this.torznab = torznab;
        this.decisions = decisions;
        this.library = library;
        this.status = status;
        this.interactiveLimit = interactiveLimit;
    }

    /**
     * Searches for one episode.
     *
     * @param episodeId the episode
     * @param userInvoked asked by someone
     * @param interactive the interactive search (every indexer with interactive search on)
     * @return the decisions
     */
    public List<DownloadDecision> episodeSearch(int episodeId, boolean userInvoked, boolean interactive) {
        return episode(episodeId, userInvoked, interactive).decisions();
    }

    /**
     * Searches for one episode, saying how each indexer answered.
     *
     * @param episodeId the episode
     * @param userInvoked asked by someone
     * @param interactive the interactive search
     * @return the decisions and the indexers' answers
     */
    public Search episode(int episodeId, boolean userInvoked, boolean interactive) {
        return episode(episodeId, userInvoked, interactive, Progress.NONE, null);
    }

    /**
     * Searches for one episode, followed while it runs.
     *
     * @param episodeId the episode
     * @param userInvoked asked by someone
     * @param interactive the interactive search
     * @param progress who follows it
     * @param term what to ask the indexers for instead, as written (decision 181), or {@code null}
     * @return the decisions and the indexers' answers
     */
    public Search episode(int episodeId, boolean userInvoked, boolean interactive, Progress progress, String term) {
        Episode episode = library.episodes(List.of(episodeId)).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Episode " + episodeId));
        Series series = library.series(episode.seriesId()).orElseThrow(() -> new NotFoundException("Series "
                + episode.seriesId()));
        String kind = "daily".equals(series.seriesType()) && episode.airDate() != null ? "daily"
                : "anime".equals(series.seriesType()) && episode.absoluteEpisodeNumber() != null ? "anime"
                : episode.seasonNumber() == 0 ? "special" : "single";
        SearchCriteria c = new SearchCriteria(series, List.of(episode), kind, episode.seasonNumber(),
                episode.episodeNumber(), episode.airDate(), episode.absoluteEpisodeNumber(), userInvoked, interactive,
                !userInvoked, blank(term) ? null : term.strip());
        return run(c, progress);
    }

    /**
     * Searches for a season (a season pack, or its episodes as the releases come).
     *
     * @param seriesId the series
     * @param seasonNumber the season
     * @param monitoredOnly only its monitored episodes are wanted
     * @param userInvoked asked by someone
     * @param interactive the interactive search
     * @return the decisions
     */
    public List<DownloadDecision> seasonSearch(int seriesId, int seasonNumber, boolean monitoredOnly,
                                               boolean userInvoked, boolean interactive) {
        return season(seriesId, seasonNumber, monitoredOnly, userInvoked, interactive).decisions();
    }

    /**
     * Searches for a season, saying how each indexer answered.
     *
     * @param seriesId the series
     * @param seasonNumber the season
     * @param monitoredOnly only its monitored episodes are wanted
     * @param userInvoked asked by someone
     * @param interactive the interactive search
     * @return the decisions and the indexers' answers (of the last episode, for a daily series)
     */
    public Search season(int seriesId, int seasonNumber, boolean monitoredOnly, boolean userInvoked,
                         boolean interactive) {
        return season(seriesId, seasonNumber, monitoredOnly, userInvoked, interactive, Progress.NONE, null);
    }

    /**
     * Searches for a season, followed while it runs.
     *
     * @param seriesId the series
     * @param seasonNumber the season
     * @param monitoredOnly only its monitored episodes are wanted
     * @param userInvoked asked by someone
     * @param interactive the interactive search
     * @param progress who follows it
     * @param term what to ask the indexers for instead, as written (decision 181), or {@code null}
     * @return the decisions and the indexers' answers
     */
    public Search season(int seriesId, int seasonNumber, boolean monitoredOnly, boolean userInvoked,
                         boolean interactive, Progress progress, String term) {
        Series series = library.series(seriesId).orElseThrow(() -> new NotFoundException("Series " + seriesId));
        List<Episode> episodes = library.season(seriesId, seasonNumber).stream()
                .filter(e -> !monitoredOnly || e.monitored()).toList();
        if (episodes.isEmpty()) {
            return new Search(List.of(), List.of());
        }
        if ("daily".equals(series.seriesType())) {
            List<DownloadDecision> all = new ArrayList<>();
            List<IndexerOutcome> answers = List.of();
            for (Episode e : episodes) {
                Search one = episode(e.id(), userInvoked, interactive, progress, term);
                all.addAll(one.decisions());
                answers = one.indexers();
            }
            return new Search(all, answers);
        }
        String kind = "anime".equals(series.seriesType()) ? "animeSeason" : "season";
        return run(new SearchCriteria(series, episodes, kind, seasonNumber, 0, null, null, userInvoked,
                interactive, monitoredOnly, blank(term) ? null : term.strip()), progress);
    }

    /**
     * Runs a search on every indexer it may use, and decides on what they return.
     *
     * @param c what to search
     * @return the decisions
     */
    public List<DownloadDecision> search(SearchCriteria c) {
        return run(c).decisions();
    }

    /**
     * Runs a search on every indexer it may use (orch.md decision 131): those that failed lately are not asked; the
     * interactive search waits for the others at most {@code catasonarr.search.interactive-limit} in all, and
     * decides on what came by then.
     *
     * @param c what to search
     * @return the decisions and how each indexer answered
     */
    public Search run(SearchCriteria c) {
        return run(c, Progress.NONE);
    }

    /**
     * Runs a search, followed while it runs: the interactive search stops waiting when the person asks.
     *
     * @param c what to search
     * @param progress who follows it
     * @return the decisions and how each indexer answered
     */
    public Search run(SearchCriteria c, Progress progress) {
        List<Indexer> wanted = indexers.all().stream()
                .filter(i -> c.interactiveSearch() ? i.enableInteractiveSearch() : i.enableAutomaticSearch())
                .filter(i -> i.tags() == null || i.tags().isEmpty() || c.series().tags() != null
                        && i.tags().stream().anyMatch(c.series().tags()::contains))
                .toList();
        List<IndexerOutcome> answers = new ArrayList<>();
        Map<Indexer, Future<Fetched>> futures = new LinkedHashMap<>();
        // Only the indexers whose last test passed, and that no failure keeps out, are asked (decision 136)
        for (Indexer indexer : wanted) {
            Optional<IndexerStatus> st = status.get(indexer.id());
            if (status.usable(indexer.id())) {
                futures.put(indexer, pool.submit(() -> fetch(indexer, c)));
            } else if (st.isEmpty() || st.get().lastTest() == null) {
                answers.add(new IndexerOutcome(indexer.id(), indexer.name(), "disabled", 0, "Not tested yet", null));
            } else if (!Boolean.TRUE.equals(st.get().lastTestPassed())) {
                answers.add(new IndexerOutcome(indexer.id(), indexer.name(), "disabled", 0, "Its last test failed: "
                        + st.get().lastTestMessage(), st.get().disabledTill()));
            } else {
                answers.add(new IndexerOutcome(indexer.id(), indexer.name(), "disabled", 0, st.get().lastError(),
                        st.get().disabledTill()));
            }
        }
        List<IndexerOutcome> waiting = new ArrayList<>(answers);
        futures.keySet().forEach(i -> waiting.add(new IndexerOutcome(i.id(), i.name(), "searching", 0, null, null)));
        progress.started(waiting);
        answers.forEach(progress::answered);
        long deadline = System.nanoTime() + interactiveLimit.toNanos();
        List<ReleaseInfo> releases = new ArrayList<>();
        Map<Indexer, Future<Fetched>> pending = new LinkedHashMap<>(futures);
        while (!pending.isEmpty()) {
            for (var it = pending.entrySet().iterator(); it.hasNext();) {
                Map.Entry<Indexer, Future<Fetched>> f = it.next();
                if (!f.getValue().isDone()) {
                    continue;
                }
                it.remove();
                IndexerOutcome answer = collect(f.getKey(), f.getValue(), releases);
                if (answer != null) {
                    answers.add(answer);
                    progress.answered(answer);
                }
            }
            if (pending.isEmpty()) {
                break;
            }
            boolean stop = progress.stopped();
            if (c.interactiveSearch() && (stop || System.nanoTime() >= deadline)) {
                // Given up: decided on what came; not counted as failures
                String why = stop ? "Stopped waiting" : "No answer within " + interactiveLimit.toSeconds() + " s";
                pending.forEach((indexer, f) -> {
                    f.cancel(true);
                    IndexerOutcome answer = new IndexerOutcome(indexer.id(), indexer.name(), "timedOut", 0, why, null);
                    answers.add(answer);
                    progress.answered(answer);
                });
                break;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                pending.values().forEach(f -> f.cancel(true));
                break;
            }
        }
        Map<String, Long> count = answers.stream()
                .collect(Collectors.groupingBy(IndexerOutcome::state, TreeMap::new, Collectors.counting()));
        LOG.info("Search for {} {} found {} releases on {} indexers {}", c.series().title(), describe(c),
                releases.size(), wanted.size(), count);
        answers.sort(Comparator.comparing((IndexerOutcome o) -> !"ok".equals(o.state()))
                .thenComparing(IndexerOutcome::name, String.CASE_INSENSITIVE_ORDER));
        return new Search(decisions.search(releases, c), answers);
    }

    /** A finished indexer's releases, added to the others, and its answer. */
    private static IndexerOutcome collect(Indexer indexer, Future<Fetched> f, List<ReleaseInfo> releases) {
        try {
            Fetched got = f.get();
            releases.addAll(got.releases());
            return got.outcome();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException | CancellationException e) {
            return new IndexerOutcome(indexer.id(), indexer.name(), "failed", 0, String.valueOf(e.getCause()), null);
        }
    }

    /** One indexer's releases: by ids when it can, by title when ids find nothing; its success or failure kept. */
    private Fetched fetch(Indexer indexer, SearchCriteria c) {
        long start = System.nanoTime();
        try {
            TorznabClient.Capabilities caps = torznab.capabilities(indexer);
            Set<String> p = caps.tvSearchParameters();
            String params = parameters(c, indexer);
            boolean anime = c.kind().startsWith("anime");
            List<ReleaseInfo> found = new ArrayList<>();
            if (c.term() != null) {
                // What the person wrote, as written: no ids, no season or episode added (decision 181)
                found.addAll(torznab.search(indexer, "&q=" + URLEncoder.encode(c.term(), StandardCharsets.UTF_8),
                        anime, MAX_PAGES));
            } else if (!"special".equals(c.kind())) {
                String ids = ids(c.series(), p);
                if (!ids.isEmpty()) {
                    found.addAll(torznab.search(indexer, ids + params, anime, MAX_PAGES));
                }
            }
            if (c.term() == null && found.isEmpty() && (p.contains("q") || p.isEmpty())) {
                // By each of its names, the one it goes by first, then the original and the English (decision 146),
                // until one finds releases
                for (String name : SeriesNames.searchTitles(c.series())) {
                    found.addAll(torznab.search(indexer, "&q=" + query(c, name)
                            + ("special".equals(c.kind()) ? "" : params), anime, MAX_PAGES));
                    if (!found.isEmpty()) {
                        break;
                    }
                }
            }
            status.success(indexer.id());
            return new Fetched(found, new IndexerOutcome(indexer.id(), indexer.name(), "ok", found.size(), null,
                    null, (System.nanoTime() - start) / 1_000_000));
        } catch (RuntimeException e) {
            if (Thread.currentThread().isInterrupted()) {
                return new Fetched(List.of(), null); // the interactive search stopped waiting: not a failure
            }
            IndexerStatus s = status.failure(indexer.id(), e.getMessage());
            LOG.warn("Indexer {} failed: {}", indexer.name(), e.getMessage());
            return new Fetched(List.of(), new IndexerOutcome(indexer.id(), indexer.name(), "failed", 0,
                    e.getMessage(), s.disabledTill(), (System.nanoTime() - start) / 1_000_000));
        }
    }

    private static String ids(Series s, Set<String> supported) {
        StringBuilder ids = new StringBuilder();
        if (supported.contains("tvdbid") && s.tvdbId() > 0) {
            ids.append("&tvdbid=").append(s.tvdbId());
        }
        if (supported.contains("imdbid") && s.imdbId() != null && !s.imdbId().isBlank()) {
            ids.append("&imdbid=").append(s.imdbId());
        }
        if (supported.contains("tvmazeid") && s.tvMazeId() > 0) {
            ids.append("&tvmazeid=").append(s.tvMazeId());
        }
        if (supported.contains("tmdbid") && s.tmdbId() > 0) {
            ids.append("&tmdbid=").append(s.tmdbId());
        }
        return ids.toString();
    }

    /** Sonarr's season and episode parameters for each kind of search. */
    private static String parameters(SearchCriteria c, Indexer indexer) {
        switch (c.kind()) {
            case "single":
                return "&season=" + season(c.seasonNumber()) + "&ep=" + c.episodeNumber();
            case "season", "animeSeason":
                return "&season=" + season(c.seasonNumber());
            case "daily":
                String[] date = c.airDate().split("-");
                return "&season=" + date[0] + "&ep=" + date[1] + "/" + date[2];
            case "anime":
                boolean standard = Boolean.TRUE.equals(indexer.settings().get("animeStandardFormatSearch"));
                return standard ? "&season=" + season(c.seasonNumber()) + "&ep=" + c.episodeNumber()
                        : "&q=" + String.format("%02d", c.absoluteEpisodeNumber());
            default:
                return "";
        }
    }

    /** The title searched for: one of the series' names, and a special's title. */
    private static String query(SearchCriteria c, String name) {
        String title = name.replaceAll("[^\\p{L}\\p{N}\\s]", " ").replaceAll("\\s+", " ").strip();
        if ("special".equals(c.kind()) && !c.episodes().isEmpty() && c.episodes().get(0).title() != null) {
            title = title + " " + c.episodes().get(0).title();
        }
        return URLEncoder.encode(title, StandardCharsets.UTF_8);
    }

    private static String season(int season) {
        return season == 0 ? "00" : String.valueOf(season);
    }

    private static String describe(SearchCriteria c) {
        if (c.term() != null) {
            return "as \"" + c.term() + "\"";
        }
        return switch (c.kind()) {
            case "single" -> String.format("S%02dE%02d", c.seasonNumber(), c.episodeNumber());
            case "season", "animeSeason" -> "season " + c.seasonNumber();
            case "daily" -> c.airDate();
            case "anime" -> "#" + c.absoluteEpisodeNumber();
            default -> "special " + (c.episodes().isEmpty() ? "" : c.episodes().get(0).title());
        };
    }

    /**
     * What the interactive search's field starts with (orch.md decision 181): the name the series goes by and what
     * is searched, as a release would say it, e.g. {@code Andor S02} or {@code Andor S02E01}.
     *
     * @param series the series
     * @param episode the episode, or {@code null} for a season
     * @param seasonNumber the season, for a season
     * @return the text
     */
    public static String defaultTerm(Series series, Episode episode, int seasonNumber) {
        String title = series.title().replaceAll("[^\\p{L}\\p{N}\\s]", " ").replaceAll("\\s+", " ").strip();
        if (episode == null) {
            return title + String.format(" S%02d", seasonNumber);
        }
        if ("daily".equals(series.seriesType()) && episode.airDate() != null) {
            return title + " " + episode.airDate().replace('-', ' ');
        }
        if ("anime".equals(series.seriesType()) && episode.absoluteEpisodeNumber() != null) {
            return title + String.format(" %02d", episode.absoluteEpisodeNumber());
        }
        if (episode.seasonNumber() == 0 && episode.title() != null) {
            return title + " " + episode.title();
        }
        return title + String.format(" S%02dE%02d", episode.seasonNumber(), episode.episodeNumber());
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** Stops the search threads. */
    @Override
    public void close() {
        pool.shutdownNow();
    }
}
