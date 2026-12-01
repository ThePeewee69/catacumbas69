package com.catacumbas69.catasonarr.jackett;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.catacumbas69.catasonarr.model.Indexer;
import com.catacumbas69.catasonarr.model.JackettSettings;
import com.catacumbas69.catasonarr.service.BadRequestException;
import java.util.List;
import org.junit.jupiter.api.Test;

class JackettServiceTest {

    private static final String INDEXERS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <indexers>
              <indexer id="1337x" configured="true">
                <title>1337x</title>
                <caps>
                  <searching><tv-search available="yes" supportedParams="q,season,ep"/></searching>
                  <categories>
                    <category id="2000" name="Movies"/>
                    <category id="5000" name="TV"><subcat id="5040" name="TV/HD"/><subcat id="5070" name="TV/Anime"/>
                    </category>
                  </categories>
                </caps>
              </indexer>
              <indexer id="moviesonly" configured="true">
                <title>Movies only</title>
                <caps><categories><category id="2000" name="Movies"/></categories></caps>
              </indexer>
              <indexer id="notv" configured="true">
                <title>No TV search</title>
                <caps>
                  <searching><tv-search available="no"/></searching>
                  <categories><category id="5000" name="TV"/></categories>
                </caps>
              </indexer>
            </indexers>
            """;

    @Test
    void parse_keepsTheConfiguredOnes_thatSearchTv_withTheirTvAndAnimeCategories() {
        List<JackettService.JackettIndexer> found = JackettService.parse(INDEXERS);

        assertThat(found).containsExactly(
                new JackettService.JackettIndexer("1337x", "1337x", List.of(5000, 5040), List.of(5070)));
    }

    @Test
    void parse_anError_isTold() {
        assertThatThrownBy(() -> JackettService.parse("<error code=\"100\" description=\"Invalid API Key\"/>"))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("Invalid API Key");
    }

    @Test
    void indexer_isATorznabFeedOfJackettsIndexer_markedAsJacketts() {
        JackettSettings s = new JackettSettings(JackettSettings.ID, "http://jackett.example:8080/jackett", "k", true,
                null, null);
        Indexer i = JackettService.indexer(0, s,
                new JackettService.JackettIndexer("1337x", "1337x", List.of(5000), List.of(5070)));

        assertThat(i.name()).isEqualTo("1337x (Jackett)");
        assertThat(i.settings().get("baseUrl"))
                .isEqualTo("http://jackett.example:8080/jackett/api/v2.0/indexers/1337x/results/torznab");
        assertThat(i.settings().get(JackettService.JACKETT_ID)).isEqualTo("1337x");
        assertThat(JackettService.clean(" http://jackett.example:8080/jackett/ "))
                .isEqualTo("http://jackett.example:8080/jackett");
    }
}
