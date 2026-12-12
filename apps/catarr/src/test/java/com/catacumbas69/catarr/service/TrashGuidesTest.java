package com.catacumbas69.catarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.config.CatarrProperties;
import com.catacumbas69.catarr.model.CustomFormat;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.web.client.RestClient;

/** Decision 152: the TRaSH Guides' custom formats, and matching ours with them by name. */
class TrashGuidesTest {

    private static final String X265 = """
            {
              "trash_id": "47435ece6b99a0b477caf360e79ba0bb",
              "trash_scores": { "default": -10000 },
              "name": "x265 (HD)",
              "includeCustomFormatWhenRenaming": false,
              "specifications": [
                { "name": "x265", "implementation": "ReleaseTitleSpecification", "negate": false,
                  "required": true, "fields": { "value": "[xh][ ._-]?265|\\\\bHEVC(\\\\b|\\\\d)" } },
                { "name": "Not 2160p", "implementation": "ResolutionSpecification", "negate": true,
                  "required": true, "fields": { "value": 2160 } }
              ]
            }
            """;

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final QualityService quality = mock(QualityService.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-06T04:17:00Z"), ZoneOffset.UTC);
    private final TrashGuides trash = new TrashGuides(mock(RestClient.class),
            new CatarrProperties(null, null, null, null,
                    new CatarrProperties.Trash("https://api.github.com", "https://raw.githubusercontent.com",
                            "TRaSH-Guides/Guides", "master", Duration.ofHours(24)), null),
            mongo, quality, events, clock,
            // A real tracker on its own mocks: it runs the work it is given (orch.md decision 153)
            new com.catacumbas69.catarr.tasks.TaskTracker(mock(MongoTemplate.class), mock(CatarrEvents.class),
                    clock, Duration.ofDays(7), new CatarrCollections("catasonarr_"),
                    new CatarrApp("catasonarr", "Catasonarr")),
            new CatarrCollections("catasonarr_"));

    @Test
    void aGuideFile_readsAsSonarrsFormat() {
        TrashGuides.TrashFormat f = trash.parse(X265);

        assertThat(f.trashId()).isEqualTo("47435ece6b99a0b477caf360e79ba0bb");
        assertThat(f.name()).isEqualTo("x265 (HD)");
        assertThat(f.score(null)).isEqualTo(-10000);
        assertThat(f.specifications()).hasSize(2);
        assertThat(f.specifications().get(1).negate()).isTrue();
        assertThat(f.specifications().get(1).values()).containsEntry("value", 2160);
        assertThat(f.toFormat(4).trashId()).isEqualTo(f.trashId());
    }

    @Test
    void ourFormats_getTheGuidesId_byName_caseIgnored() {
        when(mongo.findById("trashCatalogue", Document.class, "catasonarr_config"))
                .thenReturn(new Document("fetchedAt", Date.from(clock.instant())));
        Document kept = new Document("_id", "47435ece6b99a0b477caf360e79ba0bb").append("name", "x265 (HD)")
                .append("includeCustomFormatWhenRenaming", false).append("specifications", List.of())
                .append("scores", new Document("default", -10000));
        when(mongo.findAll(Document.class, "catasonarr_trashformats")).thenReturn(List.of(kept));
        when(quality.formats()).thenReturn(List.of(new CustomFormat(1, "X265 (hd)", false, List.of()),
                new CustomFormat(2, "WEB", false, List.of()),
                new CustomFormat(3, "Has one", false, List.of(), "abc")));

        TrashGuides.Match match = trash.match("hugo");

        assertThat(match.matched()).containsExactly(Map.entry("X265 (hd)", "47435ece6b99a0b477caf360e79ba0bb"));
        assertThat(match.unmatched()).containsExactly("WEB");
        verify(quality).setTrashId(1, "47435ece6b99a0b477caf360e79ba0bb");
        verify(quality, never()).setTrashId(eq(3), anyString());
        verify(events).action(eq("customformat"), eq("trashMatched"), anyString(), eq("hugo"), anyMap());
    }
}
