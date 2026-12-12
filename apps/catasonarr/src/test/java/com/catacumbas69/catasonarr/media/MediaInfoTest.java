package com.catacumbas69.catasonarr.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catarr.model.MediaInfo;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class MediaInfoTest {

    private static MediaInfo info(String video, String videoId, String audio, String audioId, String profile,
                                  double channels, String layout) {
        return new MediaInfo(11, "matroska", video, videoId, null, 0, 8, 0, null, null, "", 1080, 1920, 23.976, audio,
                audioId, profile, 0, channels, layout, 1, List.of("eng"), List.of(), 2700, "Progressive");
    }

    @Test
    void videoCodec_takesTheReleasesSpelling() {
        MediaInfo h264 = info("h264", "", "aac", "", "", 2, "stereo");

        assertThat(MediaInfoFormatter.videoCodec(h264, "Show.S01E01.1080p.WEB-DL.x264-GRP")).isEqualTo("x264");
        assertThat(MediaInfoFormatter.videoCodec(h264, "Show.S01E01.1080p.WEB-DL.AVC-GRP")).isEqualTo("AVC");
        assertThat(MediaInfoFormatter.videoCodec(h264, null)).isEqualTo("h264");
        assertThat(MediaInfoFormatter.videoCodec(info("hevc", "", "aac", "", "", 2, null), null)).isEqualTo("h265");
    }

    @Test
    void audio_codecsAndChannels() {
        assertThat(MediaInfoFormatter.audioCodec(info("h264", "", "eac3", "ec+3", "", 6, "5.1(side)"), null))
                .isEqualTo("EAC3 Atmos");
        assertThat(MediaInfoFormatter.audioCodec(info("h264", "", "dts", "", "DTS-HD MA", 8, "7.1"), null))
                .isEqualTo("DTS-HD MA");
        assertThat(MediaInfoFormatter.audioCodec(info("h264", "", "truehd", "thd+", "", 8, "7.1"), null))
                .isEqualTo("TrueHD Atmos");
        assertThat(MediaInfoFormatter.audioChannels(info("h264", "", "eac3", "", "", 6, "5.1(side)")))
                .isEqualByComparingTo(new BigDecimal("5.1"));
        assertThat(MediaInfoFormatter.audioChannels(info("h264", "", "aac", "", "", 2, "stereo")))
                .isEqualByComparingTo(new BigDecimal("2"));
    }
}
