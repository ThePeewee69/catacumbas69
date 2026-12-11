package com.catacumbas69.catasonarr.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.aggregation.AggregationUpdate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.core.query.UpdateDefinition;

/** Decision 170: every update says when it changed the record, so a backup's load keeps what is newer. */
class UpdatedAtConfigTest {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void anUpdate_alsoSetsUpdatedAt_andTheCallersUpdateIsLeftAsItWas() {
        Update update = Update.update("monitored", true).inc("count", 1);

        UpdateDefinition stamped = UpdatedAtConfig.StampingMongoTemplate.stamped(update, CLOCK);

        Document set = stamped.getUpdateObject().get("$set", Document.class);
        assertThat(set).containsEntry("monitored", true).containsEntry(UpdatedAtConfig.FIELD, Date.from(NOW));
        assertThat(stamped.getUpdateObject().get("$inc", Document.class)).containsEntry("count", 1);
        assertThat(update.getUpdateObject().get("$set", Document.class)).doesNotContainKey(UpdatedAtConfig.FIELD);
    }

    @Test
    void anUpdateThatSetsItItself_orAPipeline_isAsItIs() {
        Update own = Update.update(UpdatedAtConfig.FIELD, new Date(0));
        UpdateDefinition pipeline = AggregationUpdate.update().set("a").toValue(1);

        assertThat(UpdatedAtConfig.StampingMongoTemplate.stamped(own, CLOCK)).isSameAs(own);
        assertThat(UpdatedAtConfig.StampingMongoTemplate.stamped(pipeline, CLOCK)).isSameAs(pipeline);
        assertThat(List.of(own.getUpdateObject().get("$set", Document.class).get(UpdatedAtConfig.FIELD)))
                .containsExactly(new Date(0));
    }
}
