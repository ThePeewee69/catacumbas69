package com.catacumbas69.catasonarr.formats;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A file name format of Hugo's (orch.md decision 209), written with tags: a general one, for every series, or one of a
 * series, tried before the general ones. Kept in {@code catasonarr_nameformats}, backed up with the library.
 *
 * @param id its id
 * @param seriesId the series it is for, or {@code null} for every series
 * @param template the format, e.g. {@code {series} - {season}x{absolute} - {title}}
 * @param note what it is for, in Hugo's words, or {@code null}
 * @param enabled whether it is used; {@code null} (never written) reads as used
 * @param order its place among the formats of its list: the first that reads a name decides; {@code null} reads as 0
 * @param updatedAt when it was last changed
 */
@Document(NameFormat.COLLECTION)
public record NameFormat(
        @Id String id,
        Integer seriesId,
        String template,
        String note,
        Boolean enabled,
        Integer order,
        Instant updatedAt) {

    /** Where they are kept. */
    public static final String COLLECTION = "catasonarr_nameformats";

    /**
     * Whether it is used.
     *
     * @return {@code true} unless turned off
     */
    public boolean on() {
        return enabled == null || enabled;
    }

    /**
     * Its place, 0 when never written.
     *
     * @return its place
     */
    public int place() {
        return order == null ? 0 : order;
    }
}
