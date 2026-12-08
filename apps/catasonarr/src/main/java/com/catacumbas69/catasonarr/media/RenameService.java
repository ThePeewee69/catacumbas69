package com.catacumbas69.catasonarr.media;

import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.NamingConfig;
import com.catacumbas69.catasonarr.model.QualityDefinition;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.model.SeriesTitles;
import com.catacumbas69.catasonarr.parser.ParserText;
import com.catacumbas69.catasonarr.quality.QualityModel;
import com.catacumbas69.catasonarr.service.BadRequestException;
import com.catacumbas69.catasonarr.service.CatasonarrEvents;
import com.catacumbas69.catasonarr.service.EpisodeFileNames;
import com.catacumbas69.catasonarr.service.EpisodeFileService;
import com.catacumbas69.catasonarr.service.Flow;
import com.catacumbas69.catasonarr.service.FolderNames;
import com.catacumbas69.catasonarr.service.NamingService;
import com.catacumbas69.catasonarr.service.QualityService;
import com.catacumbas69.catasonarr.service.SeriesNames;
import com.catacumbas69.catasonarr.service.SeriesService;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Renames a series' files and its folder (orch.md decision 147), as Sonarr's {@code RenameFiles} and the move of a
 * series' folder, only when asked: never by itself, also not after the naming changes. A preview first shows, for a
 * series (or a season), the name it would go by, its folder and every file whose name the naming would change; then
 * the files chosen are renamed, with their extras (subtitles, .nfo: the files named as the video, Bazarr's
 * included), and the folder moved on the NAS. The release's name and the name in the download are kept
 * ({@code sceneName}, {@code originalFilePath}). Each rename is a flow (rule EVT-9): {@code rename.started},
 * {@code series.folderMoved}, {@code episodefile.renamed} for each file, {@code rename.finished}; Plex is told.
 */
@Service
public class RenameService {

    private static final Logger LOG = LoggerFactory.getLogger(RenameService.class);

    /**
     * What a rename would do to one series.
     *
     * @param seriesId the series
     * @param title the name it would go by
     * @param titleChoice the choice that gives it
     * @param titles every name known, or {@code null} until read
     * @param warnings what the page should say (a name not known, renaming off)
     * @param folder the folder, now and after ({@code null} when it stays)
     * @param files the files whose name changes
     */
    public record Preview(int seriesId, String title, String titleChoice, SeriesTitles titles, List<String> warnings,
                          Move folder, List<FileMove> files) {
    }

    /**
     * A folder's move.
     *
     * @param existingPath where it is
     * @param newPath where it goes
     */
    public record Move(String existingPath, String newPath) {
    }

    /**
     * A file's new name, as Sonarr's {@code RenameEpisodeResource}: paths in the series' folder.
     *
     * @param seriesId the series
     * @param seasonNumber its season
     * @param episodeNumbers its episodes
     * @param episodeFileId the file
     * @param existingPath its path now
     * @param newPath its path after
     */
    public record FileMove(int seriesId, int seasonNumber, List<Integer> episodeNumbers, int episodeFileId,
                           String existingPath, String newPath) {
    }

    private final SeriesService series;
    private final Library library;
    private final EpisodeFileService files;
    private final NamingService naming;
    private final QualityService qualities;
    private final CustomFormatCalculator formats;
    private final PlexNotifier plex;
    private final CatasonarrEvents events;

    /**
     * Creates the service.
     *
     * @param series the series
     * @param library the episodes
     * @param files the episode files
     * @param naming the naming
     * @param qualities the quality definitions' titles
     * @param formats the files' custom formats, for the names that show them
     * @param plex told after a rename
     * @param events events
     */
    @SuppressWarnings("checkstyle:parameternumber")
    public RenameService(SeriesService series, Library library, EpisodeFileService files, NamingService naming,
                         QualityService qualities, CustomFormatCalculator formats, PlexNotifier plex,
                         CatasonarrEvents events) {
        this.series = series;
        this.library = library;
        this.files = files;
        this.naming = naming;
        this.qualities = qualities;
        this.formats = formats;
        this.plex = plex;
        this.events = events;
    }

