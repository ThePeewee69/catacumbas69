package com.catacumbas69.catasonarr.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.catacumbas69.catasonarr.model.MediaCover;
import com.catacumbas69.catasonarr.model.Series;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.mongodb.core.MongoTemplate;

class MediaCoverServiceTest {

    @TempDir
    Path dir;

    private HttpServer tmdb;
    private final List<String> asked = new ArrayList<>();
    private MediaCoverService covers;

    @BeforeEach
    void setUp() throws IOException {
        BufferedImage big = new BufferedImage(1000, 1500, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(big, "jpg", jpeg);
        byte[] body = jpeg.toByteArray();
        tmdb = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        tmdb.createContext("/", exchange -> {
            asked.add(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        tmdb.start();
        covers = new MediaCoverService(mock(MongoTemplate.class), dir.toString());
    }

    @AfterEach
    void tearDown() {
        tmdb.stop(0);
    }

    private Series series(String poster) {
        List<MediaCover> images = poster == null ? List.of()
                : List.of(new MediaCover("poster", "http://127.0.0.1:" + tmdb.getAddress().getPort() + poster));
        return new Series(7, 0, 0, 0, 0, null, "Severance", null, null, null, null, null, null, null, 0, 0, null,
                null, List.of(), null, null, null, images, List.of(), List.of(), null, 0, true, true, "all", false,
                "standard", null, null, null, null, null, null, null, null, null);
    }

    @Test
    void sized_asksTmdbForTheSizeWanted_othersAsTheyAre() {
        assertThat(MediaCoverService.sized("https://image.tmdb.org/t/p/original/abc.jpg", 500))
                .isEqualTo("https://image.tmdb.org/t/p/w500/abc.jpg");
        assertThat(MediaCoverService.sized("https://static.tvmaze.com/uploads/images/original/1.jpg", 500))
                .isEqualTo("https://static.tvmaze.com/uploads/images/original/1.jpg");
    }

    @Test
    void keep_downloadsOnce_madeSmaller_andAgainOnlyWhenTheAddressChanges() throws IOException {
        assertThat(covers.keep(series("/a.jpg"), "poster", false)).isTrue();
        assertThat(covers.keep(series("/a.jpg"), "poster", false)).isTrue();

        Path poster = dir.resolve("7").resolve("poster.jpg");
        BufferedImage kept = ImageIO.read(poster.toFile());
        assertThat(kept.getWidth()).isEqualTo(500);
        assertThat(kept.getHeight()).isEqualTo(750);
        assertThat(asked).containsExactly("/a.jpg");

        assertThat(covers.keep(series("/b.jpg"), "poster", false)).isTrue();
        assertThat(asked).containsExactly("/a.jpg", "/b.jpg");
        assertThat(Files.readString(dir.resolve("7").resolve("poster.source"))).endsWith("/b.jpg");
    }

    @Test
    void keep_forced_downloadsAgain_evenFromTheSameAddress() {
        covers.keep(series("/a.jpg"), "poster", false);
        covers.keep(series("/a.jpg"), "poster", true);

        assertThat(asked).containsExactly("/a.jpg", "/a.jpg");
    }

    @Test
    void keep_withoutAPicture_forgetsTheOneKept() {
        covers.keep(series("/a.jpg"), "poster", false);

        assertThat(covers.keep(series(null), "poster", false)).isFalse();
        assertThat(dir.resolve("7").resolve("poster.jpg")).doesNotExist();
    }

    @Test
    void deleted_takesTheSeriesPicturesAway() {
        covers.keep(series("/a.jpg"), "poster", false);

        covers.deleted(7);

        assertThat(dir.resolve("7")).doesNotExist();
    }
}
