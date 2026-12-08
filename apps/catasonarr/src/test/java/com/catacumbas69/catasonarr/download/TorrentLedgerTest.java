package com.catacumbas69.catasonarr.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.catacumbas69.catasonarr.model.KnownTorrent;
import com.catacumbas69.catasonarr.model.TorrentFile;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/** Decision 160: a file found on disk is tied to the torrent that brought it, by its name and size. */
class TorrentLedgerTest {

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final TorrentLedger ledger = new TorrentLedger(mongo);

    @Test
    void aFileFoundOnDisk_isTheNewestTorrentWithAFileOfThatNameAndSize() {
        KnownTorrent older = torrent("A", "flow-a", "2026-12-01T10:00:00Z",
                new TorrentFile("Andor.S01E01.1080p/Andor.S01E01.1080p.mkv", 1000));
        KnownTorrent newer = torrent("B", "flow-b", "2026-12-05T10:00:00Z",
                new TorrentFile("Andor.S01E01.1080p.mkv", 1000));
        KnownTorrent otherName = torrent("C", "flow-c", "2026-12-07T10:00:00Z",
                new TorrentFile("Andor.S01E02.1080p.mkv", 1000));
        when(mongo.find(any(Query.class), eq(KnownTorrent.class))).thenReturn(List.of(older, newer, otherName));

        assertThat(ledger.withFile("Andor.S01E01.1080p.mkv", 1000)).map(KnownTorrent::trackingId)
                .contains("flow-b");
    }

    @Test
    void aFileOfAnotherSize_isNoTorrents() {
        KnownTorrent t = torrent("A", "flow-a", "2026-12-01T10:00:00Z", new TorrentFile("x/Andor.mkv", 1000));
        when(mongo.find(any(Query.class), eq(KnownTorrent.class))).thenReturn(List.of(t));

        assertThat(ledger.withFile("Andor.mkv", 999)).isEmpty();
        assertThat(ledger.withFile("dor.mkv", 1000)).isEmpty();
    }

    private static KnownTorrent torrent(String hash, String flow, String added, TorrentFile file) {
        return new KnownTorrent(KnownTorrent.id(1, hash), 1, hash, hash, "outside", flow, Instant.parse(added), null,
                List.of(file), null);
    }
}
