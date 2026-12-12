package com.catacumbas69.catarr.model;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Jackett, read by Catasonarr itself (orch.md decision 132): one document, {@code jackett}, in
 * {@code catasonarr_jackett}. The API key is never in an answer, a log or an event.
 *
 * @param id always {@link #ID}
 * @param url Jackett's address with its base path, e.g. {@code http://jackett.example:8080/jackett}
 * @param apiKey Jackett's API key
 * @param enabled whether its indexers are kept in Catasonarr
 * @param lastSync when they were last read
 * @param lastResult what the last sync did, or why it failed
 */
@Document("#{@catarrCollections.prefix}jackett")
public record JackettSettings(@Id String id, String url, String apiKey, boolean enabled, Instant lastSync,
                              String lastResult) {

    /** The document's id. */
    public static final String ID = "jackett";
}
