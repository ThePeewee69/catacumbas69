package com.catacumbas69.cataudit.service;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * How many entries an audit search has, by kind and by day (orch.md decision 218).
 *
 * @param total every entry
 * @param kinds by kind of event, the most frequent first
 * @param days by day, the oldest first; a day without entries is not there
 */
public record AuditSummary(long total, List<Count> kinds, List<Count> days) {

    /**
     * The entries of one kind or one day.
     *
     * @param name the kind, {@code <entity>.<action>}, or the day, {@code yyyy-MM-dd}
     * @param count how many
     */
    public record Count(String name, long count) {
    }

    /**
     * Adds up the entries counted by kind and day at once.
     *
     * @param cells each kind on each day
     * @return the summary
     */
    static AuditSummary of(List<Cell> cells) {
        Map<String, Long> kinds = new HashMap<>();
        Map<String, Long> days = new TreeMap<>();
        long total = 0;
        for (Cell c : cells) {
            kinds.merge(c.kind(), c.count(), Long::sum);
            days.merge(c.day(), c.count(), Long::sum);
            total += c.count();
        }
        List<Count> byKind = kinds.entrySet().stream().map(e -> new Count(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(Count::count).reversed().thenComparing(Count::name)).toList();
        return new AuditSummary(total, byKind,
                days.entrySet().stream().map(e -> new Count(e.getKey(), e.getValue())).toList());
    }

    /**
     * The entries of one kind on one day, as MongoDB counts them.
     *
     * @param kind the kind
     * @param day the day
     * @param count how many
     */
    record Cell(String kind, String day, long count) {
    }
}
