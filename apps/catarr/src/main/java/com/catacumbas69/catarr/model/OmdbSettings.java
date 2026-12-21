package com.catacumbas69.catarr.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * OMDb's key (orch.md decision 200): one document, {@code omdb}, in {@code catasonarr_omdb}, backed up with the
 * settings. The key is never in an answer, a log or an event.
 *
 * @param id always {@link #ID}
 * @param apiKey the key OMDb gave by email, or {@code ""}: without one, OMDb is not asked
 */
@Document("#{@catarrCollections.prefix}omdb")
public record OmdbSettings(@Id String id, String apiKey) {

    /** The document's id. */
    public static final String ID = "omdb";
}
