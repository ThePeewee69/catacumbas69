package com.catacumbas69.catasonarr.indexers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.catacumbas69.catasonarr.model.IndexerStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

class IndexerStatusServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-01T16:00:00Z");

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final IndexerStatusService status = service();

    private IndexerStatusService service() {
        when(mongo.findAll(IndexerStatus.class)).thenReturn(List.of());
        return new IndexerStatusService(mongo, Clock.fixed(NOW, ZoneOffset.UTC), "Europe/Lisbon");
    }

    @Test
    void failures_inARow_keepItOutLonger_andASuccessForgetsThem() {
        assertThat(status.failure(7, "The indexer answered HTTP 500").disabledTill()).isEqualTo(NOW.plusSeconds(60));
        assertThat(status.failure(7, "The indexer answered HTTP 500").disabledTill()).isEqualTo(NOW.plusSeconds(300));
        assertThat(status.disabled(7)).isPresent();
        assertThat(status.disabled(8)).isEmpty();

        status.success(7);

        assertThat(status.disabled(7)).isEmpty();
        assertThat(status.all()).isEmpty();
    }

    @Test
    void aFailedTest_keepsItOutAtLeastAnHour() {
        assertThat(status.failure(4, "Unable to connect", java.time.Duration.ofHours(1)).disabledTill())
                .isEqualTo(NOW.plusSeconds(3600));
    }

    @Test
    void prowlarrsDisabledTill_isWaitedFor_inItsTimeZone_atMostADay() {
        IndexerStatus s = status.failure(3,
                "Torznab error detected: Indexer is disabled till 12/01/2026 16:28:45 due to recent failures.");
        assertThat(s.disabledTill()).isEqualTo(Instant.parse("2026-12-01T16:28:45Z"));

        assertThat(status.prowlarrTill("Indexer is disabled till 12/09/2026 00:00:00 due to", NOW))
                .isEqualTo(NOW.plusSeconds(86400));
        assertThat(status.prowlarrTill("Indexer is disabled till 11/30/2026 10:00:00 due to", NOW)).isNull();
        assertThat(status.prowlarrTill("The indexer answered HTTP 500", NOW)).isNull();
    }
}
