package com.catacumbas69.catarr.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Catasonarr's sign-in to Plex (orch.md decision 126): one document, {@code plex}, in {@code catasonarr_plex}, apart
 * from the settings so no settings answer can carry the token. The token is never shown, logged or put in events.
 *
 * @param id always {@link #ID}
 * @param clientId Catasonarr's own client identifier at plex.tv, made once
 * @param token the token plex.tv gave when signing in, or {@code ""}
 */
@Document("#{@catarrCollections.prefix}plex")
public record PlexAuth(@Id String id, String clientId, String token) {

    /** The document's id. */
    public static final String ID = "plex";
}
