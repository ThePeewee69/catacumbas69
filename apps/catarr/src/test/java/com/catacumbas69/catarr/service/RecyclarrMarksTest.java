package com.catacumbas69.catarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.config.CatarrCollections;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;

/** Decision 152: what is Recyclarr's. */
class RecyclarrMarksTest {

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final RecyclarrMarks marks = new RecyclarrMarks(mongo, events, new CatarrCollections("catasonarr_"));

    @Test
    void marking_isKept_andSendsItsEvent() {
        marks.profile(7, "Séries 1080p", true, "recyclarr");

        ArgumentCaptor<Document> kept = ArgumentCaptor.forClass(Document.class);
        verify(mongo).save(kept.capture(), eq("catasonarr_config"));
        assertThat(kept.getValue().getList("profiles", Integer.class)).containsExactly(7);
        verify(events).action(eq("recyclarr"), eq("marked"), eq("Séries 1080p (7)"), eq("recyclarr"), anyMap());
    }

    @Test
    void whatIsMarkedAlready_changesNothing() {
        when(mongo.findById("recyclarrManaged", Document.class, "catasonarr_config"))
                .thenReturn(new Document("profiles", List.of(7)).append("formats", List.of(3)));

        marks.profile(7, "Séries 1080p", true, "recyclarr");
        marks.format(4, "x265", false, "hugo");

        verify(mongo, never()).save(any(Document.class), anyString());
        assertThat(marks.marked().profiles()).containsExactly(7);
        assertThat(marks.marked().formats()).containsExactly(3);
    }
}