    /**
     * What a rename would do, nothing changed.
     *
     * @param seriesId the series
     * @param seasonNumber only this season's files (and not the folder), or {@code null}
     * @param titleChoice the name to go by, or {@code null} for the one it goes by
     * @return the preview
     */
    public Preview preview(int seriesId, Integer seasonNumber, String titleChoice) {
        Series s = series.get(seriesId);
        String choice = choice(s, titleChoice);
        String title = SeriesNames.title(s.titles(), choice, s.title());
        NamingConfig names = naming.get();
        FolderNames.Names seriesNames = names(s, title);
        Move folder = null;
        if (seasonNumber == null && s.path() != null) {
            Path now = Path.of(s.path());
            Path after = now.resolveSibling(FolderNames.seriesFolder(names, seriesNames));
            if (!after.equals(now)) {
                folder = new Move(now.toString(), after.toString());
            }
        }
        List<FileMove> moves = new ArrayList<>();
        if (names.renameEpisodes()) {
            for (EpisodeFile f : files.bySeries(seriesId)) {
                if (seasonNumber != null && f.seasonNumber() != seasonNumber) {
                    continue;
                }
                List<Episode> episodes = library.episodes(f.episodeIds()).stream()
                        .sorted(Comparator.comparingInt(Episode::seasonNumber)
                                .thenComparingInt(Episode::episodeNumber)).toList();
                String wanted = relativePath(s, names, seriesNames, f, episodes);
                if (!wanted.equals(f.relativePath())) {
                    moves.add(new FileMove(seriesId, f.seasonNumber(), episodes.stream()
                            .map(Episode::episodeNumber).toList(), f.id(), f.relativePath(), wanted));
                }
            }
        }
        moves.sort(Comparator.comparing(FileMove::existingPath));
        return new Preview(seriesId, title, choice, s.titles(), warnings(s, choice, names), folder, moves);
    }

    /**
     * Renames: the name chosen kept on the series, the folder moved, the files chosen renamed with their extras.
     *
     * @param seriesId the series
     * @param titleChoice the name to go by, or {@code null} to keep it
     * @param moveFolder move the folder to its new name
     * @param fileIds the files to rename, or {@code null} for every one whose name changes
     * @param actor who asked
     * @return what was done, e.g. "Renamed 12 files and the folder"
     */
    public String rename(int seriesId, String titleChoice, boolean moveFolder, Collection<Integer> fileIds,
                         String actor) {
        return Flow.with(Flow.newId(), () -> renameInFlow(seriesId, titleChoice, moveFolder, fileIds, actor));
    }

