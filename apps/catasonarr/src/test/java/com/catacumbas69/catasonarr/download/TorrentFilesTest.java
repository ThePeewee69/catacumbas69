package com.catacumbas69.catasonarr.download;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catasonarr.model.TorrentFile;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The files a .torrent file lists (decision 156). */
class TorrentFilesTest {

    @Test
    void aTorrentOfOneFile_listsItsName() {
        byte[] torrent = "d4:infod6:lengthi42e4:name12:Show.S01.mkvee".getBytes(StandardCharsets.ISO_8859_1);

        assertThat(TorrentFiles.files(torrent)).containsExactly(new TorrentFile("Show.S01.mkv", 42));
    }

    @Test
    void notATorrent_listsNothing() {
        assertThat(TorrentFiles.files("<html>".getBytes(StandardCharsets.UTF_8))).isEmpty();
    }
}
