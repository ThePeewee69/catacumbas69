package com.catacumbas69.catarr.model;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Where Tautulli is, and its key (orch.md decision 217): one document, backed up with the settings, kept only once
 * Tautulli accepted the key. The key is never in an answer, a log or an event.
 *
 * @param id always {@link #ID}
 * @param url its address, e.g. {@code http://tautulli:8181}
 * @param apiKey its key
 * @param validatedAt when Tautulli accepted them
 */
@Document("#{@catarrCollections.prefix}tautulli")
public record TautulliSettings(@Id String id, String url, String apiKey, Instant validatedAt) {

    /** The document's id. */
    public static final String ID = "tautulli";
}
