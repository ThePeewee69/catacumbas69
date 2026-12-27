package com.catacumbas69.catarr.model;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * How the readings of Tautulli go (orch.md decision 217). Not backed up: without it everything is read again.
 *
 * @param id always {@link #ID}
 * @param lastSuccess when it was last read whole, or {@code null}
 * @param failedSince since when it cannot be read, or {@code null} when it can
 * @param error why it cannot, or {@code null}
 * @param refused whether it is because Tautulli refuses the key; {@code null} is no
 */
@Document("#{@catarrCollections.prefix}tautullistate")
public record TautulliState(@Id String id, Instant lastSuccess, Instant failedSince, String error, Boolean refused) {

    /** The document's id. */
    public static final String ID = "tautulli";

    /** Nothing read yet. */
    public static final TautulliState NONE = new TautulliState(ID, null, null, null, false);
}
