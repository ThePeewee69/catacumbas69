package com.catacumbas69.catarr.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Orch.md decision 122: what ffprobe says of HDR, as Sonarr reads it. */
class MediaInfoReaderTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode side(String json) throws Exception {
        return JSON.readTree(json);
    }

    @Test
    void hdr_followsSonarrsRules() throws Exception {
        JsonNode dovi = side("{\"side_data_type\":\"DOVI configuration record\",\"dv_bl_signal_compatibility_id\":1}");
        JsonNode plus = side("{\"side_data_type\":\"HDR Dynamic Metadata SMPTE2094-40 (HDR10+)\"}");
        JsonNode mastering = side("{\"side_data_type\":\"Mastering display metadata\"}");

        assertThat(MediaInfoReader.hdr(8, "bt2020", "smpte2084", List.of(mastering))).isEmpty();
        assertThat(MediaInfoReader.hdr(10, "bt2020", "smpte2084", List.of(dovi))).isEqualTo("DV HDR10");
        assertThat(MediaInfoReader.hdr(10, "bt2020", "smpte2084", List.of(dovi, plus))).isEqualTo("DV HDR10Plus");
        assertThat(MediaInfoReader.hdr(10, "bt2020", "smpte2084", List.of(plus))).isEqualTo("HDR10Plus");
        assertThat(MediaInfoReader.hdr(10, "bt2020", "smpte2084", List.of(mastering))).isEqualTo("HDR10");
        assertThat(MediaInfoReader.hdr(10, "bt2020", "smpte2084", List.of())).isEqualTo("PQ");
        assertThat(MediaInfoReader.hdr(10, "bt2020", "arib-std-b67", List.of())).isEqualTo("HLG");
        assertThat(MediaInfoReader.hdr(10, "bt709", "bt709", List.of())).isEmpty();
    }
}
