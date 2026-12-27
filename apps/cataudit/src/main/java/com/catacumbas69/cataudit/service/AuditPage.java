package com.catacumbas69.cataudit.service;

import com.catacumbas69.cataudit.model.AuditEvent;
import java.util.List;

/**
 * One page of audit entries, newest first.
 *
 * @param items the entries
 * @param page zero-based page
 * @param size entries per page
 * @param total entries matching the filters, {@link #NOT_COUNTED} when not asked for
 */
public record AuditPage(List<AuditEvent> items, int page, int size, long total) {

    /** The total of a page whose entries were not counted (orch.md decision 216). */
    public static final long NOT_COUNTED = -1;
}
