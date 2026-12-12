package com.catacumbas69.catasonarr.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.download.ClientItem;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.History;
import com.catacumbas69.catasonarr.service.HistoryService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Decision 157: the torrent each file came from, removed once with what was left in it. */
class FileSourcesTest {

    private final HistoryService history = mock(HistoryService.class);
    private final TrackedDownloadService tracked = mock(TrackedDownloadService.class);
    private final FileSources sources = new FileSources(history, tracked);

    @Test
    void aFileImportedFromATorrentStillInItsClient_namesIt() {
        EpisodeFile pack1 = file(1);
        EpisodeFile pack2 = file(2);
        EpisodeFile byHand = file(3);
        when(history.importOf(1)).thenReturn(Optional.of(imported("PACK")));
        when(history.importOf(2)).thenReturn(Optional.of(imported("PACK")));
        when(history.importOf(3)).thenReturn(Optional.empty());
        TrackedDownload t = new TrackedDownload(new ClientItem(1, "qBittorrent", "PACK", "Show.S01.1080p", "tv",
                100, 0, null, "completed", null, null, 2.0));
        when(tracked.find("PACK")).thenReturn(Optional.of(t));
        when(tracked.removeTorrent("PACK", TorrentEvents.REMOVED_FILE_DELETED, "hugo")).thenReturn(true);

        List<FileSources.Source> found = sources.of(List.of(pack1, pack2, byHand));

        assertThat(found).containsExactly(
                new FileSources.Source(1, "PACK", "Show.S01.1080p", "qBittorrent", true),
                new FileSources.Source(2, "PACK", "Show.S01.1080p", "qBittorrent", true),
                new FileSources.Source(3, null, null, null, false));
        assertThat(sources.removeTorrents(found, "hugo")).isEqualTo(1);
        verify(tracked, times(1)).removeTorrent("PACK", TorrentEvents.REMOVED_FILE_DELETED, "hugo");
    }

    @Test
    void aTorrentNoLongerInItsClient_isNotRemoved() {
        when(history.importOf(1)).thenReturn(Optional.of(imported("GONE")));
        when(tracked.find("GONE")).thenReturn(Optional.empty());

        List<FileSources.Source> found = sources.of(List.of(file(1)));

        assertThat(found.get(0).inClient()).isFalse();
        assertThat(sources.removeTorrents(found, "hugo")).isZero();
        verify(tracked, never()).removeTorrent(anyString(), anyString(), anyString());
    }

    private static History imported(String downloadId) {
        return new History(1, 9, 7, "Show.S01.1080p", null, List.of(), Instant.parse("2026-12-01T10:00:00Z"),
                HistoryService.DOWNLOAD_FOLDER_IMPORTED, downloadId, Map.of("fileId", "1"));
    }

    private static EpisodeFile file(int id) {
        EpisodeFile f = mock(EpisodeFile.class);
        when(f.id()).thenReturn(id);
        return f;
    }
}
