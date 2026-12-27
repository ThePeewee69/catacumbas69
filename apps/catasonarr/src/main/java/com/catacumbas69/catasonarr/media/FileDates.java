package com.catacumbas69.catasonarr.media;

import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.tasks.TaskTracker;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.History;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.CatasonarrActor;
import com.catacumbas69.catasonarr.service.HistoryService;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.UpdateOneModel;
import com.mongodb.client.model.Updates;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

/**
 * When a file that Catasonarr did not import itself arrived (orch.md decision 220): the date it has on the disk, not
 * the day a rescan found it. The files found before this was so are corrected once, in the background, at the first
 * start that reads the NAS.
 */
@Component
public class FileDates {

    /** Its document in {@code catasonarr_config}, there once the correction is done. */
    static final String DONE = "fileDates";

    private static final Logger LOG = LoggerFactory.getLogger(FileDates.class);
    private static final String CONFIG = "catasonarr_config";
    private static final String FILES = "catasonarr_episodefiles";
    private static final String ADDED = "dateAdded";
    private static final int BATCH = 500;
    /** A date before this is a clock that was not set, not an arrival. */
    private static final Instant OLDEST = Instant.parse("2000-01-01T00:00:00Z");

    private final MongoTemplate mongo;
    private final Library library;
    private final TaskTracker tasks;
    private final CatarrEvents events;
    private final Clock clock;

    /**
     * Creates the correction.
     *
     * @param mongo MongoDB
     * @param library the series, for their folders
     * @param tasks the background runs
     * @param events events
     * @param clock the time
     */
    public FileDates(MongoTemplate mongo, Library library, TaskTracker tasks, CatarrEvents events, Clock clock) {
        this.mongo = mongo;
        this.library = library;
        this.tasks = tasks;
        this.events = events;
        this.clock = clock;
    }

    /**
     * When a file arrived: its date on the disk.
     *
     * @param file the file
     * @param found when it was found
     * @return its date; when it was found, if its date cannot be read, is nonsense or is later
     */
    static Instant arrived(Path file, Instant found) {
        try {
            Instant date = Files.getLastModifiedTime(file).toInstant();
            return date.isBefore(OLDEST) || date.isAfter(found) ? found : date;
        } catch (IOException e) {
            LOG.debug("The date of {} was not read: {}", file, e.getMessage());
            return found;
        }
    }

    /**
     * Corrects the dates once, on a thread of its own.
     *
     * @param ready the application is ready
     */
    @EventListener(ApplicationReadyEvent.class)
    public void started(ApplicationReadyEvent ready) {
        Thread.ofVirtual().name("file-dates").start(() -> {
            try {
                if (!mongo.exists(Query.query(Criteria.where("_id").is(DONE)), CONFIG)) {
                    tasks.run("file-dates", "Correct the files' dates", "internal", "start", CatasonarrActor.SELF,
                            this::correct);
                }
            } catch (RuntimeException e) {
                LOG.warn("The files' dates were not corrected ({}); tried again at the next start", e.getMessage());
            }
        });
    }

    /**
     * Gives each file found on the disk its own date; those Catasonarr imported from a download keep the day it did.
     * Audited ({@code episodefile.datesCorrected}).
     *
     * @return what it did
     * @throws IllegalStateException when most files cannot be read: the NAS is not there
     */
    String correct() {
        Map<Integer, String> folders = library.allSeries().stream()
                .collect(Collectors.toMap(Series::id, Series::path, (a, b) -> a));
        Set<String> imported = new HashSet<>(mongo.findDistinct(Query.query(Criteria.where("eventType")
                .is(HistoryService.DOWNLOAD_FOLDER_IMPORTED)), "data.fileId", History.class, String.class));
        Query q = new Query();
        q.fields().include("seriesId", "relativePath", ADDED);
        MongoCollection<Document> files = mongo.getCollection(FILES);
        List<UpdateOneModel<Document>> batch = new ArrayList<>();
        int corrected = 0;
        int missing = 0;
        List<Document> found = mongo.find(q, Document.class, FILES).stream()
                .filter(d -> !imported.contains(String.valueOf(d.get("_id"))) && d.getDate(ADDED) != null).toList();
        for (Document d : found) {
            Path file = path(folders.get(d.getInteger("seriesId")), d.getString("relativePath"));
            if (file == null || !Files.isRegularFile(file)) {
                missing++;
                continue;
            }
            Instant kept = d.getDate(ADDED).toInstant();
            Instant arrived = arrived(file, kept);
            if (arrived.isBefore(kept)) {
                corrected++;
                batch.add(new UpdateOneModel<>(Filters.eq("_id", d.get("_id")), Updates.combine(
                        Updates.set(ADDED, Date.from(arrived)), Updates.set("updatedAt", Date.from(clock.instant())))));
            }
            if (batch.size() == BATCH) {
                files.bulkWrite(batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            files.bulkWrite(batch);
        }
        if (missing * 2 > found.size()) {
            throw new IllegalStateException(missing + " of " + found.size() + " files not there: is the NAS mounted?");
        }
        mongo.save(new Document("_id", DONE).append("at", Date.from(clock.instant())), CONFIG);
        events.action("episodefile", "datesCorrected", "Files found on the disk", CatasonarrActor.SELF,
                Map.of("found", found.size(), "corrected", corrected, "missing", missing));
        return corrected + " of " + found.size() + " files given the date they have on the disk"
                + (missing == 0 ? "" : ", " + missing + " not there");
    }

    private static Path path(String folder, String relative) {
        try {
            return folder == null || relative == null ? null : Path.of(folder).resolve(relative);
        } catch (InvalidPathException e) {
            return null;
        }
    }
}
