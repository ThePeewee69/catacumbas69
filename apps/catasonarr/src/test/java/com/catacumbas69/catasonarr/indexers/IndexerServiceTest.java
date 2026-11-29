package com.catacumbas69.catasonarr.indexers;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.catacumbas69.catasonarr.service.BadRequestException;
import com.catacumbas69.catasonarr.service.CatasonarrEvents;
import com.catacumbas69.catasonarr.service.Sequences;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

class IndexerServiceTest {

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final TorznabClient torznab = mock(TorznabClient.class);
    private final CatasonarrEvents events = mock(CatasonarrEvents.class);
    private final IndexerService service = new IndexerService(mongo, mock(Sequences.class), torznab, events);

    @Test
    void test_newznab_asProwlarrsAppTestSendsIt_passesUntested() {
        Map<String, Object> body = Map.of("id", 0, "name", "Test", "implementation", "Newznab",
                "fields", List.of(Map.of("name", "baseUrl", "value", "http://prowlarr.catacumbas69.com:8080/0/")));

        assertThatCode(() -> service.test(body)).doesNotThrowAnyException();
        verifyNoInteractions(torznab, mongo, events);
    }

    @Test
    void test_torznabWithoutItsUrl_isStillRefused() {
        Map<String, Object> body = Map.of("name", "Indexer", "implementation", "Torznab", "fields", List.of());

        assertThatThrownBy(() -> service.test(body)).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("URL");
        verifyNoInteractions(torznab);
    }
}
