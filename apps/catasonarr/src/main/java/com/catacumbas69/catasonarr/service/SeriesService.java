package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catarr.service.QualityService;
import com.catacumbas69.catarr.service.Sequences;
import com.catacumbas69.catarr.service.Titles;
import com.catacumbas69.catasonarr.media.MediaCoverService;
import com.catacumbas69.catasonarr.formats.NameFormats;
import com.catacumbas69.catasonarr.media.IgnoredFiles;
import com.catacumbas69.catasonarr.metadata.EpisodeInfo;
import com.catacumbas69.catasonarr.metadata.ImdbSource;
import com.catacumbas69.catasonarr.metadata.MetadataService;
import com.catacumbas69.catasonarr.metadata.SeriesInfo;
import com.catacumbas69.catasonarr.model.AddOptions;
import com.catacumbas69.catasonarr.model.Blocklist;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.History;
import com.catacumbas69.catasonarr.model.PendingRelease;
import com.catacumbas69.catasonarr.model.RootFolder;
import com.catacumbas69.catasonarr.model.Season;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.model.SeriesTitles;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * The series in the library (orch.md decision 112): add, change, refresh and delete, as Sonarr does them.
 */
@Service
public class SeriesService {

    /** Sequence name. */
    public static final String SEQUENCE = "series";

    private static final Logger LOG = LoggerFactory.getLogger(SeriesService.class);
    /** A season or episode at the end of a search: {@code S01}, {@code S01E02E03}, {@code 1x02}, {@code Season 1}. */
    private static final Pattern SEASON_AT_END = Pattern.compile(
            "(?i)(^|\\s+)(S\\d{1,2}(E\\d{1,3})*|\\d{1,2}x\\d{1,3}|season\\s*\\d{1,2})$");

    /**
     * What is asked when a series is added: Sonarr's {@code POST /api/v3/series}.
     *
     * @param tvdbId TheTVDB's id
     * @param qualityProfileId the quality profile
     * @param path the series' folder, or {@code null} to make it from the root folder and the naming
     * @param rootFolderPath the root folder, when there is no path
     * @param seasonFolder episodes in season folders
     * @param monitored whether the series is monitored
     * @param monitorNewItems {@code all} or {@code none}; {@code null} is {@code all}
     * @param seriesType {@code standard}, {@code daily} or {@code anime}; {@code null} is {@code standard}
     * @param tags tag ids
     * @param seasons the seasons asked to be monitored, or empty
     * @param addOptions what to monitor and whether to search
     */
    public record AddRequest(int tvdbId, int qualityProfileId, String path, String rootFolderPath,
                             boolean seasonFolder, boolean monitored, String monitorNewItems, String seriesType,
                             Set<Integer> tags, List<Season> seasons, AddOptions addOptions) {
    }

    /**
     * What a change may set: Sonarr's {@code PUT /api/v3/series}. Metadata comes from the sources and is not changed
     * here.
     *
     * @param qualityProfileId the quality profile
     * @param path the series' folder
     * @param seasonFolder episodes in season folders
     * @param monitored whether the series is monitored
     * @param monitorNewItems {@code all} or {@code none}
     * @param seriesType {@code standard}, {@code daily} or {@code anime}
     * @param useSceneNumbering scene numbering
     * @param tags tag ids
     * @param seasons the seasons and whether each is monitored; {@code null} keeps them
     * @param titleChoice the name it goes by, or {@code null} to keep it
     * @param autoUpgrades Catasonarr's own: upgrade its files by themselves (decision 161), or {@code null} to keep it
     * @param monitoring the monitor option last applied (decision 163), or {@code null} to keep it
     */
    public record Change(int qualityProfileId, String path, boolean seasonFolder, boolean monitored,
                         String monitorNewItems, String seriesType, boolean useSceneNumbering, Set<Integer> tags,
                         List<Season> seasons, String titleChoice, Boolean autoUpgrades, String monitoring) {

        /**
         * A change without a monitor option, as Sonarr's clients and the editor make.
         *
         * @param qualityProfileId the profile
         * @param path the folder
         * @param seasonFolder seasons in folders
         * @param monitored monitored
         * @param monitorNewItems {@code all} or {@code none}
         * @param seriesType the type
         * @param useSceneNumbering scene numbering
         * @param tags the tags
         * @param seasons the seasons
         * @param titleChoice the name it goes by
         * @param autoUpgrades upgrade by themselves
         */
        @SuppressWarnings("checkstyle:parameternumber")
        public Change(int qualityProfileId, String path, boolean seasonFolder, boolean monitored,
                      String monitorNewItems, String seriesType, boolean useSceneNumbering, Set<Integer> tags,
                      List<Season> seasons, String titleChoice, Boolean autoUpgrades) {
            this(qualityProfileId, path, seasonFolder, monitored, monitorNewItems, seriesType, useSceneNumbering,
                    tags, seasons, titleChoice, autoUpgrades, null);
        }
    }

