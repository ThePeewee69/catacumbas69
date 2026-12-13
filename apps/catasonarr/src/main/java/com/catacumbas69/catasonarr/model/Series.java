package com.catacumbas69.catasonarr.model;

import com.catacumbas69.catarr.model.Language;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A series in the library (orch.md decision 112), with Sonarr's integer id so the clients that keep it (Overseerr,
 * Jellyseerr, Bazarr) work unchanged. Metadata from TVmaze and TMDB; the rest is the user's.
 *
 * @param id Sonarr-style id, from {@code catasonarr_sequences}
 * @param tvdbId TheTVDB's id, the one Sonarr's clients use
 * @param tvMazeId TVmaze's id, where the metadata comes from
 * @param tmdbId TMDB's id, or 0
 * @param tvRageId TVRage's id, or 0
 * @param imdbId IMDb's id, or {@code null}
 * @param title the title
 * @param sortTitle the title for sorting (lower case, without a leading article)
 * @param cleanTitle the title in lower-case letters and digits only
 * @param titleSlug the title in an address
 * @param status {@code continuing}, {@code ended} or {@code upcoming}
 * @param overview the summary, in the configured language when TMDB has it
 * @param network the network or streaming service
 * @param airTime local air time, {@code HH:mm}, or {@code null}
 * @param runtime minutes per episode
 * @param year year of the first episode, or 0
 * @param firstAired first episode's date
 * @param lastAired last episode's date, when ended
 * @param genres genres
 * @param certification age rating, or {@code null}
 * @param ratings rating
 * @param originalLanguage original language
 * @param images poster and fanart
 * @param alternateTitles other titles
 * @param seasons seasons and whether each is monitored
 * @param path the series' folder, e.g. {@code /data/TV/Andor}
 * @param qualityProfileId its quality profile
 * @param seasonFolder whether episodes go into season folders
 * @param monitored whether the series is monitored
 * @param monitorNewItems {@code all} (new seasons are monitored) or {@code none}
 * @param useSceneNumbering whether scene numbering is used
 * @param seriesType {@code standard}, {@code daily} or {@code anime}
 * @param tags tag ids
 * @param added when it was added
 * @param lastInfoSync when its metadata was last refreshed
 * @param addOptions what was asked when it was added
 * @param titles its names: TVmaze's, original, Portuguese and English (decision 146), {@code null} until read
 * @param titleChoice the name it goes by ({@code original}, {@code portuguese}, {@code english} or {@code tvmaze});
 *     {@code null} for TVmaze's, as before the choice existed
 * @param autoUpgrades whether releases better than its files are grabbed by themselves (RSS sync, the searches no
 *     one asked for), orch.md decision 161; {@code null} (as before it existed) is no: then only a search someone
 *     asks for upgrades a file
 * @param monitoring how its episodes were last chosen to be monitored (orch.md decision 163): one of Sonarr's monitor
 *     options, e.g. {@code future}; {@code null} until one is applied, then {@link #monitoringMode()} falls back on
 *     the one it was added with
 * @param searchTerms titles saved from an interactive search to be searched by too, first (orch.md decision 181);
 *     only to search, never to recognise a release's series; {@code null} (as before it existed) is none
 */
@Document("catasonarr_series")
public record Series(
        @Id int id,
        int tvdbId,
        int tvMazeId,
        int tmdbId,
        int tvRageId,
        String imdbId,
        String title,
        String sortTitle,
        String cleanTitle,
        String titleSlug,
        String status,
        String overview,
        String network,
        String airTime,
        int runtime,
        int year,
        Instant firstAired,
        Instant lastAired,
        List<String> genres,
        String certification,
        Ratings ratings,
        Language originalLanguage,
        List<MediaCover> images,
        List<AlternateTitle> alternateTitles,
        List<Season> seasons,
        String path,
        int qualityProfileId,
        boolean seasonFolder,
        boolean monitored,
        String monitorNewItems,
        boolean useSceneNumbering,
        String seriesType,
        Set<Integer> tags,
        Instant added,
        Instant lastInfoSync,
        AddOptions addOptions,
        SeriesTitles titles,
        String titleChoice,
        Boolean autoUpgrades,
        String monitoring,
        List<String> searchTerms) {

    /** Sonarr's monitor options that say how episodes are chosen (not {@code unknown} nor {@code skip}). */
    public static final Set<String> MONITOR_MODES = Set.of("all", "future", "missing", "existing",
            "recent", "pilot", "firstSeason", "lastSeason", "latestSeason", "none");

    /**
     * How its episodes are chosen to be monitored (orch.md decision 163): the last option applied, or the one it
     * was added with; {@code null} when neither is known (e.g. imported from Sonarr).
     *
     * @return the mode, or {@code null}
     */
    public String monitoringMode() {
        if (monitoring != null) {
            return monitoring;
        }
        String added = addOptions == null ? null : addOptions.monitor();
        return added != null && MONITOR_MODES.contains(added) ? added : null;
    }

    /**
     * Whether its files are upgraded by themselves (orch.md decision 161).
     *
     * @return {@code true} only when turned on
     */
    public boolean upgradesAutomatically() {
        return Boolean.TRUE.equals(autoUpgrades);
    }
}
