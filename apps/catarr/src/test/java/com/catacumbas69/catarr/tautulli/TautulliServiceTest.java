package com.catacumbas69.catarr.tautulli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.model.TautulliSettings;
import com.catacumbas69.catarr.model.TautulliState;
import com.catacumbas69.catarr.model.Viewing;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.bulk.BulkWriteResult;
import com.mongodb.client.MongoCollection;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;

class TautulliServiceTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-12-27T21:00:00Z");
    private static final String ROW = """
            {"reference_id": 7, "date": 1798300000, "user_id": 3, "friendly_name": "Ana", "user": "ana",
             "grandparent_title": "Andor", "title": "Kassa", "parent_media_index": 1, "media_index": 1,
             "play_duration": 2400, "watched_status": 1, "live": 0, "ip_address": "10.0.0.9", "player": "TV"}""";

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final List<String> asked = new ArrayList<>();
    private final List<String> addresses = new ArrayList<>();
    private HttpServer tautulli;
    private String rows = ROW;
    private String url;

    @BeforeEach
    void start() throws IOException {
        tautulli = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        tautulli.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            asked.add(body);
            addresses.add(exchange.getRequestURI().toString());
            boolean known = body.contains("apikey=" + KEY);
            byte[] answer = (known ? "{\"response\": {\"result\": \"success\", \"data\": {\"data\": [" + rows + "]}}}"
                    : "{\"response\": {\"result\": \"error\", \"message\": \"Invalid apikey\"}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(known ? 200 : 401, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        tautulli.start();
        url = "http://127.0.0.1:" + tautulli.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        tautulli.stop(0);
    }

    @Test
    void aKeyTautulliAccepts_isKept_andNeitherShownNorTold_norInTheAddress() {
        service().save(url + "/", KEY, "hugo");

        ArgumentCaptor<Object> saved = ArgumentCaptor.forClass(Object.class);
        verify(mongo, times(2)).save(saved.capture());
        assertThat(saved.getAllValues().get(0)).isEqualTo(new TautulliSettings("tautulli", url, KEY, NOW));
        verify(events).change("tautulli", "updated", "Tautulli", "hugo", Map.of("url", "none", "apiKey", "none"),
                Map.of("url", url, "apiKey", "********"));
        assertThat(addresses).containsExactly("/api/v2");
        kept();
        assertThat(service().view()).containsEntry("configured", true).containsEntry("apiKey", "********");
    }

    @Test
    void aKeyTautulliRefuses_isNotKept() {
        TautulliService service = service();

        assertThatThrownBy(() -> service.save(url, "wrong", "hugo")).isInstanceOf(BadRequestException.class)
                .hasMessage("Tautulli refused the key");
        assertThatThrownBy(() -> service.save("tautulli:8181", KEY, "hugo")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.save(url, "", "hugo")).isInstanceOf(BadRequestException.class);

        verify(mongo, never()).save(any());
    }

    @Test
    void whenNothingAnswers_itSaysWhatToDo() {
        TautulliService service = service();
        String nowhere = url;
        tautulli.stop(0);

        assertThatThrownBy(() -> service.save(nowhere, KEY, "hugo")).hasMessageStartingWith("Nothing answers at 127");
        assertThatThrownBy(() -> service.save("http://no-such-machine.local:8181", KEY, "hugo"))
                .hasMessageContaining(".local names only work between the computers of the house");
    }

    @Test
    void theKeyKept_isNotSentToAnotherAddress() {
        kept();
        TautulliService service = service();

        assertThatThrownBy(() -> service.test("http://elsewhere:8181", "********", "hugo"))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("type its key again");

        service.test(url, "********", "hugo");
        verify(events).action("tautulli", "tested", "Tautulli", "hugo", Map.of("url", url, "result", "accepted"));
    }

    @Test
    void aReading_keepsWhatWasWatchedToItsEnd_andTellsOnlyHowMany() {
        kept();
        rows = ROW + "," + ROW.replace("\"reference_id\": 7", "\"reference_id\": 8")
                .replace("\"watched_status\": 1", "\"watched_status\": 0.5");
        MongoCollection<Document> viewings = viewings();

        assertThat(service().read()).isEqualTo("1 new viewings, 1 read");

        verify(viewings).bulkWrite(anyList());
        verify(events).action("tautulli", "synced", "Tautulli", "catasonarr", Map.of("read", 1, "new", 1));
        verify(events, never()).action(anyString(), eq("restored"), anyString(), anyString(), anyMap());
        assertThat(asked.get(0)).contains("cmd=get_history", "grouping=1", "include_activity=0",
                "media_type=episode");
    }

    @Test
    void aRow_becomesAViewing_withoutItsAddressNorDevice() {
        TautulliClient.Page page = client().history(url, KEY, 0, 500);

        assertThat(page.viewings()).containsExactly(new Viewing(7L, 3L, "Ana", "Andor", 1, 1, "Kassa",
                Instant.ofEpochSecond(1_798_300_000L), 2400L));
        assertThat(page.oldest()).isEqualTo(Instant.ofEpochSecond(1_798_300_000L));
    }

    @Test
    void whenItStopsAnswering_andAnswersAgain_eachIsToldOnce() {
        when(mongo.findById(TautulliSettings.ID, TautulliSettings.class))
                .thenReturn(new TautulliSettings("tautulli", url, "changed", NOW));
        viewings();
        TautulliService service = service();

        assertThatThrownBy(service::read).isInstanceOf(TautulliException.class);
        verify(events).action("tautulli", "lost", "Tautulli", "catasonarr",
                Map.of("reason", "Tautulli refused the key"));
        TautulliState lost = new TautulliState("tautulli", null, NOW, "Tautulli refused the key", true);
        verify(mongo).save(lost);

        when(mongo.findById(TautulliState.ID, TautulliState.class)).thenReturn(lost);
        assertThatThrownBy(service::read).isInstanceOf(TautulliException.class);
        verify(events, times(1)).action(eq("tautulli"), eq("lost"), any(), any(), any());

        kept();
        service.read();
        verify(events).action("tautulli", "restored", "Tautulli", "catasonarr", Map.of("lostSince", NOW.toString()));
    }

    @Test
    void withoutAKey_nothingIsRead() {
        assertThat(service().read()).isNull();
        assertThat(service().configured()).isFalse();
        assertThat(asked).isEmpty();
    }

    private void kept() {
        when(mongo.findById(TautulliSettings.ID, TautulliSettings.class))
                .thenReturn(new TautulliSettings("tautulli", url, KEY, NOW));
    }

    @SuppressWarnings("unchecked")
    private MongoCollection<Document> viewings() {
        MongoCollection<Document> viewings = mock(MongoCollection.class);
        BulkWriteResult written = mock(BulkWriteResult.class);
        when(written.getUpserts()).thenReturn(List.of(mock(com.mongodb.bulk.BulkWriteUpsert.class)));
        when(viewings.bulkWrite(anyList())).thenReturn(written);
        when(mongo.getCollection("catasonarr_viewings")).thenReturn(viewings);
        return viewings;
    }

    private static TautulliClient client() {
        return new TautulliClient(new ObjectMapper(), "episode");
    }

    private TautulliService service() {
        return new TautulliService(mongo, new CatarrCollections("catasonarr_"), events, client(),
                new CatarrApp("catasonarr", "Catasonarr"), Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