    private final MongoTemplate mongo;
    private final Sequences sequences;
    private final MetadataService metadata;
    private final EpisodeService episodes;
    private final QualityService quality;
    private final RootFolderService rootFolders;
    private final NamingService naming;
    private final CatarrEvents events;
    private final Clock clock;
    private final MediaCoverService covers;
    private final ImdbSource imdb;
    private final IgnoredFiles ignoredFiles;
    private final NameFormats nameFormats;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param sequences ids
     * @param metadata TVmaze and TMDB
     * @param episodes episodes
     * @param quality quality profiles
     * @param rootFolders root folders
     * @param naming folder naming
     * @param events events
     * @param clock the time
     * @param covers the pictures kept (orch.md decision 128)
     * @param imdb IMDb, the second source (orch.md decision 200)
     * @param ignoredFiles the files that are no episodes (orch.md decision 206), forgotten with the series
     * @param nameFormats the file name formats (orch.md decision 209), a series' forgotten with it
     */
    public SeriesService(MongoTemplate mongo, Sequences sequences, MetadataService metadata, EpisodeService episodes,
                         QualityService quality, RootFolderService rootFolders, NamingService naming,
                         CatarrEvents events, Clock clock, MediaCoverService covers, ImdbSource imdb,
                         IgnoredFiles ignoredFiles, NameFormats nameFormats) {
        this.mongo = mongo;
        this.sequences = sequences;
        this.metadata = metadata;
        this.episodes = episodes;
        this.quality = quality;
        this.rootFolders = rootFolders;
        this.naming = naming;
        this.events = events;
        this.clock = clock;
        this.covers = covers;
        this.imdb = imdb;
        this.ignoredFiles = ignoredFiles;
        this.nameFormats = nameFormats;
    }

    /**
     * Returns every series, by sort title.
     *
     * @return the series
     */
    public List<Series> all() {
        return mongo.find(new Query().with(Sort.by("sortTitle")), Series.class);
    }

    /**
     * Returns a series.
     *
     * @param id the id
     * @return the series
     */
    public Series get(int id) {
        Series series = mongo.findById(id, Series.class);
        if (series == null) {
            throw new NotFoundException("Series " + id);
        }
        return series;
    }

    /**
     * Finds a series by TheTVDB's id.
     *
     * @param tvdbId TheTVDB's id
     * @return the series, or empty
     */
    public Optional<Series> byTvdb(int tvdbId) {
        return Optional.ofNullable(mongo.findOne(Query.query(Criteria.where("tvdbId").is(tvdbId)), Series.class));
    }

    /**
     * The folder a series would get in a root folder, from the naming.
     *
     * @param info the series
     * @return the folder name
     */
    public String folderName(SeriesInfo info) {
        // A new series goes by its original name, so does its folder (decision 146)
        String title = SeriesNames.title(info.titles(), SeriesNames.ORIGINAL, info.title());
        return FolderNames.seriesFolder(naming.get(), new FolderNames.Names(title, info.year(), info.tvdbId(),
                info.tvMazeId(), info.tmdbId(), info.imdbId()));
    }

    /**
     * Adds a series, as Sonarr: reads its metadata, makes its path, creates its episodes and sets what is monitored.
     * No folder is created: that happens when the first episode is imported.
     *
     * @param request what was asked
     * @param actor who did it
     * @return the series
     */
    public Series add(AddRequest request, String actor) {
        if (request.tvdbId() <= 0) {
            throw new BadRequestException("tvdbId", "'Tvdb Id' must be greater than '0'.");
        }
        if (byTvdb(request.tvdbId()).isPresent()) {
            throw new BadRequestException("tvdbId", "This series has already been added");
        }
        // No profile, or one that does not exist (as Seerr may send): the default one (orch.md decision 151)
        int profileId = quality.profileOrDefault(request.qualityProfileId());
        SeriesInfo info = metadata.byTvdb(request.tvdbId()).orElseThrow(() -> new BadRequestException("tvdbId",
                "A series with this ID was not found (TVmaze does not know TheTVDB id " + request.tvdbId() + ")"));
        String path = path(request, info);
        if (mongo.exists(Query.query(Criteria.where("path").is(path)), Series.class)) {
            throw new BadRequestException("path", "Path is already configured for an existing series");
        }
        Instant now = clock.instant();
        int id = sequences.next(SEQUENCE);
        info = imdb.apply(id, info); // IMDb joined, where it says something (orch.md decision 200)
        List<Season> seasons = seasons(info, request.seasons());
        AddOptions options = request.addOptions() == null
                ? new AddOptions(false, false, "unknown", false, false) : request.addOptions();
        Series series = fromInfo(id, info, null, slug(info, id), path, profileId,
                request.seasonFolder(), request.monitored(), orDefault(request.monitorNewItems(), "all"),
                false, orDefault(request.seriesType(), "standard"),
                request.tags() == null ? Set.of() : request.tags(), now, now, options, seasons);
        List<Episode> created = newEpisodes(id, info.episodes(), seasons);
        MonitorRules.Result monitoring = MonitorRules.apply(options.monitor(), options.ignoreEpisodesWithoutFiles(),
                series.status(), created, seasons, now);
        series = withSeasons(series, monitoring.seasons());
        mongo.insert(series);
        if (!monitoring.episodes().isEmpty()) {
            mongo.insert(monitoring.episodes(), Episode.class);
        }
        events.change("series", "added", subject(series), actor, null, describe(series));
        covers.refreshed(series);
        LOG.info("Series added: {} ({} episodes, {} monitored) by {}", subject(series), monitoring.episodes().size(),
                monitoring.episodes().stream().filter(Episode::monitored).count(), actor);
        return series;
    }

