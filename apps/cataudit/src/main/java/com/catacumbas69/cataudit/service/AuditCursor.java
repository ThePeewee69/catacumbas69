package com.catacumbas69.cataudit.service;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * A place in the audit trail, newest first (orch.md decision 216): a page read from it costs the same however far it
 * is, and what is stored meanwhile does not shift it.
 *
 * @param time the time of the entry the page starts from, which is not in it
 * @param id that entry's id, which tells entries of the same time apart
 * @param older whether the page is what is older than that entry, the next one; else what is newer, the previous one
 */
public record AuditCursor(Instant time, String id, boolean older) {

    /**
     * Reads a place as the API writes it.
     *
     * @param text {@code <time>_<id>}, both as the entry has them
     * @param older whether the page is what is older than it
     * @return the place
     * @throws IllegalArgumentException when it is not one
     */
    public static AuditCursor parse(String text, boolean older) {
        int end = text.indexOf('_');
        if (end < 1 || end == text.length() - 1) {
            throw new IllegalArgumentException("Not a place in the audit trail: write <time>_<id>");
        }
        try {
            return new AuditCursor(Instant.parse(text.substring(0, end)), text.substring(end + 1), older);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Not a place in the audit trail: write <time>_<id>", e);
        }
    }
}
