package com.catacumbas69.cataudit.service;

import java.time.Instant;

/**
 * Filters and order of an audit search; {@code null} means "any".
 *
 * @param app app name, exact
 * @param entity entity, exact (e.g. {@code topic})
 * @param action action, exact (e.g. {@code created})
 * @param subject start of the subject (e.g. {@code persistent://tenant/ns/})
 * @param actor actor, exact
 * @param trackingId the flow, exact (orch.md EVT-9)
 * @param from first instant included
 * @param to end of the range, excluded
 * @param page zero-based page
 * @param size entries per page
 * @param sort the column to sort by ({@code time}, {@code app}, {@code event}, {@code subject}, {@code actor},
 *             {@code trackingId}); {@code null} for time
 * @param ascending smallest first; else largest (newest) first
 * @param more the filters beyond one value of a column (orch.md decision 213)
 * @param cursor the place the page starts from, instead of {@code page} (orch.md decision 216); {@code null} for none
 * @param count whether to count every entry that matches
 */
public record AuditQuery(String app, String entity, String action, String subject, String actor, String trackingId,
                         Instant from, Instant to, int page, int size, String sort, boolean ascending,
                         AuditMore more, AuditCursor cursor, boolean count) {

    /**
     * Filters by single values only.
     *
     * @param app app name
     * @param entity entity
     * @param action action
     * @param subject start of the subject
     * @param actor actor
     * @param trackingId the flow
     * @param from first instant included
     * @param to end of the range, excluded
     * @param page zero-based page
     * @param size entries per page
     * @param sort the column to sort by; {@code null} for time
     * @param ascending smallest first
     */
    public AuditQuery(String app, String entity, String action, String subject, String actor, String trackingId,
                      Instant from, Instant to, int page, int size, String sort, boolean ascending) {
        this(app, entity, action, subject, actor, trackingId, from, to, page, size, sort, ascending, AuditMore.NONE,
                null, true);
    }

    /**
     * Filters without a flow, newest first.
     *
     * @param app app name
     * @param entity entity
     * @param action action
     * @param subject start of the subject
     * @param actor actor
     * @param from first instant included
     * @param to end of the range, excluded
     * @param page zero-based page
     * @param size entries per page
     */
    public AuditQuery(String app, String entity, String action, String subject, String actor, Instant from,
                      Instant to, int page, int size) {
        this(app, entity, action, subject, actor, null, from, to, page, size, null, false);
    }
}