    /**
     * Changes what the user sets on a series. A season's monitored flag, when it changes, is applied to its
     * episodes, as Sonarr does.
     *
     * @param id the series
     * @param change the new values
     * @param actor who did it
     * @return the series
     */
    public Series update(int id, Change change, String actor) {
        return update(id, change, actor, true);
    }

    /**
     * What Sonarr's series editor changes on many series at once (orch.md decision 151); a field left {@code null}
     * stays as each series has it.
     *
     * @param seriesIds the series
     * @param qualityProfileId their profile, or {@code null}
     * @param monitored monitored or not, or {@code null}
     * @param seasonFolder season folders or not, or {@code null}
     * @param seriesType {@code standard}, {@code daily} or {@code anime}, or {@code null}
     * @param monitorNewItems {@code all} or {@code none}, or {@code null}
     * @param autoUpgrades Catasonarr's own: upgrade their files by themselves (decision 161), or {@code null}
     */
    public record EditorChange(List<Integer> seriesIds, Integer qualityProfileId, Boolean monitored,
                               Boolean seasonFolder, String seriesType, String monitorNewItems,
                               Boolean autoUpgrades) {
    }

    /**
     * Applies one of Sonarr's monitor options to series already in the library (orch.md decision 163), as the add
     * does: each episode monitored or not by the option ({@code future}: only what has not aired, those with a file
     * too; {@code missing}: without a file or not aired; {@code existing}: with a file or not aired), the seasons
     * after them, and with {@code future} the new seasons monitored when they come. The option is kept on the
     * series, to find and filter by. Each series is one {@code series.updated}, with how many episodes were
     * monitored and unmonitored.
     *
     * @param ids the series
     * @param mode the monitor option
     * @param actor who did it
     * @return the series as saved
     */
    public List<Series> applyMonitoring(List<Integer> ids, String mode, String actor) {
        if (mode == null || !Series.MONITOR_MODES.contains(mode)) {
            throw new BadRequestException("monitor", "Unknown monitor option: " + mode);
        }
        Instant now = clock.instant();
        List<Series> out = new ArrayList<>();
        for (int id : ids == null ? List.<Integer>of() : ids) {
            Series before = get(id);
            List<Episode> current = episodes.bySeries(id, null);
            Map<Integer, Boolean> was = new HashMap<>();
            current.forEach(e -> was.put(e.id(), e.monitored()));
            MonitorRules.Result r = MonitorRules.apply(mode, false, before.status(), current, before.seasons(), now);
            List<Integer> on = r.episodes().stream().filter(e -> e.monitored() && !was.get(e.id()))
                    .map(Episode::id).toList();
            List<Integer> off = r.episodes().stream().filter(e -> !e.monitored() && was.get(e.id()))
                    .map(Episode::id).toList();
            if (!on.isEmpty()) {
                mongo.updateMulti(Query.query(Criteria.where("id").in(on)), Update.update("monitored", true),
                        Episode.class);
            }
            if (!off.isEmpty()) {
                mongo.updateMulti(Query.query(Criteria.where("id").in(off)), Update.update("monitored", false),
                        Episode.class);
            }
            Series after = withMonitoring(before, r.seasons(),
                    "future".equals(mode) ? "all" : before.monitorNewItems(), mode);
            mongo.save(after);
            Map<String, Object> changed = new LinkedHashMap<>(describe(after));
            changed.put("episodesMonitored", on.size());
            changed.put("episodesUnmonitored", off.size());
            events.change("series", "updated", subject(after), actor, describe(before), changed);
            LOG.info("Monitoring of {} set to {} by {}: {} episodes monitored, {} unmonitored", subject(after), mode,
                    actor, on.size(), off.size());
            out.add(after);
        }
        return out;
    }

