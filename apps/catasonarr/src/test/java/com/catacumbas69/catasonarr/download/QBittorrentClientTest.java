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

    @Test
    void sessionCookie_ofQBittorrent4And5() {
        assertThat(QBittorrentClient.sessionCookie("SID")).isTrue();
        assertThat(QBittorrentClient.sessionCookie("QBT_SID_8080")).isTrue();
        assertThat(QBittorrentClient.sessionCookie("other")).isFalse();
    }
}
