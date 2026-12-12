package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catasonarr.model.Episode;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * The subject of a download flow's events, as series and episodes say it (orch.md decision 138); {@link Flow} itself,
 * the flow's id, is in catarr (decision 180).
 */
public final class FlowSubjects {

    private FlowSubjects() {
    }

    /**
     * The subject of a download flow's events (decision 138): the series and its episodes, e.g.
     * {@code Animal Control S05E09}, {@code Animal Control S05E09-E10} (several of one season) or
     * {@code Animal Control S04-S05} (several seasons).
     *
     * @param seriesTitle the series' title
     * @param episodes the episodes, possibly none
     * @return the subject
     */
    public static String subject(String seriesTitle, Collection<Episode> episodes) {
        if (episodes == null || episodes.isEmpty()) {
            return seriesTitle;
        }
        List<Episode> sorted = episodes.stream().sorted(Comparator.comparingInt(Episode::seasonNumber)
                .thenComparingInt(Episode::episodeNumber)).toList();
        Episode first = sorted.get(0);
        Episode last = sorted.get(sorted.size() - 1);
        if (first.seasonNumber() != last.seasonNumber()) {
            return String.format("%s S%02d-S%02d", seriesTitle, first.seasonNumber(), last.seasonNumber());
        }
        if (first.episodeNumber() == last.episodeNumber()) {
            return String.format("%s S%02dE%02d", seriesTitle, first.seasonNumber(), first.episodeNumber());
        }
        return String.format("%s S%02dE%02d-E%02d", seriesTitle, first.seasonNumber(), first.episodeNumber(),
                last.episodeNumber());
    }
}