    private static Series withMonitoring(Series s, List<Season> seasons, String monitorNewItems, String mode) {
        return new Series(s.id(), s.tvdbId(), s.tvMazeId(), s.tmdbId(), s.tvRageId(), s.imdbId(), s.title(),
                s.sortTitle(), s.cleanTitle(), s.titleSlug(), s.status(), s.overview(), s.network(), s.airTime(),
                s.runtime(), s.year(), s.firstAired(), s.lastAired(), s.genres(), s.certification(), s.ratings(),
                s.originalLanguage(), s.images(), s.alternateTitles(), seasons, s.path(), s.qualityProfileId(),
                s.seasonFolder(), s.monitored(), monitorNewItems, s.useSceneNumbering(), s.seriesType(), s.tags(),
                s.added(), s.lastInfoSync(), s.addOptions(), s.titles(), s.titleChoice(), s.autoUpgrades(), mode,
                s.searchTerms());
    }

    /**
     * Sonarr's series editor: changes many series, each with its own {@code series.updated} event; the files of
     * those given another profile are graded again together, with one {@code wanted.recalculated} (orch.md decision
     * 151).
     *
     * @param change what changes, and on which series
     * @param actor who did it
     * @return the series as they are now
     */
    public List<Series> edit(EditorChange change, String actor) {
        if (change.seriesIds() == null || change.seriesIds().isEmpty()) {
            throw new BadRequestException("seriesIds", "No series chosen");
        }
        if (change.qualityProfileId() != null && !quality.profileExists(change.qualityProfileId())) {
            throw new BadRequestException("qualityProfileId", "QualityProfile does not exist");
        }
        List<Series> done = new ArrayList<>();
        Set<Integer> regrade = new LinkedHashSet<>();
        for (int id : change.seriesIds()) {
            Series before = get(id);
            Change one = new Change(either(change.qualityProfileId(), before.qualityProfileId()), before.path(),
                    either(change.seasonFolder(), before.seasonFolder()),
                    either(change.monitored(), before.monitored()),
                    orDefault(change.monitorNewItems(), before.monitorNewItems()),
                    orDefault(change.seriesType(), before.seriesType()), before.useSceneNumbering(), before.tags(),
                    null, null, change.autoUpgrades(), null);
            Series after = update(id, one, actor, false);
            if (after.qualityProfileId() != before.qualityProfileId()) {
                regrade.add(id);
            }
            done.add(after);
        }
        if (!regrade.isEmpty()) {
            events.tell(WantedStale.manySeries(regrade, "series editor (" + regrade.size() + " series)",
                    actor));
        }
        return done;
    }

    private static <T> T either(T value, T fallback) {
        return value == null ? fallback : value;
    }

    private Series update(int id, Change change, String actor, boolean regrade) {
        Series before = get(id);
        if (!quality.profileExists(change.qualityProfileId())) {
            throw new BadRequestException("qualityProfileId", "QualityProfile does not exist");
        }
        String path = change.path() == null || change.path().isBlank() ? before.path()
                : RootFolderService.normalize(change.path());
        if (!path.equals(before.path())
                && mongo.exists(Query.query(Criteria.where("path").is(path).and("id").ne(id)), Series.class)) {
            throw new BadRequestException("path", "Path is already configured for an existing series");
        }
        List<Season> seasons = change.seasons() == null || change.seasons().isEmpty() ? before.seasons()
                : mergeSeasonFlags(before.seasons(), change.seasons());
        // The name it goes by (decision 146): its title everywhere; the folder and files follow only with a rename
        String choice = change.titleChoice() == null ? before.titleChoice() : change.titleChoice();
        if (choice != null && !SeriesNames.CHOICES.contains(choice)) {
            throw new BadRequestException("titleChoice", "Must be original, portuguese, english or tvmaze");
        }
        String title = choice == null || choice.equals(SeriesNames.choice(before)) ? before.title()
                : SeriesNames.title(before.titles(), choice, before.title());
        Series after = new Series(id, before.tvdbId(), before.tvMazeId(), before.tmdbId(), before.tvRageId(),
                before.imdbId(), title, Titles.sort(title), Titles.clean(title), before.titleSlug(),
                before.status(), before.overview(), before.network(), before.airTime(), before.runtime(),
                before.year(), before.firstAired(), before.lastAired(), before.genres(), before.certification(),
                before.ratings(), before.originalLanguage(), before.images(), before.alternateTitles(), seasons, path,
                change.qualityProfileId(), change.seasonFolder(), change.monitored(),
                orDefault(change.monitorNewItems(), before.monitorNewItems()),
                change.useSceneNumbering(), orDefault(change.seriesType(), before.seriesType()),
                change.tags() == null ? before.tags() : change.tags(), before.added(), before.lastInfoSync(),
                before.addOptions(), before.titles(), choice, either(change.autoUpgrades(), before.autoUpgrades()),
                either(change.monitoring(), before.monitoring()), before.searchTerms());
        mongo.save(after);
        applySeasonFlags(id, before.seasons(), seasons, actor);
        events.change("series", "updated", subject(after), actor, describe(before), describe(after));
        if (regrade && before.qualityProfileId() != after.qualityProfileId()) {
            events.tell(WantedStale.series(id, subject(after), actor));
        }
        return after;
    }

