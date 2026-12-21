package com.catacumbas69.catarr.model;

import java.time.Instant;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Where IMDb's files stand (orch.md decision 200): one document, {@code imdb}, in {@code catasonarr_imdb_state}.
 * Not backed up: the next load makes it again.
 *
 * @param id always {@link #ID}
 * @param files each file: when IMDb last changed it, its size and when it was downloaded
 * @param loadedAt when the files were last read into MongoDB, or {@code null}
 * @param lastResult what the last load did, or why it failed
 * @param loadedFor the titles wanted when it last read them, so a series added since is read at the next check
 * @param series how many series it keeps
 * @param episodes how many episodes it keeps
 */
@Document("#{@catarrCollections.prefix}imdb_state")
public record ImdbState(@Id String id, List<FileState> files, Instant loadedAt, String lastResult,
                        List<String> loadedFor, Integer series, Integer episodes) {

    /** The document's id. */
    public static final String ID = "imdb";

    /**
     * A file.
     *
     * @param name e.g. {@code title.basics.tsv.gz}
     * @param lastModified IMDb's {@code Last-Modified}, sent back as {@code If-Modified-Since}
     * @param size bytes
     * @param downloadedAt when
     */
    public record FileState(String name, String lastModified, Long size, Instant downloadedAt) {
    }
}
