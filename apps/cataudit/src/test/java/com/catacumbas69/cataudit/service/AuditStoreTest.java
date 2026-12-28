package com.catacumbas69.cataudit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;

class AuditStoreTest {

    @Test
    void filter_withoutValues_matchesEverything() {
        Document query = AuditStore.filter(new AuditQuery(null, " ", null, null, null, null, null, 0, 50))
                .getQueryObject();

        assertThat(query).isEmpty();
    }

    @Test
    void filter_combinesEveryValue() {
        Document query = AuditStore.filter(new AuditQuery("catapulsar", "topic", "created", "persistent://a/",
                "10.0.0.1", Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"), 0, 50))
                .getQueryObject();

        // Instants are converted by Spring Data when the query runs, so compare the documents, not JSON.
        List<Document> parts = query.getList("$and", Document.class);
        assertThat(parts).contains(new Document("app", "catapulsar"), new Document("entity", "topic"),
                new Document("action", "created"), new Document("actor", "10.0.0.1"),
                new Document("time", new Document("$gte", Instant.parse("2026-10-01T00:00:00Z"))
                        .append("$lt", Instant.parse("2026-11-01T00:00:00Z"))));
        assertThat(parts.toString()).contains("subject", "persistent://a/");
    }

    @Test
    void filter_byFlow_findsItsEvents() {
        Document query = AuditStore.filter(new AuditQuery(null, null, null, null, null, "flow-1", null, null, 0, 50,
                null, false)).getQueryObject();

        assertThat(query.getList("$and", Document.class)).containsExactly(new Document("trackingId", "flow-1"));
    }

    @Test
    void order_byAColumn_thenNewestFirst_andTimeByDefault() {
        assertThat(AuditStore.order(query("subject", true)).toString()).isEqualTo("subject: ASC,time: DESC,_id: ASC");
        assertThat(AuditStore.order(query("event", false)).toString())
                .isEqualTo("entity: DESC,action: DESC,time: DESC,_id: DESC");
        assertThat(AuditStore.order(query(null, false)).toString()).isEqualTo("time: DESC,_id: DESC");
        assertThat(AuditStore.order(query("nonsense", true)).toString()).isEqualTo("time: ASC,_id: ASC");
    }

    @Test
    void filter_byKinds_text_series_andWho_combinesThem() {
        String query = more(new AuditMore(List.of("episodefile.added@app", "series"), List.of("task", "command@apiKey"),
                "Damascus (NE)", 12, "user"));

        assertThat(query).contains("$or", "$nor", "episodefile", "added", "catasonarr", "task", "^api-key@")
                .contains("\\QDamascus (NE)\\E", "details.value").contains("seriesId", "\\(12\\)$");
    }

    @Test
    void filter_byRecyclarr_isItsOwnActor_notAnyKey() {
        assertThat(more(new AuditMore(List.of(), List.of(), null, null, "recyclarr")))
                .contains("api-key@recyclarr").doesNotContain("^api-key@");
    }

    @Test
    void filter_byBlankMore_addsNothing() {
        assertThat(more(new AuditMore(List.of(" "), List.of(), " ", null, "")))
                .isEqualTo(more(AuditMore.NONE)).doesNotContain("$or", "$nor");
    }

    @Test
    void aPlace_isBoundByItsTime_andTellsTheSameTimeApartById() {
        Instant time = Instant.parse("2026-12-22T22:36:10.123Z");

        assertThat(place(AuditCursor.parse("2026-12-22T22:36:10.123Z_a_b", true))).containsExactly(
                new Document("app", "catasonarr"), new Document("time", new Document("$lte", time)),
                new Document("$or", List.of(new Document("time", new Document("$lt", time)),
                        new Document("time", time).append("_id", new Document("$lt", "a_b")))));
        assertThat(place(new AuditCursor(time, "a", false)).toString()).contains("$gte", "$gt").doesNotContain("$lt");
        assertThatThrownBy(() -> AuditCursor.parse("yesterday_a", true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AuditCursor.parse("2026-12-22T22:36:10Z", true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theSummary_countsEachKindOnEachDay_ofTheZone() {
        assertThat(AuditStore.group(ZoneId.of("Europe/Lisbon")).toJson()).contains("$dateToString",
                "\"timezone\": \"Europe/Lisbon\"", "\"entity\": \"$entity\"", "\"$sum\": 1");

        AuditSummary summary = AuditSummary.of(List.of(new AuditSummary.Cell("series.added", "2026-12-02", 2),
                new AuditSummary.Cell("episodefile.added", "2026-12-01", 5),
                new AuditSummary.Cell("episodefile.added", "2026-12-02", 1)));

        assertThat(summary.total()).isEqualTo(8);
        assertThat(summary.kinds()).containsExactly(new AuditSummary.Count("episodefile.added", 6),
                new AuditSummary.Count("series.added", 2));
        assertThat(summary.days()).containsExactly(new AuditSummary.Count("2026-12-01", 5),
                new AuditSummary.Count("2026-12-02", 3));
    }

    private static List<Document> place(AuditCursor cursor) {
        return AuditStore.place(new AuditQuery("catasonarr", null, null, null, null, null, null, null, 0, 50, null,
                false, AuditMore.NONE, cursor, false)).stream().map(Criteria::getCriteriaObject).toList();
    }

    private static String more(AuditMore more) {
        return AuditStore.filter(new AuditQuery("catasonarr", null, null, null, null, null, null, null, 0, 50, null,
                false, more, null, true)).getQueryObject().toString();
    }

    private static AuditQuery query(String sort, boolean ascending) {
        return new AuditQuery(null, null, null, null, null, null, null, null, 0, 50, sort, ascending);
    }
}