    /**
     * Adds the series a Fix match chose (decision 176) with the folder of the one that had it, that one's profile,
     * season folders, monitoring and tags; that one keeps a placeholder folder until it leaves the library.
     *
     * @param had the series that had the folder
     * @param tvdbId the series to add
     * @param actor who asked
     * @return the series added
     */
    public Series addInPlaceOf(Series had, int tvdbId, String actor) {
        String folder = had.path();
        String mode = had.monitoring() != null && Series.MONITOR_MODES.contains(had.monitoring())
                ? had.monitoring() : "all";
        repoint(had.id(), folder + "#fixmatch", actor);
        try {
            return add(new AddRequest(tvdbId, had.qualityProfileId(), folder, null, had.seasonFolder(),
                    had.monitored(), had.monitorNewItems(), "standard", had.tags(), List.of(),
                    new AddOptions(false, false, mode, false, false)), actor);
        } catch (RuntimeException e) {
            repoint(had.id(), folder, actor);
            throw e;
        }
    }

    /**
     * Saves a title to search a series by, from an interactive search (orch.md decision 181): searched first by
     * every search after, never used to recognise a release's series. A season or episode at its end
     * ({@code S01}, {@code S01E02}, {@code 1x02}, {@code Season 1}) is left out, as each search adds its own.
     *
     * @param id the series
     * @param term what was searched for
     * @param actor who asked
     * @return the title saved
     */
    public String addSearchTerm(int id, String term, String actor) {
        String title = searchTitle(term);
        Series before = get(id);
        mongo.updateFirst(Query.query(Criteria.where("id").is(id)), new Update().addToSet("searchTerms", title),
                Series.class);
        Series after = get(id);
        events.change("series", "updated", subject(after), actor, describe(before), describe(after));
        LOG.info("Search title \"{}\" saved for {} by {}", title, subject(after), actor);
        return title;
    }

    /**
     * Forgets a title saved to search a series by (orch.md decision 181).
     *
     * @param id the series
     * @param term the title saved
     * @param actor who asked
     * @return the series
     */
    public Series removeSearchTerm(int id, String term, String actor) {
        Series before = get(id);
        if (before.searchTerms() == null || !before.searchTerms().contains(term)) {
            throw new NotFoundException("Search title " + term + " of " + subject(before));
        }
        mongo.updateFirst(Query.query(Criteria.where("id").is(id)), new Update().pull("searchTerms", term),
                Series.class);
        Series after = get(id);
        events.change("series", "updated", subject(after), actor, describe(before), describe(after));
        LOG.info("Search title \"{}\" of {} forgotten by {}", term, subject(after), actor);
        return after;
    }

    /** What is saved of a search: the text without a season or episode at its end. */
    static String searchTitle(String term) {
        String title = term == null ? "" : SEASON_AT_END.matcher(term.strip()).replaceAll("").strip();
        if (title.isEmpty()) {
            throw new BadRequestException("term", "Write a title to save");
        }
        if (title.length() > 200) {
            throw new BadRequestException("term", "At most 200 characters");
        }
        return title;
    }

    /**
     * Gives a series another folder, without moving anything on the NAS: a Fix match's (decision 176), which may
     * swap the folders of two series, so the folder may still be another's for a moment.
     *
     * @param id the series
     * @param path its folder now
     * @param actor who asked
     * @return the series
     */
    public Series repoint(int id, String path, String actor) {
        Series before = get(id);
        mongo.updateFirst(Query.query(Criteria.where("id").is(id)), Update.update("path", path), Series.class);
        Series after = get(id);
        events.change("series", "updated", subject(after), actor, describe(before), describe(after));
        return after;
    }

