package com.catacumbas69.catasonarr.download;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class QBittorrentClientTest {

    @Test
    void shortly_givesAShortPieceOfTheAnswer_forAnError() {
        assertThat(QBittorrentClient.shortly(null)).isEmpty();
        assertThat(QBittorrentClient.shortly("  ")).isEmpty();
        assertThat(QBittorrentClient.shortly(" Fails. ")).isEqualTo(": Fails.");
        assertThat(QBittorrentClient.shortly("x".repeat(300))).hasSize(2 + 160 + 1);
    }
}
