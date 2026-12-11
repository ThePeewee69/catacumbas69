package com.catacumbas69.catasonarr.media;

import com.catacumbas69.catasonarr.decision.ReleaseMatcher;
import com.catacumbas69.catasonarr.metadata.MetadataService;
import com.catacumbas69.catasonarr.metadata.SeriesInfo;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.MediaCover;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.parser.ParsedEpisodeInfo;
import com.catacumbas69.catasonarr.parser.Parser;
import com.catacumbas69.catasonarr.service.BadRequestException;
import com.catacumbas69.catasonarr.service.CatasonarrEvents;
import com.catacumbas69.catasonarr.service.EpisodeFileService;
import com.catacumbas69.catasonarr.service.Flow;
import com.catacumbas69.catasonarr.service.MatchSuspects;
import com.catacumbas69.catasonarr.service.SeriesService;
import com.catacumbas69.catasonarr.service.WantedStale;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Fix match (orch.md decision 176), as Plex's: a folder belongs to another series than the one Catasonarr gave it.
 * The series is chosen from TVmaze; when it is in the library with another folder, the two series swap folders
 * (Hugo's choice); when it is not, it is added with this folder, the profile and the monitoring of the one that had
 * it, and that one leaves the library, its files kept on the NAS. Nothing moves on the NAS: the files are linked
 * again to the episodes of the series that now has their folder (by their names, keeping what was read of them),
 * and those not linked before are added as a rescan adds them, without being "found on disk". Whatever does not fit
 * the series stays where it is, unlinked, and is said. Each series changed is a {@code series.matchfixed}.
 */
@Service
public class FixMatch {

    private static final Logger LOG = LoggerFactory.getLogger(FixMatch.class);

    /**
     * A series TVmaze found for a folder.
     *
     * @param tvdbId TheTVDB's id: what the library knows series by; 0 when TVmaze has none (it cannot be chosen)
     * @param tvMazeId TVmaze's id
     * @param title its title
     * @param year its first year
     * @param network its network
     * @param status e.g. {@code Running}
     * @param overview its summary
     * @param poster its poster's address, or {@code null}
     * @param seriesId the series in the library, or 0 when it is not there
     * @param path its folder in the library, or {@code null}
     */
    public record Candidate(int tvdbId, int tvMazeId, String title, int year, String network, String status,
                            String overview, String poster, int seriesId, String path) {
    }

    /**
     * What happened to one series.
     *
     * @param seriesId the series
     * @param title its title
     * @param path its folder now, or {@code null} when it left the library
     * @param relinked files linked again to its episodes
     * @param added files of its folder not linked before, now added
     * @param notLinked files of its folder that fit none of its episodes, left where they are
     * @param removed whether it left the library
     */
    public record Outcome(int seriesId, String title, String path, int relinked, int added, List<String> notLinked,
                          boolean removed) {
    }

    /**
     * One line for the command's message.
     *
     * @param o what happened to a series
     * @return e.g. "One Piece (One Piece (1999)): 25 linked again, 300 added, 2 not linked"
     */
    public static String message(Outcome o) {
        if (o.removed()) {
            return o.title() + ": left the library";
        }
        String folder = o.path() == null ? "" : " (" + Path.of(o.path()).getFileName() + ")";
        return o.title() + folder + ": " + o.relinked() + " linked again, " + o.added() + " added, "
                + o.notLinked().size() + " not linked";
    }

    private final SeriesService series;
    private final EpisodeFileService files;
    private final ReleaseMatcher matcher;
    private final EpisodeImporter importer;
    private final RecycleBin recycleBin;
    private final MetadataService metadata;
    private final CatasonarrEvents events;
    private final MatchSuspects suspects;

    /**
     * Creates the Fix match.
     *
     * @param series the series
     * @param files the episode files
     * @param matcher which episodes a parsed name is
     * @param importer adds the files of a folder where they are
     * @param recycleBin what is in the recycle bin is not a series' file
     * @param metadata TVmaze
     * @param events the events, for the audit
     * @param suspects the series that seem to be in another's folder, seen again here
     */
    public FixMatch(SeriesService series, EpisodeFileService files, ReleaseMatcher matcher, EpisodeImporter importer,
                    RecycleBin recycleBin, MetadataService metadata, CatasonarrEvents events,
                    MatchSuspects suspects) {
        this.series = series;
        this.files = files;
        this.matcher = matcher;
        this.importer = importer;
        this.recycleBin = recycleBin;
        this.metadata = metadata;
        this.events = events;
        this.suspects = suspects;
    }

    /**
     * The series TVmaze finds for a folder, each with where it is in the library, if it is.
     *
     * @param term what to search, e.g. the folder's name
     * @return the series found
     */
    public List<Candidate> candidates(String term) {
        if (term == null || term.isBlank()) {
            return List.of();
        }
        Map<Integer, Series> library = series.all().stream()
                .collect(Collectors.toMap(Series::tvdbId, Function.identity(), (a, b) -> a));
        List<Candidate> out = new ArrayList<>();
        for (SeriesInfo info : metadata.lookup(term)) {
            Series in = info.tvdbId() > 0 ? library.get(info.tvdbId()) : null;
            out.add(new Candidate(info.tvdbId(), info.tvMazeId(), info.title(), info.year(), info.network(),
                    info.status(), info.overview(), poster(info.images()), in == null ? 0 : in.id(),
                    in == null ? null : in.path()));
        }
        return out;
    }

    /**
     * Gives a series' folder to the series chosen: the two swap folders when it is in the library; else it is added
     * with this folder and the series that had it leaves the library (its files stay on the NAS).
     *
     * @param seriesId the series that has the folder now
     * @param tvdbId the series the folder belongs to
     * @param actor who asked
     * @return what happened to each series
     */
    public List<Outcome> fix(int seriesId, int tvdbId, String actor) {
        return Flow.with(Flow.newId(), () -> fixInFlow(seriesId, tvdbId, actor));
    }

    /**
     * Gives a folder no series has yet (Import library) to a series of the library: it leaves its folder, whose files
     * stay on the NAS, unlinked (that folder can then be imported), and takes this one.
     *
     * @param path the folder
     * @param tvdbId the series of the library it belongs to
     * @param actor who asked
     * @return what happened to the series
     */
    public List<Outcome> fixFolder(String path, int tvdbId, String actor) {
        return Flow.with(Flow.newId(), () -> {
            Series gets = series.byTvdb(tvdbId).orElseThrow(() -> new BadRequestException("tvdbId",
                    "This series is not in the library: import the folder with it instead"));
            Path folder = Path.of(path).normalize();
            if (!Files.isDirectory(folder)) {
                throw new BadRequestException("path", "Not a folder: " + path);
            }
            if (series.all().stream().anyMatch(x -> x.path() != null && Path.of(x.path()).normalize().equals(folder))) {
                throw new BadRequestException("path", "The folder is another series': use its Fix match");
            }
            String was = gets.path();
            files.bySeries(gets.id()).forEach(f -> files.delete(f.id())); // they stay on the NAS, in its old folder
            Series now = series.repoint(gets.id(), folder.toString(), actor);
            Outcome outcome = settle(now, List.of(), was, null, actor);
            events.wantedStale(WantedStale.manySeries(Set.of(now.id()), "fix match of " + now.title(), actor));
            return List.of(outcome);
        });
    }

    private List<Outcome> fixInFlow(int seriesId, int tvdbId, String actor) {
        Series had = series.get(seriesId);
        if (had.tvdbId() == tvdbId) {
            throw new BadRequestException("tvdbId", "The folder is already this series'");
        }
        if (tvdbId <= 0) {
            throw new BadRequestException("tvdbId", "TVmaze knows no TheTVDB id for this series: it cannot be added");
        }
        String folder = had.path();
        List<EpisodeFile> itsFiles = files.bySeries(had.id());
        Optional<Series> existing = series.byTvdb(tvdbId);
        List<Outcome> outcomes = new ArrayList<>();
        if (existing.isPresent()) {
            Series other = existing.get();
            String otherFolder = other.path();
            List<EpisodeFile> otherFiles = files.bySeries(other.id());
            Series gets = series.repoint(other.id(), folder, actor);
            Series gives = series.repoint(had.id(), otherFolder, actor);
            outcomes.add(settle(gets, itsFiles, otherFolder, had.title(), actor));
            outcomes.add(settle(gives, otherFiles, folder, other.title(), actor));
        } else {
            Series added = series.addInPlaceOf(had, tvdbId, actor);
            outcomes.add(settle(added, itsFiles, null, had.title(), actor));
            series.delete(had.id(), false, actor);
            suspects.forget(had.id());
            outcomes.add(new Outcome(had.id(), had.title(), null, 0, 0, List.of(), true));
            told(had, added, folder, outcomes.get(1), actor);
        }
        Set<Integer> touched = outcomes.stream().filter(o -> !o.removed()).map(Outcome::seriesId)
                .collect(Collectors.toSet());
        events.wantedStale(WantedStale.manySeries(touched, "fix match of " + had.title(), actor));
        return outcomes;
    }

    /**
     * A series with its new folder: the files of that folder linked to its episodes, those of the folder not known
     * before added, the rest left unlinked; then its {@code series.matchfixed}.
     */
    private Outcome settle(Series now, List<EpisodeFile> folderFiles, String folderWas, String folderOf,
                           String actor) {
        Path folder = Path.of(now.path());
        Set<Integer> used = new HashSet<>();
        Set<String> known = new HashSet<>();
        List<String> notLinked = new ArrayList<>();
        int relinked = 0;
        for (EpisodeFile f : folderFiles) {
            List<Episode> episodes = episodesFor(folder.resolve(f.relativePath()), now);
            List<Integer> ids = episodes.stream().map(Episode::id).toList();
            if (ids.isEmpty() || ids.stream().anyMatch(used::contains)) {
                files.delete(f.id()); // the file stays on the NAS: it is just no episode's of this series
                notLinked.add(f.relativePath());
                continue;
            }
            used.addAll(ids);
            known.add(folder.resolve(f.relativePath()).normalize().toString());
            files.save(new EpisodeFile(f.id(), now.id(), episodes.get(0).seasonNumber(), ids, f.relativePath(),
                    f.size(), f.dateAdded(), f.sceneName(), f.releaseGroup(), f.quality(), f.languages(),
                    f.mediaInfo(), f.originalFilePath(), f.indexerFlags(), f.releaseType(), f.cutoffNotMet(),
                    f.customFormatScore()));
            relinked++;
        }
        List<Path> found = !Files.isDirectory(folder) ? List.of() : EpisodeImporter.videoFiles(folder).stream()
                .filter(p -> !recycleBin.contains(p)).filter(p -> !known.contains(p.normalize().toString())).toList();
        int total = known.size() + found.size();
        int added = addFound(now, folder, found, notLinked, actor);
        Outcome outcome = new Outcome(now.id(), now.title(), now.path(), relinked, added, notLinked, false);
        suspects.seen(now, total, notLinked);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("seriesId", now.id());
        details.put("folder", now.path());
        details.put("folderWas", folderWas);
        details.put("folderOf", folderOf);
        details.put("relinked", relinked);
        details.put("added", added);
        details.put("notLinked", notLinked.size());
        details.put("notLinkedFiles", notLinked.stream().limit(50).toList());
        events.action("series", "matchfixed", now.title(), actor, details);
        LOG.info("Fix match: {} now has {} ({} linked again, {} added, {} not linked)", now.title(), now.path(),
                relinked, added, notLinked.size());
        return outcome;
    }

    /**
     * Adds the files of the folder not linked before, as a rescan adds them but not as found on disk; those that fit
     * none of its episodes join the files not linked.
     *
     * @return how many were added
     */
    private int addFound(Series now, Path folder, List<Path> found, List<String> notLinked, String actor) {
        if (found.isEmpty()) {
            return 0;
        }
        int added = 0;
        for (EpisodeImporter.Outcome o : importer.importInPlace(now, found, EpisodeImporter.Mode.FIX_MATCH, actor)) {
            String relative = folder.relativize(o.path()).toString().replace('\\', '/');
            if (o.imported()) {
                added++;
            } else if (!notLinked.contains(relative)) {
                notLinked.add(relative);
            }
        }
        return added;
    }

    /** The series that left the library for the one added with its folder: its own event. */
    private void told(Series left, Series added, String folder, Outcome outcome, String actor) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("seriesId", left.id());
        details.put("folder", folder);
        details.put("replacedBy", added.title());
        details.put("replacedById", added.id());
        details.put("removed", outcome.removed());
        events.action("series", "matchfixed", left.title(), actor, details);
    }

    /** The episodes of the series a file's name says, or none. */
    private List<Episode> episodesFor(Path file, Series s) {
        ParsedEpisodeInfo info = Parser.parsePath(file.toString());
        if (info == null || info.fullSeason) {
            return List.of();
        }
        return matcher.episodesFor(info, s);
    }

    private static String poster(List<MediaCover> images) {
        return images == null ? null : images.stream().filter(i -> "poster".equals(i.coverType()))
                .map(MediaCover::remoteUrl).findFirst().orElse(null);
    }
}
