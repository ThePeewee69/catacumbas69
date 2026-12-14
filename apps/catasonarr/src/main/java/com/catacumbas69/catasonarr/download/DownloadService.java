package com.catacumbas69.catasonarr.download;

import com.catacumbas69.catarr.download.DownloadClientService;
import com.catacumbas69.catarr.download.TorrentClient;
import com.catacumbas69.catarr.download.TorrentFiles;
import com.catacumbas69.catarr.indexers.IndexerService;
import com.catacumbas69.catarr.model.DownloadClient;
import com.catacumbas69.catarr.model.Indexer;
import com.catacumbas69.catarr.model.Language;
import com.catacumbas69.catarr.model.ReleaseInfo;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catasonarr.decision.RemoteEpisode;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.service.FlowSubjects;
import com.catacumbas69.catasonarr.service.HistoryService;
import com.catacumbas69.catasonarr.service.PendingReleaseService;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Grabs a release (orch.md decision 122), as Sonarr's {@code DownloadService} and {@code TorrentClientBase}: picks
 * the client, fetches the .torrent (or follows Prowlarr's redirect to a magnet link), adds it in Catasonarr's
 * category, and records the grab in the history with the torrent's hash, which is how the download is followed.
 * The grab goes on in the flow of the search that found it, or of the one a held-back release was held in
 * (decision 156), or starts its own (RSS sync); the flow's id is kept in the grab's history, so the download's later
 * events carry it too (rule EVT-9, decision 138). Then the torrent is told as {@code torrent.added}.
 */
@Service
public class DownloadService {

    private static final Logger LOG = LoggerFactory.getLogger(DownloadService.class);

    /** No client could take the release: it waits, as Sonarr's pending reason. */
    public static class NoClientException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        /**
         * No client.
         *
         * @param message why
         */
        public NoClientException(String message) {
            super(message);
        }
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final DownloadClientService clients;
    private final IndexerService indexers;
    private final HistoryService history;
    private final PendingReleaseService pending;
    private final CatarrEvents events;
    private final TorrentEvents torrentEvents;
    private final Clock clock;

    /**
     * Creates the service.
     *
     * @param clients the download clients
     * @param indexers the indexers
     * @param history the history
     * @param pending held-back releases
     * @param events events
     * @param torrentEvents the torrents' own events (decision 156)
     * @param clock the time
     */
    public DownloadService(DownloadClientService clients, IndexerService indexers, HistoryService history,
                           PendingReleaseService pending, CatarrEvents events, TorrentEvents torrentEvents,
                           Clock clock) {
        this.clients = clients;
        this.indexers = indexers;
        this.history = history;
        this.pending = pending;
        this.events = events;
        this.torrentEvents = torrentEvents;
        this.clock = clock;
    }

    /**
     * Grabs a release.
     *
     * @param remote the release with its series and episodes
     * @param actor who grabbed it ({@code catasonarr} for automatic grabs)
     * @return the download's id (the torrent's hash)
     * @throws NoClientException when no client is enabled for the series
     */
    public String grab(RemoteEpisode remote, String actor) {
        return grab(remote, actor, null);
    }

    /**
     * Grabs a release with the download client someone chose (orch.md decision 183).
     *
     * @param remote the release with its series and episodes
     * @param actor who grabbed it
     * @param clientId the download client, or {@code null} to pick it as usual (tags, indexer)
     * @return the download's id (the torrent's hash)
     * @throws NoClientException when that client is missing or off, or no client is enabled for the series
     */
    public String grab(RemoteEpisode remote, String actor, Integer clientId) {
        // The search's flow; or, for a release held back, the flow it was held in (decision 156); or a new one
        String flow = Flow.current() != null ? Flow.current()
                : pending.flowOf(remote.series.id(), remote.release.title(), remote.release.indexerId())
                .orElseGet(Flow::newId);
        return Flow.with(flow, () -> grabInFlow(remote, actor, flow, clientId));
    }

    private DownloadClient client(RemoteEpisode remote, int indexerClient, Integer clientId) {
        if (clientId != null) {
            return clients.find(clientId).filter(DownloadClient::enable)
                    .orElseThrow(() -> new NoClientException("Download client " + clientId + " is missing or off"));
        }
        java.util.Set<Integer> seriesTags = remote.series.tags() == null ? java.util.Set.of() : remote.series.tags();
        return clients.pick(seriesTags, indexerClient)
                .orElseThrow(() -> new NoClientException(clients.whyNone(seriesTags, indexerClient)));
    }

    private String grabInFlow(RemoteEpisode remote, String actor, String flow, Integer clientId) {
        ReleaseInfo release = remote.release;
        Optional<Indexer> indexer = release.indexerId() == 0 ? Optional.empty() : indexers.find(release.indexerId());
        int indexerClient = indexer.map(Indexer::downloadClientId).orElse(0);
        DownloadClient client = client(remote, indexerClient, clientId);
        TorrentClient impl = clients.implementation(client);

        Torrent torrent = fetch(release);
        Instant recentLimit = clock.instant().minus(14, ChronoUnit.DAYS);
        boolean recent = remote.episodes.stream().anyMatch(e -> e.airDateUtc() != null
                && e.airDateUtc().isAfter(recentLimit));
        Double ratio = indexer.map(i -> decimal(i.settings().get("seedCriteria.seedRatio"))).orElse(null);
        Integer seedTime = indexer.map(i -> integer(i.settings().get(remote.parsed.fullSeason
                ? "seedCriteria.seasonPackSeedTime" : "seedCriteria.seedTime"))).orElse(null);
        impl.add(client, new TorrentClient.AddRequest(torrent.hash(), torrent.magnet(), torrent.file(),
                release.title(), recent, ratio, seedTime));

        Map<String, String> data = new LinkedHashMap<>();
        data.put("indexer", release.indexer());
        data.put("nzbInfoUrl", release.infoUrl());
        data.put("releaseGroup", remote.parsed.releaseGroup);
        data.put("age", String.valueOf((int) (release.ageMinutes(clock.instant()) / 1440)));
        data.put("ageHours", String.valueOf(release.ageMinutes(clock.instant()) / 60));
        data.put("ageMinutes", String.valueOf(release.ageMinutes(clock.instant())));
        data.put("publishedDate", release.publishDate() == null ? null : release.publishDate().toString());
        data.put("downloadClient", client.implementation());
        data.put("downloadClientName", client.name());
        data.put("size", String.valueOf(release.size()));
        data.put("downloadUrl", release.downloadUrl());
        data.put("guid", release.guid());
        data.put("tvdbId", String.valueOf(release.tvdbId()));
        data.put("imdbId", release.imdbId());
        data.put("protocol", "2");
        data.put("customFormatScore", String.valueOf(remote.customFormatScore));
        data.put("releaseSource", remote.releaseSource);
        data.put("indexerFlags", String.valueOf(release.indexerFlags()));
        data.put("releaseType", String.valueOf(remote.parsed.releaseType().value()));
        data.put("torrentInfoHash", torrent.hash());
        data.put("trackingId", flow);
        history.record(HistoryService.GRABBED, remote.series.id(), remote.episodeIds(), release.title(),
                remote.parsed.quality, remote.languages, torrent.hash(), data);
        pending.removeForEpisodes(remote.series.id(), remote.episodeIds(), actor);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("release", release.title());
        details.put("seriesId", remote.series.id());
        details.put("episodeIds", remote.episodeIds());
        details.put("quality", remote.parsed.quality.toString());
        details.put("indexer", release.indexer());
        details.put("downloadClient", client.name());
        details.put("downloadId", torrent.hash());
        details.put("size", release.size());
        details.put("customFormatScore", remote.customFormatScore);
        details.put("releaseSource", remote.releaseSource);
        if (remote.chosen) {
            // Its episodes, quality and languages chosen by hand (decision 183)
            details.put("chosen", true);
            details.put("languages", remote.languages.stream().map(Language::name).toList());
            details.put("downloadClientChosen", clientId != null);
        }
        if (remote.matchedById) {
            // Tied to its episodes by the ids a client sent or by what was searched, not by its name (decision 184)
            details.put("matchedById", true);
        }
        String subject = FlowSubjects.subject(remote.series.title(), remote.episodes);
        events.action("release", "grabbed", subject, actor, details);
        tellAdded(client, torrent, remote, subject, ratio, seedTime, actor);
        LOG.info("Grabbed {} for {} {} with {} (by {})", release.title(), remote.series.title(),
                remote.episodes.stream().map(DownloadService::sxe).toList(), client.name(), actor);
        return torrent.hash();
    }

    private record Torrent(String hash, String magnet, byte[] file) {
    }

    /** {@code torrent.added} (decision 156); not being able to tell it never undoes the grab. */
    @SuppressWarnings("checkstyle:parameternumber")
    private void tellAdded(DownloadClient client, Torrent torrent, RemoteEpisode remote, String subject, Double ratio,
                           Integer seedTime, String actor) {
        ReleaseInfo release = remote.release;
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("subject", subject);
        metadata.put("release", release.title());
        metadata.put("indexer", release.indexer());
        metadata.put("indexerId", release.indexerId());
        metadata.put("infoUrl", release.infoUrl());
        metadata.put("publishedDate", release.publishDate() == null ? null : release.publishDate().toString());
        metadata.put("quality", remote.parsed.quality.toString());
        metadata.put("releaseGroup", remote.parsed.releaseGroup);
        metadata.put("customFormatScore", remote.customFormatScore);
        metadata.put("releaseSource", remote.releaseSource);
        metadata.put("seriesId", remote.series.id());
        metadata.put("series", remote.series.title());
        metadata.put("episodeIds", remote.episodeIds());
        metadata.put("seedRatio", ratio);
        metadata.put("seedTimeMinutes", seedTime);
        try {
            torrentEvents.grabbed(client, torrent.hash(), release.title(), torrent.file(), metadata, actor);
        } catch (RuntimeException e) {
            LOG.warn("Grabbed {}, but its torrent.added was not told: {}", release.title(), e.getMessage());
        }
    }

    /** The .torrent from the release's link, or the magnet link it redirects to or the indexer gives. */
    private Torrent fetch(ReleaseInfo release) {
        String url = release.downloadUrl();
        if (url != null && url.startsWith("magnet:")) {
            return magnet(url);
        }
        for (int hop = 0; url != null && hop < 5; hop++) {
            HttpResponse<byte[]> response;
            try {
                response = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
                        .header("User-Agent", "Catasonarr").GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            } catch (IOException e) {
                if (release.magnetUrl() != null) {
                    return magnet(release.magnetUrl());
                }
                throw new TorrentClient.ClientException("Unable to fetch the torrent: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new TorrentClient.ClientException("Interrupted");
            }
            int status = response.statusCode();
            if (status >= 300 && status < 400) {
                String location = response.headers().firstValue("Location").orElse(null);
                if (location != null && location.startsWith("magnet:")) {
                    return magnet(location);
                }
                url = location == null ? null : URI.create(url).resolve(location).toString();
                continue;
            }
            if (status >= 400) {
                if (release.magnetUrl() != null) {
                    return magnet(release.magnetUrl());
                }
                throw new TorrentClient.ClientException("The indexer answered HTTP " + status + " for the torrent");
            }
            try {
                return new Torrent(TorrentFiles.torrentHash(response.body()), null, response.body());
            } catch (IllegalArgumentException e) {
                if (release.magnetUrl() != null) {
                    return magnet(release.magnetUrl());
                }
                throw new TorrentClient.ClientException("The indexer did not send a .torrent file");
            }
        }
        if (release.magnetUrl() != null) {
            return magnet(release.magnetUrl());
        }
        throw new TorrentClient.ClientException("The release has no download link");
    }

    private static Torrent magnet(String magnet) {
        String hash = TorrentFiles.magnetHash(magnet);
        if (hash == null) {
            throw new TorrentClient.ClientException("The magnet link has no hash");
        }
        return new Torrent(hash, magnet, null);
    }

    private static String sxe(Episode e) {
        return String.format("S%02dE%02d", e.seasonNumber(), e.episodeNumber());
    }

    private static Double decimal(Object o) {
        if (o == null || o.toString().isBlank()) {
            return null;
        }
        try {
            return Double.parseDouble(o.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer integer(Object o) {
        Double d = decimal(o);
        return d == null ? null : d.intValue();
    }
}
