package com.catacumbas69.catarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.catacumbas69.catarr.config.CatarrApp;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.server.ResponseStatusException;

class ChangesServiceTest {

    private final AtomicReference<String> asked = new AtomicReference<>();
    private HttpServer cataudit;
    private int status = 200;

    @BeforeEach
    void start() throws IOException {
        cataudit = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        cataudit.createContext("/", exchange -> {
            asked.set(exchange.getRequestURI().toString());
            byte[] body = "{\"total\":0}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        cataudit.start();
    }

    @AfterEach
    void stop() {
        cataudit.stop(0);
    }

    @Test
    void aSearch_isAlwaysForThisApp_andPassesOnlyTheKnownFilters_encoded() {
        LinkedMultiValueMap<String, String> filters = new LinkedMultiValueMap<>();
        filters.add("app", "catapulsar");
        filters.add("other", "x");
        filters.put("kind", List.of("episodefile.added@app", "series"));

        String body = new String(service().search(filters).getBody(), StandardCharsets.UTF_8);

        assertThat(body).isEqualTo("{\"total\":0}");
        assertThat(asked.get()).isEqualTo("/api/v1/audit?app=catasonarr&kind=episodefile.added%40app&kind=series");
        filters.clear();
        filters.add("text", "S&P 1+1 à");
        service().search(filters);
        assertThat(asked.get()).isEqualTo("/api/v1/audit?app=catasonarr&text=S%26P%201%2B1%20%C3%A0");
    }

    @Test
    void theSummary_takesTheSameFilters_andTheZone() {
        LinkedMultiValueMap<String, String> filters = new LinkedMultiValueMap<>();
        filters.add("without", "task");
        filters.add("tz", "Europe/Lisbon");
        filters.add("app", "catapulsar");

        service().summary(filters);

        assertThat(asked.get())
                .isEqualTo("/api/v1/audit/summary?app=catasonarr&without=task&tz=Europe%2FLisbon");
    }

    @Test
    void theKinds_areThisApps() {
        service().kinds();

        assertThat(asked.get()).isEqualTo("/api/v1/audit/kinds?app=catasonarr");
    }

    @Test
    void whenCatauditRefuses_orDoesNotAnswer_itIsSaid() {
        ChangesService service = service();
        status = 503;
        assertThatThrownBy(service::kinds).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("424")
                .hasMessageContaining("answered 503");
        cataudit.stop(0);
        assertThatThrownBy(service::kinds).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("does not answer");
    }

    private ChangesService service() {
        return new ChangesService("http://127.0.0.1:" + cataudit.getAddress().getPort(),
                new CatarrApp("catasonarr", "Catasonarr"));
    }
}
