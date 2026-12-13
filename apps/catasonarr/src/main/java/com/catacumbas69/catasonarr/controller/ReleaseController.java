package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catarr.decision.Rejection;
import com.catacumbas69.catarr.model.ReleaseInfo;
import com.catacumbas69.catarr.quality.Qualities;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catasonarr.decision.DownloadDecision;
import com.catacumbas69.catasonarr.decision.DownloadDecisionMaker;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.decision.RemoteEpisode;
import com.catacumbas69.catasonarr.download.DownloadService;
import com.catacumbas69.catasonarr.download.QueueService;
import com.catacumbas69.catasonarr.indexers.ReleaseSearchService;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.parser.ParsedEpisodeInfo;
import com.catacumbas69.catasonarr.service.FlowSubjects;
import com.catacumbas69.catasonarr.service.SeriesNames;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sonarr's {@code /api/v3/release} (orch.md decision 122): the interactive search of an episode or a season, every
 * release with Sonarr's decision and why it was rejected, and grabbing one of them (even a rejected one, as in
 * Sonarr). The results are kept 30 minutes for the grab, as Sonarr's cache. Each search is a flow (rule EVT-9,
 * decision 138), told by {@code search.started} and {@code search.finished}; a grab from its results goes on in it.
 */
@Tag(name = "Releases (Sonarr API v3)")
@RestController
public class ReleaseController {

    private static final Duration KEEP = Duration.ofMinutes(30);

    private record Cached(RemoteEpisode remote, Instant at, String trackingId) {
    }

    /** A search's answer and its flow. */
    private record Found(ReleaseSearchService.Search search, String trackingId) {
    }

