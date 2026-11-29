package com.catacumbas69.catasonarr.providers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.catacumbas69.catasonarr.service.BadRequestException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProviderResourcesTest {

    @SuppressWarnings("unchecked")
    private static List<String> fieldNames(Map<String, Object> schema) {
        return ((List<Map<String, Object>>) schema.get("fields")).stream().map(f -> (String) f.get("name")).toList();
    }

    private static Map<String, Object> schema(String implementation) {
        return ProviderResources.indexerSchema().stream()
                .filter(s -> implementation.equals(s.get("implementation"))).findFirst().orElseThrow();
    }

    @Test
    void indexerSchema_hasNewznabAndTorznab_asProwlarrsAppTestLooksForBoth() {
        assertThat(ProviderResources.indexerSchema()).extracting(s -> s.get("implementation"))
                .containsExactlyInAnyOrder("Newznab", "Torznab");
    }

    @Test
    void indexerSchema_newznab_isUsenet_withTheFieldsProwlarrFills() {
        Map<String, Object> newznab = schema("Newznab");

        assertThat(newznab.get("protocol")).isEqualTo("usenet");
        assertThat(newznab.get("configContract")).isEqualTo("NewznabSettings");
        assertThat(fieldNames(newznab)).contains("baseUrl", "apiPath", "apiKey", "categories", "animeCategories",
                "animeStandardFormatSearch").doesNotContain("minimumSeeders", "seedCriteria.seedRatio");
    }

    @Test
    void indexerSchema_torznab_isTorrent_withTheSeedFields() {
        Map<String, Object> torznab = schema("Torznab");

        assertThat(torznab.get("protocol")).isEqualTo("torrent");
        assertThat(fieldNames(torznab)).contains("baseUrl", "apiPath", "apiKey", "categories", "minimumSeeders",
                "seedCriteria.seedRatio", "seedCriteria.seedTime", "seedCriteria.seasonPackSeedTime",
                "rejectBlocklistedTorrentHashesWhileGrabbing");
    }

    @Test
    void newznab_isKnownByItsImplementation() {
        assertThat(ProviderResources.newznab(Map.of("implementation", "Newznab"))).isTrue();
        assertThat(ProviderResources.newznab(Map.of("implementation", "newznab"))).isTrue();
        assertThat(ProviderResources.newznab(Map.of("implementation", "Torznab"))).isFalse();
        assertThat(ProviderResources.newznab(Map.of())).isFalse();
    }

    @Test
    void aNewznabIndexer_isStillNeverKept() {
        Map<String, Object> body = Map.of("implementation", "Newznab", "name", "Usenet (Prowlarr)",
                "fields", List.of(Map.of("name", "baseUrl", "value", "http://prowlarr/1/")));

        assertThatThrownBy(() -> ProviderResources.indexer(0, body, null))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("only takes Torznab");
    }

    @Test
    void newznab_isNotADownloadClient() {
        assertThat(ProviderSchema.byName("Newznab")).isNull();
    }
}
