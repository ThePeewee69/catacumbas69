package com.catacumbas69.catasonarr.media;

import com.catacumbas69.catasonarr.model.MediaCover;
import com.catacumbas69.catasonarr.model.Series;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * The series' pictures kept by Catasonarr, as Sonarr's {@code MediaCover} (orch.md decision 128): each series'
 * poster (500 px wide) and fanart (1280 px) are downloaded once, made smaller and kept in {@code <path>/<id>/}, with
 * the address they came from beside them, so the page reads them from Catasonarr and not from TMDB or TVmaze. A
 * picture is downloaded again only when its address changes (a refresh), or for all of them when asked (force).
 */
@Service
public class MediaCoverService {

    /** The pictures kept, and the width each is made at. */
    public static final Map<String, Integer> WIDTHS = Map.of("poster", 500, "fanart", 1280);

    private static final Logger LOG = LoggerFactory.getLogger(MediaCoverService.class);
    private static final String TMDB_ORIGINAL = "image.tmdb.org/t/p/original/";

    private final MongoTemplate mongo;
    private final Path root;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final Semaphore downloads = new Semaphore(4);
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * Creates the service.
     *
     * @param mongo MongoDB, for a series' pictures' addresses
     * @param path where the pictures are kept (the PVC {@code catasonarr-mediacover})
     */
    public MediaCoverService(MongoTemplate mongo,
                             @Value("${catasonarr.media-cover.path:${java.io.tmpdir}/catasonarr-mediacover}")
                             String path) {
        this.mongo = mongo;
        this.root = Path.of(path);
    }

    /**
     * A series' picture, downloaded first when it is not kept yet.
     *
     * @param seriesId the series
     * @param type {@code poster} or {@code fanart}
     * @return the file, or empty when the series or the picture does not exist
     */
    public Optional<Path> file(int seriesId, String type) {
        if (!WIDTHS.containsKey(type)) {
            return Optional.empty();
        }
        Path file = path(seriesId, type);
        if (Files.isRegularFile(file)) {
            return Optional.of(file);
        }
        Series series = mongo.findById(seriesId, Series.class);
        return series != null && keep(series, type, false) ? Optional.of(file) : Optional.empty();
    }

    /**
     * After a series is added or refreshed: its pictures whose address changed are downloaded again, in the
     * background ("dirty" only).
     *
     * @param series the series as saved
     */
    public void refreshed(Series series) {
        background.submit(() -> WIDTHS.keySet().forEach(type -> keep(series, type, false)));
    }

    /**
     * After a series is deleted: its pictures go too.
     *
     * @param seriesId the series
     */
    public void deleted(int seriesId) {
        deleteTree(root.resolve(Integer.toString(seriesId)), false);
    }

    /**
     * Force: every picture kept is deleted and downloaded again, in the background.
     *
     * @return how many series' pictures are downloaded again
     */
    public int forceAll() {
        List<Series> all = mongo.findAll(Series.class);
        background.submit(() -> {
            deleteTree(root, true);
            all.forEach(s -> WIDTHS.keySet().forEach(type -> keep(s, type, true)));
            LOG.info("Pictures downloaded again for {} series", all.size());
        });
        return all.size();
    }

    /** When Catasonarr starts: the pictures not kept yet are downloaded in the background. */
    @EventListener(ApplicationReadyEvent.class)
    public void fillMissing() {
        background.submit(() -> {
            List<Series> all = mongo.findAll(Series.class);
            all.forEach(s -> WIDTHS.keySet().forEach(type -> keep(s, type, false)));
            LOG.info("Pictures checked for {} series", all.size());
        });
    }

    /**
     * Keeps one picture of a series: downloaded when missing, when its address changed or when forced.
     *
     * @param series the series
     * @param type {@code poster} or {@code fanart}
     * @param force download even when kept from the same address
     * @return whether the picture is kept now
     */
    boolean keep(Series series, String type, boolean force) {
        Path file = path(series.id(), type);
        Path source = file.resolveSibling(type + ".source");
        ReentrantLock lock = locks.computeIfAbsent(series.id() + "/" + type, k -> new ReentrantLock());
        lock.lock();
        try {
            String remote = remote(series, type);
            if (remote == null) {
                Files.deleteIfExists(file);
                Files.deleteIfExists(source);
                return false;
            }
            if (!force && Files.isRegularFile(file) && Files.isRegularFile(source)
                    && remote.equals(Files.readString(source, StandardCharsets.UTF_8))) {
                return true;
            }
            downloads.acquire();
            try {
                byte[] body = download(sized(remote, WIDTHS.get(type)));
                Files.createDirectories(file.getParent());
                Path part = file.resolveSibling(type + ".part");
                writeSmaller(body, WIDTHS.get(type), part);
                Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                Files.writeString(source, remote, StandardCharsets.UTF_8);
                return true;
            } finally {
                downloads.release();
            }
        } catch (IOException e) {
            LOG.warn("Picture {} of {} ({}) not kept: {}", type, series.title(), series.id(), e.getMessage());
            return Files.isRegularFile(file);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Files.isRegularFile(file);
        } finally {
            lock.unlock();
        }
    }

    private Path path(int seriesId, String type) {
        return root.resolve(Integer.toString(seriesId)).resolve(type + ".jpg");
    }

    private static String remote(Series series, String type) {
        List<MediaCover> images = series.images() == null ? List.of() : series.images();
        return images.stream().filter(i -> i != null && type.equals(i.coverType()) && i.remoteUrl() != null
                && !i.remoteUrl().isBlank()).map(MediaCover::remoteUrl).findFirst().orElse(null);
    }

    /**
     * TMDB's address of a smaller size of the same picture, when it is TMDB's original; others as they are.
     *
     * @param remote the picture's address
     * @param width the width wanted
     * @return the address to download
     */
    static String sized(String remote, int width) {
        return remote.contains(TMDB_ORIGINAL) ? remote.replace(TMDB_ORIGINAL, "image.tmdb.org/t/p/w" + width + "/")
                : remote;
    }

    private byte[] download(String url) throws IOException, InterruptedException {
        HttpResponse<byte[]> response = http.send(HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() >= 300) {
            throw new IOException(url + " answered " + response.statusCode());
        }
        return response.body();
    }

    /**
     * Writes a picture as a JPEG no wider than a width.
     *
     * @param body the picture as downloaded
     * @param width the widest it may be
     * @param to where to write it
     * @throws IOException when it is not a picture or cannot be written
     */
    static void writeSmaller(byte[] body, int width, Path to) throws IOException {
        BufferedImage read = ImageIO.read(new ByteArrayInputStream(body));
        if (read == null) {
            throw new IOException("not a picture");
        }
        int w = Math.min(width, read.getWidth());
        int h = Math.max(1, Math.round(read.getHeight() * (w / (float) read.getWidth())));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(read, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        try (OutputStream os = Files.newOutputStream(to); ImageOutputStream ios = ImageIO.createImageOutputStream(os)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.85f);
            writer.setOutput(ios);
            writer.write(null, new IIOImage(out, null, null), param);
        } finally {
            writer.dispose();
        }
    }

    private static void deleteTree(Path dir, boolean keepDir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).filter(p -> !p.equals(dir)).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    LOG.warn("Not deleted: {}: {}", p, e.getMessage());
                }
            });
            if (!keepDir) {
                Files.deleteIfExists(dir);
            }
        } catch (IOException e) {
            LOG.warn("Pictures not deleted in {}: {}", dir, e.getMessage());
        }
    }
}