    /**
     * Deletes a series, its episodes, files, history, blocklist and held-back releases (orch.md decision 122); with
     * {@code deleteFiles}, its folder too, as Sonarr does (orch.md decision
     * 112: the user chose to). The folder must be inside a root folder and not be one.
     *
     * @param id the series
     * @param deleteFiles delete the series' folder from the NAS
     * @param actor who did it
     */
    public void delete(int id, boolean deleteFiles, String actor) {
        Series series = get(id);
        boolean deleted = false;
        if (deleteFiles && series.path() != null) {
            deleted = deleteFolder(series.path());
        }
        Query ofSeries = Query.query(Criteria.where("seriesId").is(id));
        mongo.remove(ofSeries, Episode.class);
        mongo.remove(ofSeries, EpisodeFile.class);
        mongo.remove(ofSeries, History.class);
        mongo.remove(ofSeries, Blocklist.class);
        mongo.remove(ofSeries, PendingRelease.class);
        mongo.remove(Query.query(Criteria.where("id").is(id)), Series.class);
        Map<String, Object> details = describe(series);
        details.put("deleteFiles", deleteFiles);
        details.put("folderDeleted", deleted);
        events.change("series", "deleted", subject(series), actor, details, null);
        covers.deleted(id);
        imdb.forget(id);
        ignoredFiles.forget(id);
        nameFormats.forget(id);
        LOG.info("Series deleted: {} (files deleted: {}) by {}", subject(series), deleted, actor);
    }

    /**
     * Reads a series' metadata again and updates it and its episodes: new episodes are added (monitored as their
     * season), changed ones updated (their monitored flag kept), and the ones the source no longer has removed.
     *
     * @param id the series
     * @param actor who asked: the user, or {@link CatarrEvents#SELF}
     * @return the series, or the same series unchanged when TVmaze no longer has it
     */
    public Series refresh(int id, String actor) {
        Series series = get(id);
        Optional<SeriesInfo> found = series.tvMazeId() > 0 ? metadata.byTvMaze(series.tvMazeId(), series.tmdbId())
                : metadata.byTvdb(series.tvdbId());
        if (found.isEmpty()) {
            LOG.warn("Series not refreshed, TVmaze no longer has it: {}", subject(series));
            return series;
        }
        SeriesInfo info = imdb.apply(id, found.get()); // IMDb joined (orch.md decision 200)
        List<Season> seasons = new ArrayList<>(series.seasons());
        Set<Integer> known = seasons.stream().map(Season::seasonNumber).collect(Collectors.toSet());
        boolean monitorNew = "all".equals(series.monitorNewItems());
        info.episodes().stream().map(EpisodeInfo::seasonNumber).distinct().sorted()
                .filter(n -> !known.contains(n))
                .forEach(n -> seasons.add(new Season(n, monitorNew && n > 0)));
        seasons.sort(Comparator.comparingInt(Season::seasonNumber));
        Series after = fromInfo(id, info, series, series.titleSlug(), series.path(), series.qualityProfileId(),
                series.seasonFolder(), series.monitored(), series.monitorNewItems(), series.useSceneNumbering(),
                series.seriesType(), series.tags(), series.added(), clock.instant(), series.addOptions(), seasons);
        mongo.save(after);
        int[] counts = refreshEpisodes(id, info.episodes(), seasons);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("added", counts[0]);
        details.put("updated", counts[1]);
        details.put("removed", counts[2]);
        events.action("series", "refreshed", subject(after), actor, details);
        covers.refreshed(after);
        return after;
    }

