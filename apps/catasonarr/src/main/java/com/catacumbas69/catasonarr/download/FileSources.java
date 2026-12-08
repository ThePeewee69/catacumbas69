package com.catacumbas69.catasonarr.download;

import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.History;
import com.catacumbas69.catasonarr.service.HistoryService;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * The torrents episode files came from (orch.md decision 157). An import moves the video out of the torrent's
 * folder, so a torrent still in its client keeps only what was left (samples, .nfo, folders) and seeds nothing:
 * when its files or its series are deleted, Catasonarr can ask the client to remove it with its files.
 */
@Service
public class FileSources {

    /**
     * Where an episode file came from.
     *
     * @param episodeFileId the file
     * @param downloadId the torrent's hash, or {@code null} when the file was not imported from a download
     * @param torrent the torrent's name in its client, or {@code null} when it is no longer there
     * @param client the client's name, or {@code null}
     * @param inClient whether the torrent is still in its client
     */
    public record Source(int episodeFileId, String downloadId, String torrent, String client, boolean inClient) {
    }

    /**
     * A torrent of a series still in its client.
     *
     * @param downloadId its hash
     * @param torrent its name
     * @param client its client
     * @param state where it stands, e.g. {@code downloading} or {@code imported}
     */
    public record SeriesTorrent(String downloadId, String torrent, String client, String state) {
    }

    private final HistoryService history;
    private final TrackedDownloadService tracked;

    /**
     * Creates the service.
     *
     * @param history the imports, which name each file's torrent
     * @param tracked the torrents in the clients
     */
    public FileSources(HistoryService history, TrackedDownloadService tracked) {
        this.history = history;
        this.tracked = tracked;
    }

    /**
     * Where some files came from.
     *
     * @param files the files
     * @return one source per file
     */
    public List<Source> of(Collection<EpisodeFile> files) {
        return files.stream().map(this::of).toList();
    }

    /**
     * The torrents of a series still in its clients, whatever their state.
     *
     * @param seriesId the series
     * @return the torrents
     */
    public List<SeriesTorrent> ofSeries(int seriesId) {
        return tracked.inClients().stream().filter(t -> t.series != null && t.series.id() == seriesId)
                .map(t -> new SeriesTorrent(t.item.downloadId(), t.item.title(), t.item.clientName(), t.state))
                .toList();
    }

    /**
     * Removes from their clients the torrents some files came from, each once, with their files.
     *
     * @param sources the files' sources, read before the files were deleted
     * @param actor who asked
     * @return how many torrents were removed
     */
    public int removeTorrents(Collection<Source> sources, String actor) {
        Set<String> hashes = new LinkedHashSet<>();
        sources.stream().filter(Source::inClient).forEach(s -> hashes.add(s.downloadId()));
        return (int) hashes.stream()
                .filter(h -> tracked.removeTorrent(h, TorrentEvents.REMOVED_FILE_DELETED, actor)).count();
    }

    /**
     * Removes from their clients a series' torrents, with their files.
     *
     * @param seriesId the series
     * @param actor who asked
     * @return how many torrents were removed
     */
    public int removeSeriesTorrents(int seriesId, String actor) {
        return (int) ofSeries(seriesId).stream()
                .filter(t -> tracked.removeTorrent(t.downloadId(), TorrentEvents.REMOVED_SERIES_DELETED, actor))
                .count();
    }

    private Source of(EpisodeFile file) {
        String downloadId = history.importOf(file.id()).map(History::downloadId).orElse(null);
        if (downloadId == null || downloadId.isBlank()) {
            return new Source(file.id(), null, null, null, false);
        }
        Optional<TrackedDownload> t = tracked.find(downloadId);
        return new Source(file.id(), downloadId, t.map(d -> d.item.title()).orElse(null),
                t.map(d -> d.item.clientName()).orElse(null), t.isPresent());
    }
}
