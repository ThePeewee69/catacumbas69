package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Decision 152: the YAML of recyclarr.yml and catasonarr.yml. */
class YamlTextTest {

    @Test
    void recyclarrsTags_areKeptAsText() {
        Map<String, Object> y = YamlText.load("base_url: !env_var CATASONARR_URL\napi_key: !secret key\n");

        assertThat(y).containsEntry("base_url", "!env_var CATASONARR_URL").containsEntry("api_key", "!secret key");
    }

    @Test
    void javaTypes_andRepeatedKeys_areRefused() {
        assertThatThrownBy(() -> YamlText.load("!!java.io.File [x]")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> YamlText.load("a: 1\na: 2\n")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> YamlText.load("- a\n")).hasMessageContaining("mapping");
    }

    @Test
    void quotedText_readsBackTheSame() {
        String name = "Séries \"1080p\" \\ tab\there";

        assertThat(YamlText.load("name: " + YamlText.q(name) + "\n")).containsEntry("name", name);
    }

    @Test
    void sizes_wholeWithoutDecimals_andUnlimited() {
        assertThat(YamlText.size(45.0)).isEqualTo("45");
        assertThat(YamlText.size(17.1)).isEqualTo("17.1");
        assertThat(YamlText.size((Double) null)).isEqualTo("unlimited");
        assertThat(YamlText.size("unlimited", "max")).isNull();
        assertThat(YamlText.size(45, "max")).isEqualTo(45.0);
        assertThatThrownBy(() -> YamlText.size("big", "max")).hasMessageContaining("number or unlimited");
    }

    @Test
    void values_ofTheWrongKind_sayWhere() {
        assertThatThrownBy(() -> YamlText.integer("x", "min_format_score")).hasMessageContaining("min_format_score");
        assertThatThrownBy(() -> YamlText.bool("yes please", "default")).hasMessageContaining("default");
        assertThat(YamlText.list(null, "x")).isEqualTo(List.of());
    }
}