    /**
     * Describes a series for an event.
     *
     * @param s the series
     * @return its values
     */
    public static Map<String, Object> describe(Series s) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("id", s.id());
        d.put("tvdbId", s.tvdbId());
        d.put("title", s.title());
        d.put("path", s.path());
        d.put("qualityProfileId", s.qualityProfileId());
        d.put("monitored", s.monitored());
        d.put("monitorNewItems", s.monitorNewItems());
        d.put("seasonFolder", s.seasonFolder());
        d.put("seriesType", s.seriesType());
        d.put("tags", s.tags());
        d.put("autoUpgrades", s.upgradesAutomatically());
        d.put("searchTerms", s.searchTerms());
        d.put("monitoring", s.monitoringMode());
        d.put("monitoredSeasons", s.seasons().stream().filter(Season::monitored).map(Season::seasonNumber).toList());
        return d;
    }

    private String path(AddRequest request, SeriesInfo info) {
        if (request.path() != null && !request.path().isBlank()) {
            String path = RootFolderService.normalize(request.path());
            if (!Path.of(path).isAbsolute()) {
                throw new BadRequestException("path", "Invalid Path");
            }
            return path;
        }
        if (request.rootFolderPath() == null || request.rootFolderPath().isBlank()) {
            throw new BadRequestException("rootFolderPath", "'Root Folder Path' must not be empty.");
        }
        String root = RootFolderService.normalize(request.rootFolderPath());
        if (!rootFolders.isRootFolder(root)) {
            throw new BadRequestException("rootFolderPath", "Root folder '" + root + "' does not exist");
        }
        return Path.of(root, folderName(info)).toString();
    }

    private static List<Season> seasons(SeriesInfo info, List<Season> asked) {
        Map<Integer, Boolean> wanted = new HashMap<>();
        if (asked != null) {
            asked.forEach(s -> wanted.put(s.seasonNumber(), s.monitored()));
        }
        TreeMap<Integer, Season> seasons = new TreeMap<>();
        info.episodes().forEach(e -> seasons.computeIfAbsent(e.seasonNumber(),
                n -> new Season(n, wanted.getOrDefault(n, n > 0))));
        wanted.forEach((n, monitored) -> seasons.putIfAbsent(n, new Season(n, monitored)));
        return new ArrayList<>(seasons.values());
    }

    private List<Episode> newEpisodes(int seriesId, List<EpisodeInfo> infos, List<Season> seasons) {
        if (infos.isEmpty()) {
            return List.of();
        }
        Map<Integer, Boolean> monitored = seasons.stream()
                .collect(Collectors.toMap(Season::seasonNumber, Season::monitored, (a, b) -> a));
        int next = sequences.reserve(EpisodeService.SEQUENCE, infos.size());
        List<Episode> created = new ArrayList<>();
        for (EpisodeInfo e : infos) {
            created.add(episode(next++, seriesId, e, monitored.getOrDefault(e.seasonNumber(), false), 0));
        }
        return created;
    }

    private int[] refreshEpisodes(int seriesId, List<EpisodeInfo> infos, List<Season> seasons) {
        List<Episode> current = episodes.bySeries(seriesId, null);
        Map<Integer, Episode> byTvMaze = current.stream()
                .collect(Collectors.toMap(Episode::tvMazeId, Function.identity(), (a, b) -> a));
        Map<Integer, Boolean> monitored = seasons.stream()
                .collect(Collectors.toMap(Season::seasonNumber, Season::monitored, (a, b) -> a));
        // An episode only IMDb had (its TVmaze id below 0) stays the same episode, with its file, when another id
        // comes for its season and number: TVmaze's, once TVmaze has it (orch.md decision 200)
        Map<String, Episode> imdbOnly = current.stream().filter(e -> e.tvMazeId() < 0)
                .collect(Collectors.toMap(e -> e.seasonNumber() + "x" + e.episodeNumber(), Function.identity(),
                        (a, b) -> a));
        List<EpisodeInfo> added = new ArrayList<>();
        Set<Integer> kept = new LinkedHashSet<>();
        BulkOperations bulk = mongo.bulkOps(BulkOperations.BulkMode.UNORDERED, Episode.class);
        int updated = 0;
        for (EpisodeInfo info : infos) {
            Episode old = byTvMaze.get(info.tvMazeId());
            if (old == null && !byTvMaze.containsKey(info.tvMazeId())) {
                old = imdbOnly.remove(info.seasonNumber() + "x" + info.episodeNumber());
            }
            if (old == null) {
                added.add(info);
            } else {
                kept.add(old.id());
                Episode fresh = episode(old.id(), seriesId, info, old.monitored(), old.episodeFileId());
                if (!fresh.equals(old)) {
                    // Only what TVmaze says: its monitoring and its file are kept by their own writes (decision 149)
                    bulk.updateOne(Query.query(Criteria.where("id").is(old.id())), metadata(fresh));
                    updated++;
                }
            }
        }
        if (!added.isEmpty()) {
            int next = sequences.reserve(EpisodeService.SEQUENCE, added.size());
            for (EpisodeInfo info : added) {
                bulk.insert(episode(next++, seriesId, info, monitored.getOrDefault(info.seasonNumber(), false), 0));
            }
        }
        List<Integer> removed = current.stream().map(Episode::id).filter(i -> !kept.contains(i)).toList();
        if (!removed.isEmpty()) {
            bulk.remove(Query.query(Criteria.where("id").in(removed)));
        }
        if (updated > 0 || !added.isEmpty() || !removed.isEmpty()) {
            bulk.execute();
        }
        return new int[] {added.size(), updated, removed.size()};
    }

    private void applySeasonFlags(int seriesId, List<Season> before, List<Season> after, String actor) {
        Map<Integer, Boolean> old = before.stream()
                .collect(Collectors.toMap(Season::seasonNumber, Season::monitored, (a, b) -> a));
        for (Season season : after) {
            Boolean was = old.get(season.seasonNumber());
            if (was != null && was != season.monitored()) {
                List<Integer> ids = episodes.bySeries(seriesId, season.seasonNumber()).stream().map(Episode::id)
                        .toList();
                episodes.setMonitored(ids, season.monitored(), actor);
            }
        }
    }

    private static List<Season> mergeSeasonFlags(List<Season> current, List<Season> asked) {
        Map<Integer, Boolean> wanted = asked.stream()
                .collect(Collectors.toMap(Season::seasonNumber, Season::monitored, (a, b) -> b));
        return current.stream().map(s -> new Season(s.seasonNumber(),
                wanted.getOrDefault(s.seasonNumber(), s.monitored()))).toList();
    }

    private boolean deleteFolder(String path) {
        Path folder = Path.of(path).normalize();
        Optional<RootFolder> root = rootFolders.containing(folder.toString());
        if (root.isEmpty()) {
            throw new BadRequestException("deleteFiles", "The series' folder " + folder
                    + " is not inside a root folder; delete it by hand");
        }
        if (!Files.exists(folder)) {
            return false;
        }
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException failed) throws IOException {
                    if (failed != null) {
                        throw failed;
                    }
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
            return true;
        } catch (IOException e) {
            throw new IllegalStateException("The series' folder " + folder + " was not deleted: " + e.getMessage(),
                    e);
        }
    }

    private String slug(SeriesInfo info, int id) {
        String slug = Titles.slug(info.title());
        if (slug.isEmpty() || mongo.exists(Query.query(Criteria.where("titleSlug").is(slug)), Series.class)) {
            slug = (slug.isEmpty() ? "series" : slug) + "-" + (info.tvdbId() > 0 ? info.tvdbId() : id);
        }
        return slug;
    }

    private static Episode episode(int id, int seriesId, EpisodeInfo e, boolean monitored, int fileId) {
        return new Episode(id, seriesId, e.tvMazeId(), e.seasonNumber(), e.episodeNumber(),
                e.absoluteEpisodeNumber(), e.title(), e.overview(), e.airDate(), e.airDateUtc(), e.runtime(),
                monitored, e.images(), fileId);
    }

    /** An episode's fields that come from TVmaze, to update without touching its monitoring or its file. */
    private static Update metadata(Episode e) {
        return Update.update("tvMazeId", e.tvMazeId()).set("seasonNumber", e.seasonNumber())
                .set("episodeNumber", e.episodeNumber()).set("absoluteEpisodeNumber", e.absoluteEpisodeNumber())
                .set("title", e.title()).set("overview", e.overview()).set("airDate", e.airDate())
                .set("airDateUtc", e.airDateUtc()).set("runtime", e.runtime()).set("images", e.images());
    }

    private static Series fromInfo(int id, SeriesInfo info, Series old, String slug, String path, int profile,
                                   boolean seasonFolder, boolean monitored, String monitorNewItems,
                                   boolean useSceneNumbering, String seriesType, Set<Integer> tags, Instant added,
                                   Instant lastInfoSync, AddOptions addOptions, List<Season> seasons) {
        // A new series goes by its original name; one added before the choice existed keeps TVmaze's (decision 146)
        String choice = old == null ? SeriesNames.ORIGINAL : old.titleChoice();
        // A name TMDB did not give this time (TMDB down) is kept from before, so the title does not change by itself
        SeriesTitles titles = SeriesNames.merge(info.titles(), old == null ? null : old.titles());
        String title = SeriesNames.title(titles, choice == null ? SeriesNames.TVMAZE : choice, info.title());
        return new Series(id, info.tvdbId() > 0 ? info.tvdbId() : old == null ? 0 : old.tvdbId(), info.tvMazeId(),
                info.tmdbId() > 0 ? info.tmdbId() : old == null ? 0 : old.tmdbId(), info.tvRageId(), info.imdbId(),
                title, Titles.sort(title), Titles.clean(title), slug, info.status(),
                info.overview(), info.network(), info.airTime(), info.runtime(), info.year(), info.firstAired(),
                info.lastAired(), info.genres(), old == null ? null : old.certification(), info.ratings(),
                info.originalLanguage(), info.images(), info.alternateTitles(), seasons, path, profile, seasonFolder,
                monitored, monitorNewItems, useSceneNumbering, seriesType, tags, added, lastInfoSync, addOptions,
                titles, choice, old == null ? null : old.autoUpgrades(), old == null ? null : old.monitoring(),
                old == null ? null : old.searchTerms());
    }

    private static Series withSeasons(Series s, List<Season> seasons) {
        return new Series(s.id(), s.tvdbId(), s.tvMazeId(), s.tmdbId(), s.tvRageId(), s.imdbId(), s.title(),
                s.sortTitle(), s.cleanTitle(), s.titleSlug(), s.status(), s.overview(), s.network(), s.airTime(),
                s.runtime(), s.year(), s.firstAired(), s.lastAired(), s.genres(), s.certification(), s.ratings(),
                s.originalLanguage(), s.images(), s.alternateTitles(), seasons, s.path(), s.qualityProfileId(),
                s.seasonFolder(), s.monitored(), s.monitorNewItems(), s.useSceneNumbering(), s.seriesType(), s.tags(),
                s.added(), s.lastInfoSync(), s.addOptions(), s.titles(), s.titleChoice(), s.autoUpgrades(),
                s.monitoring(), s.searchTerms());
    }

    private static String subject(Series s) {
        return s.title() + " (" + s.id() + ")";
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
