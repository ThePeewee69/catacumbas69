package com.catacumbas69.catarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.model.NoticeRules;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

class NoticeServiceTest {

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final NoticeService service = new NoticeService(mongo, events);

    @Test
    void untilChosen_theCommandsSentWithTheApiKey_areNotTold() {
        Map<String, List<String>> rules = service.rules();

        assertThat(rules.get("hidden")).containsExactly("command.received@apiKey", "command.cancelled@apiKey");
        assertThat(rules.get("kinds")).containsExactly("command.cancelled", "command.received");
    }

    @Test
    void theKindsSeen_areListed_sorted_withThoseHidden() {
        when(mongo.findById(NoticeRules.ID, NoticeRules.class)).thenReturn(new NoticeRules(NoticeRules.ID,
                List.of("series.updated@apiKey"), List.of("series.updated", "episodefile.imported")));

        Map<String, List<String>> rules = service.rules();

        assertThat(rules.get("hidden")).containsExactly("series.updated@apiKey");
        assertThat(rules.get("kinds")).containsExactly("episodefile.imported", "series.updated");
    }

    @Test
    void hide_keepsTheChoice_andIsAudited_byWhoChose() {
        service.hide(List.of("series.updated@apiKey", "command.received@apiKey", "series.updated@apiKey"), "hugo");

        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongo).upsert(any(Query.class), update.capture(), eq(NoticeRules.class));
        assertThat(update.getValue().getUpdateObject().get("$set", Map.class).get("hidden"))
                .isEqualTo(List.of("command.received@apiKey", "series.updated@apiKey"));
        verify(events).change("notices", "changed", "Notices", "hugo",
                Map.of("hidden", "command.received@apiKey, command.cancelled@apiKey"),
                Map.of("hidden", "command.received@apiKey, series.updated@apiKey"));
    }

    @Test
    void hide_refusesWhatIsNotAKindOfNotice() {
        assertThatThrownBy(() -> service.hide(List.of("series.updated@everyone"), "hugo"))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("series.updated@everyone");
        verify(mongo, never()).upsert(any(Query.class), any(Update.class), eq(NoticeRules.class));
    }

    @Test
    void aKindSeen_isKeptOnce_andTheBackgroundRunsAreNot() {
        service.seen(new CatarrEvents.Told("series", "updated", Map.of()));
        service.seen(new CatarrEvents.Told("series", "updated", Map.of()));
        service.seen(new CatarrEvents.Told("task", "finished", Map.of()));
        service.seen(new CatarrEvents.Told("notices", "changed", Map.of()));

        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongo, times(1)).upsert(any(Query.class), update.capture(), eq(NoticeRules.class));
        assertThat(update.getValue().toString()).contains("series.updated");
    }

    @Test
    void aKindNotKept_whenMongoDbIsDown_isKeptTheNextTimeItIsSeen() {
        when(mongo.upsert(any(Query.class), any(Update.class), eq(NoticeRules.class)))
                .thenThrow(new IllegalStateException("down")).thenReturn(null);

        service.seen(new CatarrEvents.Told("series", "updated", Map.of()));
        service.seen(new CatarrEvents.Told("series", "updated", Map.of()));

        verify(mongo, times(2)).upsert(any(Query.class), any(Update.class), eq(NoticeRules.class));
    }
}
