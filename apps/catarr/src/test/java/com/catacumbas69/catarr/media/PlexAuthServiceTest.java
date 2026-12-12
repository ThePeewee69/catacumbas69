package com.catacumbas69.catarr.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.model.PlexAuth;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

class PlexAuthServiceTest {

    private static final String TOKEN = "abcdefghijklmnopqrst";

    private HttpServer plexTv;
    private final List<String> asked = new ArrayList<>();
    private final List<String> clients = new ArrayList<>();
    private volatile String pinAnswer = "{\"id\":42,\"code\":\"abcd\",\"authToken\":null}";
    private volatile int pinStatus = 200;
    private final AtomicReference<PlexAuth> stored = new AtomicReference<>();
    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private PlexAuthService service;

    @BeforeEach
    void setUp() throws IOException {
        plexTv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        plexTv.createContext("/api/v2/pins", exchange -> {
            asked.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            clients.add(exchange.getRequestHeaders().getFirst("X-Plex-Client-Identifier"));
            byte[] body = pinAnswer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(pinStatus, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        plexTv.start();
        when(mongo.findById(PlexAuth.ID, PlexAuth.class)).thenAnswer(i -> stored.get());
        doAnswer(i -> {
            stored.set(i.getArgument(0));
            return i.getArgument(0);
        }).when(mongo).save(any(PlexAuth.class));
        service = new PlexAuthService(mongo, events, "http://127.0.0.1:" + plexTv.getAddress().getPort() + "/",
                new CatarrApp("catasonarr", "Catasonarr"));
    }

    @AfterEach
    void tearDown() {
        plexTv.stop(0);
    }

    @Test
    void start_asksForAStrongPin_andGivesPlexTvsSignInPageForIt() {
        PlexAuthService.Pin pin = service.start();

        assertThat(asked).containsExactly("POST /api/v2/pins?strong=true");
        assertThat(pin.id()).isEqualTo(42);
        assertThat(pin.url()).startsWith("https://app.plex.tv/auth#?clientID=catasonarr-").contains("&code=abcd")
                .contains("Catasonarr");
        assertThat(service.hasToken()).isFalse();
    }

    @Test
    void clientId_isMadeOnce_andSentEveryTime() {
        String first = service.clientId();
        service.start();
        service.check(42, "peewee69");

        assertThat(service.clientId()).isEqualTo(first);
        assertThat(clients).containsOnly(first);
    }

    @Test
    void check_beforeSigningIn_isNotDone_andKeepsNothing() {
        assertThat(service.check(42, "peewee69")).isFalse();

        assertThat(service.hasToken()).isFalse();
        verify(events, never()).action(any(), any(), any(), any(), anyMap());
    }

    @Test
    void check_afterSigningIn_keepsTheToken_andTellsWhoWithoutIt() {
        pinAnswer = "{\"id\":42,\"code\":\"abcd\",\"authToken\":\"" + TOKEN + "\"}";

        assertThat(service.check(42, "peewee69")).isTrue();

        assertThat(service.token()).isEqualTo(TOKEN);
        verify(events).action(eq("plex"), eq("authenticated"), eq("Plex"), eq("peewee69"), eq(Map.of()));
    }

    @Test
    void check_anExpiredPin_saysToStartAgain() {
        pinStatus = 404;

        assertThatThrownBy(() -> service.check(42, "peewee69")).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("expired");
    }
}
