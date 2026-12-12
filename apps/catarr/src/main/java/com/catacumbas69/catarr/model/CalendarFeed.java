package com.catacumbas69.catarr.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * The calendar's iCal feed (orch.md decision 130): its own token, so the address subscribed in a calendar app never
 * carries the API key; renewing it turns the old address off. One document, {@code feed}, in
 * {@code catasonarr_calendar}.
 *
 * @param id always {@link #ID}
 * @param token the token of the feed's address
 */
@Document("#{@catarrCollections.prefix}calendar")
public record CalendarFeed(@Id String id, String token) {

    /** The document's id. */
    public static final String ID = "feed";
}