    private String renameInFlow(int seriesId, String titleChoice, boolean moveFolder, Collection<Integer> fileIds,
                                String actor) {
        Series before = series.get(seriesId);
        Preview preview = preview(seriesId, null, titleChoice);
        Map<String, Object> asked = new LinkedHashMap<>();
        asked.put("seriesId", seriesId);
        asked.put("titleChoice", preview.titleChoice());
        asked.put("moveFolder", moveFolder && preview.folder() != null);
        asked.put("files", fileIds == null ? preview.files().size() : fileIds.size());
        events.action("rename", "started", before.title(), actor, asked);
        Path folder = Path.of(before.path());
        boolean moved = false;
        int renamed = 0;
        int failed = 0;
        try {
            if (moveFolder && preview.folder() != null) {
                Path target = Path.of(preview.folder().newPath());
                moveFolder(folder, target);
                folder = target;
                moved = true;
            }
            boolean newName = !preview.titleChoice().equals(SeriesNames.choice(before));
            Series after = moved || newName ? keep(before, preview.titleChoice(), folder.toString()) : before;
            if (moved) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("seriesId", seriesId);
                details.put("from", preview.folder().existingPath());
                details.put("to", preview.folder().newPath());
                events.action("series", "folderMoved", after.title(), actor, details);
            }
            for (FileMove m : preview.files()) {
                if (fileIds != null && !fileIds.contains(m.episodeFileId())) {
                    continue;
                }
                try {
                    renameFile(after, folder, m, actor);
                    renamed++;
                } catch (IOException | RuntimeException e) {
                    failed++;
                    LOG.warn("Unable to rename {} to {}: {}", m.existingPath(), m.newPath(), e.getMessage());
                }
            }
            if (moved) {
                plex.pathsUpdated(after, after.title(), List.of(before.path(), after.path()));
            } else if (renamed > 0) {
                plex.seriesUpdated(after, after.title());
            }
            String done = String.format("Renamed %d file%s%s%s", renamed, renamed == 1 ? "" : "s",
                    moved ? " and the folder" : "", failed > 0 ? "; " + failed + " failed (see the log)" : "");
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("seriesId", seriesId);
            details.put("renamed", renamed);
            details.put("failed", failed);
            details.put("folderMoved", moved);
            details.put("outcome", failed > 0 ? "partly" : "completed");
            events.action("rename", "finished", after.title(), actor, details);
            return done;
        } catch (IOException e) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("seriesId", seriesId);
            details.put("outcome", "failed");
            details.put("message", String.valueOf(e.getMessage()));
            events.action("rename", "finished", before.title(), actor, details);
            throw new BadRequestException("path", "The folder was not moved: " + e.getMessage());
        }
    }

    /** Moves the folder; refuses when the new one exists already (two series would share it). */
    private static void moveFolder(Path from, Path to) throws IOException {
        if (Files.exists(to)) {
            throw new IOException(to + " exists already");
        }
        if (Files.isDirectory(from)) {
            Files.createDirectories(to.getParent());
            Files.move(from, to);
        }
    }

    /** The name chosen and the new path, kept on the series (the folder moved back if that fails). */
    private Series keep(Series before, String choice, String path) throws IOException {
        try {
            return series.update(before.id(), new SeriesService.Change(before.qualityProfileId(), path,
                    before.seasonFolder(), before.monitored(), before.monitorNewItems(), before.seriesType(),
                    before.useSceneNumbering(), before.tags(), null, choice, null), CatasonarrEvents.SELF);
        } catch (RuntimeException e) {
            if (!path.equals(before.path()) && Files.isDirectory(Path.of(path))) {
                Files.move(Path.of(path), Path.of(before.path()));
            }
            throw e;
        }
    }

    /** Renames one file and its extras, and keeps its new path; old folders left empty are removed. */
    private void renameFile(Series s, Path folder, FileMove m, String actor) throws IOException {
        Path from = folder.resolve(m.existingPath()).normalize();
        Path to = folder.resolve(m.newPath()).normalize();
        if (!to.startsWith(folder) || !from.startsWith(folder)) {
            throw new IOException("A name leaves the series' folder: " + m.newPath());
        }
        if (!Files.isRegularFile(from)) {
            throw new IOException("Not on the NAS: " + from);
        }
        if (Files.exists(to) && !Files.isSameFile(from, to)) {
            throw new IOException(to + " exists already");
        }
        Files.createDirectories(to.getParent());
        String oldBase = ParserText.nameWithoutExtension(from.getFileName().toString());
        String newBase = ParserText.nameWithoutExtension(to.getFileName().toString());
        List<Path> extras = extras(from, oldBase);
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to);
        }
        List<String> extrasMoved = new ArrayList<>();
        for (Path extra : extras) {
            String rest = extra.getFileName().toString().substring(oldBase.length());
            Path target = to.resolveSibling(newBase + rest);
            if (!Files.exists(target)) {
                Files.move(extra, target);
                extrasMoved.add(folder.relativize(target).toString().replace('\\', '/'));
            }
        }
        EpisodeFile f = files.get(m.episodeFileId());
        files.save(new EpisodeFile(f.id(), f.seriesId(), f.seasonNumber(), f.episodeIds(), m.newPath(), f.size(),
                f.dateAdded(), f.sceneName(), f.releaseGroup(), f.quality(), f.languages(), f.mediaInfo(),
                f.originalFilePath(), f.indexerFlags(), f.releaseType(), f.cutoffNotMet(), f.customFormatScore()));
        removeIfEmpty(from.getParent(), folder);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("seriesId", s.id());
        details.put("episodeFileId", f.id());
        details.put("from", m.existingPath());
        details.put("to", m.newPath());
        details.put("extras", extrasMoved);
        details.put("release", f.sceneName());
        events.action("episodefile", "renamed", Flow.subject(s.title(), library.episodes(f.episodeIds())), actor,
                details);
    }

    /** The files named as the video, with something after: {@code name.en.srt}, {@code name.nfo}. */
    private static List<Path> extras(Path video, String base) throws IOException {
        Path folder = video.getParent();
        if (folder == null || !Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> siblings = Files.list(folder)) {
            return siblings.filter(Files::isRegularFile).filter(p -> !p.equals(video))
                    .filter(p -> p.getFileName().toString().startsWith(base + ".")).toList();
        }
    }

    private static void removeIfEmpty(Path dir, Path seriesFolder) throws IOException {
        if (dir == null || dir.equals(seriesFolder) || !dir.startsWith(seriesFolder) || !Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> left = Files.list(dir)) {
            if (left.findAny().isEmpty()) {
                Files.delete(dir);
            }
        }
    }

    /** A file's path in the series' folder as the naming makes it now: its season's folder and its name. */
    private String relativePath(Series s, NamingConfig names, FolderNames.Names seriesNames, EpisodeFile f,
                                List<Episode> episodes) {
        String extension = ParserText.extension(ParserText.fileName(f.relativePath()));
        String name = EpisodeFileNames.fileName(names, new EpisodeFileNames.Input(seriesNames, s.seriesType(),
                episodes, f, qualityTitle(f.quality()), formats.forFile(f, s)), extension);
        return (s.seasonFolder() ? FolderNames.seasonFolder(names, seriesNames, f.seasonNumber()) + "/" : "") + name;
    }

    private String qualityTitle(QualityModel quality) {
        if (quality == null || quality.quality == null) {
            return "";
        }
        return qualities.definitions().stream().filter(d -> d.quality() == quality.quality.id())
                .map(QualityDefinition::title).findFirst().orElse(quality.quality.name());
    }

    private static FolderNames.Names names(Series s, String title) {
        return new FolderNames.Names(title, s.year(), s.tvdbId(), s.tvMazeId(), s.tmdbId(), s.imdbId());
    }

    private static String choice(Series s, String asked) {
        if (asked == null || asked.isBlank()) {
            return SeriesNames.choice(s);
        }
        if (!SeriesNames.CHOICES.contains(asked)) {
            throw new BadRequestException("titleChoice", "Must be original, portuguese, english or tvmaze");
        }
        return asked;
    }

    /** What the page should say: a name not known (TVmaze's is used), the names not read yet, renaming off. */
    private static List<String> warnings(Series s, String choice, NamingConfig names) {
        List<String> warnings = new ArrayList<>();
        if (s.titles() == null) {
            warnings.add("Its names have not been read yet: Refresh the series to read them (TMDB, TVmaze).");
        } else if (SeriesNames.named(s.titles(), choice) == null) {
            String which = Map.of(SeriesNames.ORIGINAL, "original", SeriesNames.PORTUGUESE, "pt-PT",
                    SeriesNames.ENGLISH, "English").getOrDefault(choice, choice);
            warnings.add("No " + which + " name is known (TMDB, TVmaze): TVmaze's is used.");
        }
        if (!names.renameEpisodes()) {
            warnings.add("Renaming episodes is off in Settings → Media management: only the folder can be renamed.");
        }
        return warnings;
    }

}
