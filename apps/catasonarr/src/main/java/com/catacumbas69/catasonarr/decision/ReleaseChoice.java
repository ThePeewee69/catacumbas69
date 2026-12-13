package com.catacumbas69.catasonarr.decision;

import com.catacumbas69.catarr.model.Language;
import com.catacumbas69.catarr.quality.QualityModel;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.parser.ParsedEpisodeInfo;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * A release with the episodes, quality and languages someone chose for it, when its name did not say them (orch.md
 * decision 183, Sonarr's <i>Override and grab</i>): only for the series searched.
 */
public final class ReleaseChoice {

    private ReleaseChoice() {
    }

    /**
     * The release as chosen: a copy, the one found is left as it was.
     *
     * @param found the release found
     * @param series the series searched
     * @param episodes the episodes chosen, all of the series
     * @param wholeSeason every episode of their season, to tell a season pack
     * @param quality the quality chosen, or {@code null} to keep what its name says
     * @param languages the languages chosen, or {@code null} to keep what its name says
     * @return the release, for the decision and the grab
     */
    public static RemoteEpisode chosen(RemoteEpisode found, Series series, List<Episode> episodes,
                                       List<Episode> wholeSeason, QualityModel quality, List<Language> languages) {
        List<Episode> sorted = episodes.stream()
                .sorted(Comparator.comparingInt(Episode::seasonNumber).thenComparingInt(Episode::episodeNumber))
                .toList();
        ParsedEpisodeInfo p = found.parsed == null ? new ParsedEpisodeInfo() : found.parsed.copy();
        p.releaseTitle = found.release.title();
        p.seriesTitle = series.title();
        Episode first = sorted.get(0);
        boolean oneSeason = sorted.stream().allMatch(e -> e.seasonNumber() == first.seasonNumber());
        p.seasonNumber = first.seasonNumber();
        p.isMultiSeason = !oneSeason;
        p.fullSeason = oneSeason && sorted.size() > 1 && sorted.size() >= wholeSeason.size();
        p.isPartialSeason = false;
        p.episodeNumbers = p.fullSeason ? new int[0] : sorted.stream().mapToInt(Episode::episodeNumber).toArray();
        p.absoluteEpisodeNumbers = p.fullSeason ? new int[0] : sorted.stream()
                .filter(e -> e.absoluteEpisodeNumber() != null).mapToInt(Episode::absoluteEpisodeNumber).toArray();
        p.airDate = sorted.size() == 1 && "daily".equals(series.seriesType()) ? first.airDate() : null;
        p.special = first.seasonNumber() == 0;
        if (quality != null) {
            p.quality = quality;
        }
        if (languages != null) {
            p.languages = new ArrayList<>(languages);
        }
        RemoteEpisode r = new RemoteEpisode();
        r.parsed = p;
        r.series = series;
        r.episodes = new ArrayList<>(sorted);
        r.release = found.release;
        r.languages = new ArrayList<>(p.languages);
        r.episodeRequested = true;
        r.releaseSource = "InteractiveSearch";
        r.chosen = true;
        return r;
    }

    /**
     * What it is grabbed for, for the rules: the episodes chosen, asked by someone in the interactive search.
     *
     * @param r the release as chosen
     * @return the criteria
     */
    public static SearchCriteria criteria(RemoteEpisode r) {
        Episode first = r.episodes.get(0);
        String type = r.series.seriesType();
        String kind;
        if (r.parsed.fullSeason || r.episodes.size() > 1) {
            kind = "anime".equals(type) ? "animeSeason" : "season";
        } else if ("daily".equals(type) && first.airDate() != null) {
            kind = "daily";
        } else if ("anime".equals(type) && first.absoluteEpisodeNumber() != null) {
            kind = "anime";
        } else {
            kind = first.seasonNumber() == 0 ? "special" : "single";
        }
        return new SearchCriteria(r.series, r.episodes, kind, first.seasonNumber(),
                r.episodes.size() == 1 ? first.episodeNumber() : 0, first.airDate(), first.absoluteEpisodeNumber(),
                true, true, false, null);
    }
}
