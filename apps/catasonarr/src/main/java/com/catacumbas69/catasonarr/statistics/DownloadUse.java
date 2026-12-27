package com.catacumbas69.catasonarr.statistics;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The downloads grabbed and those that failed (orch.md decision 217). The history has a record for each episode; here
 * a download counts once each time it is grabbed or fails, however many episodes it has.
 */
public final class DownloadUse {

    private DownloadUse() {
    }

    /**
     * A record of the history.
     *
     * @param id its id
     * @param downloadId the download's, or {@code null}
     * @param failed whether it failed; otherwise it was grabbed
     * @param indexer where it came from, or {@code null}
     * @param at when
     */
    public record Entry(int id, String downloadId, boolean failed, String indexer, Instant at) {
    }

    /**
     * The downloads of a day, a week or a month.
     *
     * @param start the day it starts on
     * @param grabbed how many were grabbed
     * @param failed how many failed
     */
    public record Part(LocalDate start, int grabbed, int failed) {
    }

    /**
     * An indexer's downloads.
     *
     * @param name the indexer
     * @param grabbed how many were grabbed from it
     * @param failed how many of its downloads failed
     */
    public record Indexer(String name, int grabbed, int failed) {
    }

    /**
     * A period's downloads.
     *
     * @param grabbed how many were grabbed
     * @param failed how many failed
     * @param parts over the time
     * @param indexers those that gave the most first
     */
    public record Downloads(int grabbed, int failed, List<Part> parts, List<Indexer> indexers) {
    }

    /**
     * Adds up a period's downloads.
     *
     * @param entries the history's records
     * @param period the period
     * @return the sums
     */
    public static Downloads downloads(List<Entry> entries, Period period) {
        Map<LocalDate, int[]> parts = new LinkedHashMap<>();
        period.buckets().forEach(start -> parts.put(start, new int[2]));
        Map<String, int[]> indexers = new HashMap<>();
        Set<String> counted = new HashSet<>();
        int[] all = new int[2];
        for (Entry e : entries) {
            String download = e.downloadId() == null ? "#" + e.id() : e.downloadId();
            if (!period.holds(e.at()) || !counted.add(e.failed() + "|" + download + "|" + e.at())) {
                continue;
            }
            int which = e.failed() ? 1 : 0;
            all[which]++;
            parts.get(period.bucketOf(e.at()))[which]++;
            indexers.computeIfAbsent(e.indexer() == null || e.indexer().isBlank() ? "Unknown" : e.indexer(),
                    k -> new int[2])[which]++;
        }
        return new Downloads(all[0], all[1],
                parts.entrySet().stream().map(p -> new Part(p.getKey(), p.getValue()[0], p.getValue()[1])).toList(),
                indexers.entrySet().stream().map(i -> new Indexer(i.getKey(), i.getValue()[0], i.getValue()[1]))
                        .sorted(Comparator.comparingInt(Indexer::grabbed).thenComparingInt(Indexer::failed).reversed()
                                .thenComparing(Indexer::name)).toList());
    }
}
