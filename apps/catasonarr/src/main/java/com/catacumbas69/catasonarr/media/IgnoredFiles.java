package com.catacumbas69.catasonarr.media;

import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catasonarr.model.Series;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * The files of a series' folder that are no episodes, by Hugo's choice (orch.md decision 206): extras, trailers.
 * A rescan leaves them alone and they count in no Library check. One document a series, in
 * {@code catasonarr_ignoredfiles}, backed up with the library: the files' paths in its folder.
 */
@Service
public class IgnoredFiles {

    /** Where they are kept. */
    public static final String COLLECTION = "catasonarr_ignoredfiles";

    private final MongoTemplate mongo;
    private final CatarrEvents events;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param events events, for the change
     */
    public IgnoredFiles(MongoTemplate mongo, CatarrEvents events) {
        this.mongo = mongo;
        this.events = events;
    }

    /**
     * A series' files ignored.
     *
     * @param seriesId the series
     * @return their paths in its folder, e.g. {@code Season 1/Making of.mkv}
     */
    public Set<String> of(int seriesId) {
        Document d = mongo.findById(seriesId, Document.class, COLLECTION);
        Set<String> files = new TreeSet<>();
        if (d != null && d.get("files") instanceof List<?> list) {
            list.forEach(f -> files.add(String.valueOf(f)));
        }
        return files;
    }

    /**
     * Whether a file of a series' folder is ignored.
     *
     * @param series the series
     * @param ignored its files ignored, from {@link #of(int)}
     * @param file the file
     * @return {@code true} when ignored
     */
    public static boolean ignored(Series series, Set<String> ignored, Path file) {
        return !ignored.isEmpty() && ignored.contains(relative(series, file));
    }

    /**
     * Sets a series' files ignored. Audited ({@code series.filesIgnored}, before and after).
     *
     * @param series the series
     * @param files their paths in its folder
     * @param actor who
     */
    public void set(Series series, List<String> files, String actor) {
        Set<String> before = of(series.id());
        Set<String> after = new TreeSet<>(files);
        mongo.save(new Document("_id", series.id()).append("files", new ArrayList<>(after)), COLLECTION);
        events.change("series", "filesIgnored", series.title() + " (" + series.id() + ")", actor,
                Map.of("ignored", String.join(", ", before)), Map.of("ignored", String.join(", ", after)));
    }

    /**
     * Forgets a series deleted.
     *
     * @param seriesId the series
     */
    public void forget(int seriesId) {
        mongo.remove(Query.query(Criteria.where("_id").is(seriesId)), COLLECTION);
    }

    /**
     * A file's path in the series' folder, with {@code /}.
     *
     * @param series the series
     * @param file the file
     * @return e.g. {@code Season 1/Making of.mkv}
     */
    public static String relative(Series series, Path file) {
        Path folder = Path.of(series.path());
        return (file.startsWith(folder) ? folder.relativize(file) : file).toString().replace('\\', '/');
    }
}