    private final ReleaseSearchService search;
    private final DownloadDecisionMaker decisions;
    private final DownloadService downloads;
    private final Library library;
    private final CatarrEvents events;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Map<String, Live> running = new ConcurrentHashMap<>();
    private final ExecutorService runner = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * Creates the controller.
     *
     * @param search the searches
     * @param decisions the order Sonarr gives the releases
     * @param downloads grabs a release
     * @param library the series and episodes, for the flow's subject
     * @param events events
     * @param clock the time
     */
    public ReleaseController(ReleaseSearchService search, DownloadDecisionMaker decisions, DownloadService downloads,
                             Library library, CatarrEvents events, Clock clock) {
        this.search = search;
        this.decisions = decisions;
        this.downloads = downloads;
        this.library = library;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Searches every indexer with interactive search on, for an episode or a season.
     *
     * @param episodeId the episode
     * @param seriesId the series, with {@code seasonNumber}
     * @param seasonNumber the season
     * @param principal who
     * @param request the request
     * @return the releases, best first
     */
    @Operation(summary = "Interactive search of an episode or a season")
    @GetMapping("/api/v3/release")
    public List<Map<String, Object>> search(@RequestParam(required = false) Integer episodeId,
                                            @RequestParam(required = false) Integer seriesId,
                                            @RequestParam(required = false) Integer seasonNumber,
                                            Principal principal, HttpServletRequest request) {
        Found found = run(episodeId, seriesId, seasonNumber, null, ReleaseSearchService.Progress.NONE,
                RequestActor.of(principal, request));
        return resources(found.search().decisions(), found.trackingId());
    }

    /**
     * The interactive search for the page (orch.md decision 131, Catasonarr's own): the releases as Sonarr's, and how
     * each indexer answered (found some, failed and why, did not answer in time, or not asked as it failed lately).
     *
     * @param episodeId the episode
     * @param seriesId the series, with {@code seasonNumber}
     * @param seasonNumber the season
     * @param principal who
     * @param request the request
     * @return {@code releases} and {@code indexers}
     */
    @Operation(summary = "Interactive search with each indexer's answer (Catasonarr's own)")
    @GetMapping("/api/v1/release")
    public Map<String, Object> searchWithIndexers(@RequestParam(required = false) Integer episodeId,
                                                  @RequestParam(required = false) Integer seriesId,
                                                  @RequestParam(required = false) Integer seasonNumber,
                                                  Principal principal, HttpServletRequest request) {
        Found found = run(episodeId, seriesId, seasonNumber, null, ReleaseSearchService.Progress.NONE,
                RequestActor.of(principal, request));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("releases", resources(found.search().decisions(), found.trackingId()));
        out.put("indexers", found.search().indexers());
        return out;
    }

    /**
     * Starts the interactive search for the page and answers at once (orch.md decision 133, Catasonarr's own): the
     * page then reads it while it runs, each indexer as it answers.
     *
     * @param episodeId the episode
     * @param seriesId the series, with {@code seasonNumber}
     * @param seasonNumber the season
     * @param term what to ask the indexers for instead, as written (orch.md decision 181); none for the usual search
     * @param principal who
     * @param request the request
     * @return {@code id} of the search
     */
    @Operation(summary = "Start an interactive search followed while it runs (Catasonarr's own)")
    @PostMapping("/api/v1/release/search")
    public Map<String, Object> start(@RequestParam(required = false) Integer episodeId,
                                     @RequestParam(required = false) Integer seriesId,
                                     @RequestParam(required = false) Integer seasonNumber,
                                     @RequestParam(required = false) String term,
                                     Principal principal, HttpServletRequest request) {
        check(episodeId, seriesId, seasonNumber);
        String actor = RequestActor.of(principal, request);
        Instant now = clock.instant();
        running.values().removeIf(l -> l.started.plus(KEEP).isBefore(now));
        String id = UUID.randomUUID().toString();
        Live l = new Live(now);
        running.put(id, l);
        runner.submit(() -> {
            try {
                Found found = run(episodeId, seriesId, seasonNumber, term, l, actor);
                found.search().indexers().forEach(l::answered);
                l.releases = resources(found.search().decisions(), found.trackingId());
            } catch (RuntimeException e) {
                l.error = String.valueOf(e.getMessage());
            } finally {
                l.done = true;
            }
        });
        return Map.of("id", id);
    }

    /**
     * A search started by the page: each indexer's answer so far (or {@code searching}), and the releases once done.
     *
     * @param id the search
     * @return {@code done}, {@code error}, {@code indexers}, {@code releases}
     */
    @Operation(summary = "An interactive search while it runs (Catasonarr's own)")
    @GetMapping("/api/v1/release/search/{id}")
    public Map<String, Object> progress(@PathVariable String id) {
        Live l = live(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("done", l.done);
        out.put("error", l.error);
        out.put("seconds", Duration.between(l.started, clock.instant()).toSeconds());
        out.put("indexers", l.indexers.values().stream()
                .sorted(Comparator.comparing(ReleaseSearchService.IndexerOutcome::name, String.CASE_INSENSITIVE_ORDER))
                .toList());
        out.put("releases", l.done ? l.releases : null);
        return out;
    }

    /**
     * What the interactive search's field offers (orch.md decision 181, Catasonarr's own): the text it starts with,
     * and the series' titles to choose from, those saved for its searches marked.
     *
     * @param episodeId the episode
     * @param seriesId the series, with {@code seasonNumber}
     * @param seasonNumber the season
     * @return {@code seriesId}, {@code term}, {@code suffix} (what follows the title in it, e.g. {@code S01}) and
     *     {@code titles} (each {@code title} and {@code kind})
     */
    @Operation(summary = "The interactive search's text and the series' titles (Catasonarr's own)")
    @GetMapping("/api/v1/release/terms")
    public Map<String, Object> terms(@RequestParam(required = false) Integer episodeId,
                                     @RequestParam(required = false) Integer seriesId,
                                     @RequestParam(required = false) Integer seasonNumber) {
        check(episodeId, seriesId, seasonNumber);
        Episode episode = episodeId == null ? null : library.episodes(List.of(episodeId)).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Episode " + episodeId));
        int id = episode == null ? seriesId : episode.seriesId();
        Series series = library.series(id).orElseThrow(() -> new NotFoundException("Series " + id));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("seriesId", id);
        String term = ReleaseSearchService.defaultTerm(series, episode, seasonNumber == null ? 0 : seasonNumber);
        String title = ReleaseSearchService.defaultTerm(series, null, 0).replaceFirst(" S00$", "");
        out.put("term", term);
        out.put("suffix", term.startsWith(title) ? term.substring(title.length()).strip() : "");
        out.put("titles", SeriesNames.choices(series));
        return out;
    }

    /**
     * Stops waiting for the indexers that have not answered: the search decides on what came.
     *
     * @param id the search
     */
    @Operation(summary = "Stop waiting for the indexers (Catasonarr's own)")
    @PostMapping("/api/v1/release/search/{id}/stop")
    public void stop(@PathVariable String id) {
        live(id).stop = true;
    }

    private Live live(String id) {
        Live l = running.get(id);
        if (l == null) {
            throw new NotFoundException("Search " + id);
        }
        return l;
    }

    /** A search followed by the page. */
    private static final class Live implements ReleaseSearchService.Progress {

        private final Instant started;
        private final Map<Integer, ReleaseSearchService.IndexerOutcome> indexers = new ConcurrentHashMap<>();
        private volatile boolean stop;
        private volatile boolean done;
        private volatile List<Map<String, Object>> releases;
        private volatile String error;

        Live(Instant started) {
            this.started = started;
        }

        @Override
        public void started(List<ReleaseSearchService.IndexerOutcome> all) {
            all.forEach(this::answered);
        }

        @Override
        public void answered(ReleaseSearchService.IndexerOutcome answer) {
            indexers.put(answer.indexerId(), answer);
        }

        @Override
        public boolean stopped() {
            return stop;
        }
    }

    private static void check(Integer episodeId, Integer seriesId, Integer seasonNumber) {
        if (episodeId == null && (seriesId == null || seasonNumber == null)) {
            throw new BadRequestException("episodeId", "episodeId or seriesId and seasonNumber must be provided");
        }
    }

    /** Searches in a new flow, told by {@code search.started} and {@code search.finished} (decision 138). */
    private Found run(Integer episodeId, Integer seriesId, Integer seasonNumber, String term,
                      ReleaseSearchService.Progress progress, String actor) {
        check(episodeId, seriesId, seasonNumber);
        String flow = Flow.newId();
        String subject = subject(episodeId, seriesId, seasonNumber);
        Map<String, Object> asked = new LinkedHashMap<>();
        asked.put("interactive", true);
        asked.put("episodeId", episodeId);
        asked.put("seriesId", seriesId);
        asked.put("seasonNumber", seasonNumber);
        if (term != null && !term.isBlank()) {
            asked.put("term", term.strip());
        }
        return Flow.with(flow, () -> {
            events.action("search", "started", subject, actor, asked);
            Map<String, Object> details = new LinkedHashMap<>(asked);
            try {
                ReleaseSearchService.Search found = episodeId != null
                        ? search.episode(episodeId, true, true, progress, term)
                        : search.season(seriesId, seasonNumber, false, true, true, progress, term);
                details.put("outcome", "completed");
                details.put("releases", found.decisions().size());
                details.put("approved", found.decisions().stream().filter(DownloadDecision::approved).count());
                return new Found(found, flow);
            } catch (RuntimeException e) {
                details.put("outcome", "failed");
                details.put("message", String.valueOf(e.getMessage()));
                throw e;
            } finally {
                events.action("search", "finished", subject, actor, details);
            }
        });
    }

    /** {@code Animal Control S05E09}, or {@code Animal Control S05} for a season. */
    private String subject(Integer episodeId, Integer seriesId, Integer seasonNumber) {
        if (episodeId != null) {
            List<Episode> episodes = library.episodes(List.of(episodeId));
            String title = episodes.isEmpty() ? null : library.series(episodes.get(0).seriesId())
                    .map(Series::title).orElse(null);
            return title == null ? "Episode " + episodeId : FlowSubjects.subject(title, episodes);
        }
        String title = library.series(seriesId).map(Series::title)
                .orElse("Series " + seriesId);
        return String.format("%s S%02d", title, seasonNumber);
    }

    private List<Map<String, Object>> resources(List<DownloadDecision> found, String trackingId) {
        Instant now = clock.instant();
        cache.values().removeIf(c -> c.at().plus(KEEP).isBefore(now));
        List<Map<String, Object>> out = new ArrayList<>();
        int weight = found.size();
        for (DownloadDecision d : decisions.prioritize(found)) {
            RemoteEpisode r = d.remoteEpisode();
            cache.put(key(r.release.guid(), r.release.indexerId()), new Cached(r, now, trackingId));
            out.add(resource(d, weight--, now));
        }
        return out;
    }

    /**
     * Grabs a release found by the last interactive search.
     *
     * @param body {@code guid} and {@code indexerId}
     * @param principal who
     * @param request the request
     * @return the release
     */
    @Operation(summary = "Grab a release from the interactive search")
    @PostMapping("/api/v3/release")
    public Map<String, Object> grab(@RequestBody Map<String, Object> body, Principal principal,
                                    HttpServletRequest request) {
        String guid = String.valueOf(body.get("guid"));
        int indexerId = body.get("indexerId") instanceof Number n ? n.intValue() : 0;
        Cached cached = cache.get(key(guid, indexerId));
        if (cached == null) {
            throw new NotFoundException("Couldn't find requested release in cache, cache timeout probably expired.");
        }
        RemoteEpisode remote = cached.remote();
        if (remote.series == null || remote.episodes.isEmpty()) {
            throw new BadRequestException("guid", "Unable to parse episodes in the release, will need to be"
                    + " manually provided");
        }
        remote.releaseSource = "InteractiveSearch";
        String actor = RequestActor.of(principal, request);
        try {
            // The grab goes on in the search's flow (decision 138)
            Flow.run(cached.trackingId(), () -> downloads.grab(remote, actor));
        } catch (DownloadService.NoClientException e) {
            throw new BadRequestException("downloadClientId", e.getMessage());
        }
        return Map.of("guid", guid, "indexerId", indexerId);
    }

    private static String key(String guid, int indexerId) {
        return indexerId + "|" + guid;
    }

    private static Map<String, Object> resource(DownloadDecision d, int weight, Instant now) {
        RemoteEpisode r = d.remoteEpisode();
        ReleaseInfo release = r.release;
        ParsedEpisodeInfo p = r.parsed;
        double minutes = release.ageMinutes(now);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("guid", release.guid());
        m.put("quality", QueueService.quality(p == null ? null : p.quality));
        m.put("qualityWeight", p == null || p.quality == null ? 0 : Qualities.weight(p.quality.quality));
        m.put("age", (int) (minutes / 1440));
        m.put("ageHours", minutes / 60.0);
        m.put("ageMinutes", minutes);
        m.put("size", release.size());
        m.put("indexerId", release.indexerId());
        m.put("indexer", release.indexer());
        m.put("releaseGroup", p == null ? null : p.releaseGroup);
        m.put("releaseHash", p == null ? null : p.releaseHash);
        m.put("title", release.title());
        m.put("fullSeason", p != null && p.fullSeason);
        m.put("sceneSource", false);
        m.put("seasonNumber", p == null ? 0 : p.seasonNumber);
        m.put("languages", r.languages);
        m.put("airDate", p == null ? null : p.airDate);
        m.put("seriesTitle", p == null ? null : p.seriesTitle);
        m.put("episodeNumbers", p == null ? new int[0] : p.episodeNumbers);
        m.put("absoluteEpisodeNumbers", p == null ? new int[0] : p.absoluteEpisodeNumbers);
        m.put("mappedSeasonNumber", r.episodes.isEmpty() ? null : r.episodes.get(0).seasonNumber());
        m.put("mappedEpisodeNumbers", r.episodes.stream().map(Episode::episodeNumber).toList());
        m.put("mappedAbsoluteEpisodeNumbers", r.episodes.stream().map(Episode::absoluteEpisodeNumber)
                .filter(java.util.Objects::nonNull).toList());
        m.put("mappedSeriesId", r.series == null ? null : r.series.id());
        m.put("mappedEpisodeInfo", r.episodes.stream().map(e -> Map.of("id", e.id(), "seasonNumber",
                e.seasonNumber(), "episodeNumber", e.episodeNumber(), "title", e.title() == null ? "" : e.title()))
                .toList());
        m.put("approved", d.approved());
        m.put("temporarilyRejected", d.temporarilyRejected());
        m.put("rejected", !d.approved() && !d.temporarilyRejected());
        m.put("tvdbId", release.tvdbId());
        m.put("imdbId", release.imdbId());
        m.put("rejections", d.rejections().stream().map(Rejection::message).toList());
        m.put("publishDate", release.publishDate());
        m.put("commentUrl", release.infoUrl());
        m.put("downloadUrl", release.downloadUrl());
        m.put("infoUrl", release.infoUrl());
        m.put("episodeRequested", r.episodeRequested);
        m.put("downloadAllowed", r.series != null && !r.episodes.isEmpty());
        m.put("releaseWeight", weight);
        m.put("customFormats", r.customFormats.stream().map(c -> Map.of("id", c.id(), "name", c.name())).toList());
        m.put("customFormatScore", r.customFormatScore);
        m.put("magnetUrl", release.magnetUrl());
        m.put("infoHash", release.infoHash());
        m.put("seeders", release.seeders());
        m.put("leechers", release.peers() == null || release.seeders() == null ? null
                : release.peers() - release.seeders());
        m.put("protocol", "torrent");
        m.put("indexerFlags", release.indexerFlags());
        m.put("isDaily", p != null && p.isDaily());
        m.put("isAbsoluteNumbering", p != null && p.isAbsoluteNumbering());
        m.put("isPossibleSpecialEpisode", p != null && p.isPossibleSpecialEpisode());
        m.put("special", p != null && p.special);
        m.put("seriesId", r.series == null ? null : r.series.id());
        m.put("episodeIds", r.episodeIds());
        return m;
    }
}
