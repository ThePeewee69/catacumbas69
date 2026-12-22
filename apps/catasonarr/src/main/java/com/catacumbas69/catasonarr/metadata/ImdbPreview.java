package com.catacumbas69.catasonarr.metadata;

import com.catacumbas69.catarr.imdb.ImdbDatasets;
import com.catacumbas69.catarr.model.ImdbTitle;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catasonarr.formats.NameFormats;
import com.catacumbas69.catasonarr.media.EpisodeImporter;
import com.catacumbas69.catasonarr.media.IgnoredFiles;
import com.catacumbas69.catasonarr.media.RecycleBin;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.parser.ParsedEpisodeInfo;
import com.catacumbas69.catasonarr.service.EpisodeFileService;
import com.catacumbas69.catasonarr.service.EpisodeService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * What numbering a series as IMDb would do, without doing it (orch.md decision 203): each episode as it is (its
 * season, number, title and day) beside IMDb's season, number and title; its file, and whether the file's name fits
 * now and would fit; the episodes only IMDb has; and the files of the folder that fit no episode now, with those that
 * would fit IMDb's numbering.
 */
@Service
public class ImdbPreview {

    private final EpisodeService episodes;
    private final EpisodeFileService files;
    private final ImdbDatasets datasets;
    private final RecycleBin recycleBin;
    private final MetadataService metadata;
    private final IgnoredFiles ignored;
    private final NameFormats formats;

    /**
     * Creates the preview.
     *
     * @param episodes the episodes
     * @param files their files
     * @param datasets IMDb's files
     * @param recycleBin what is in the recycle bin (left out of the folder's files)
     * @param metadata TVmaze, for the way back to its numbering
     * @param ignored the files that are no episodes (orch.md decision 206), left out
     * @param formats the file name formats, which read the files' names (orch.md decision 209)
     */
    public ImdbPreview(EpisodeService episodes, EpisodeFileService files, ImdbDatasets datasets,
                       RecycleBin recycleBin, MetadataService metadata, IgnoredFiles ignored, NameFormats formats) {
        this.formats = formats;
        this.metadata = metadata;
        this.ignored = ignored;
        this.episodes = episodes;
        this.files = files;
        this.datasets = datasets;
        this.recycleBin = recycleBin;
    }

    /**
     * The preview of a series: what numbering it as IMDb would do, or, numbered as IMDb, what going back to TVmaze's
     * numbering would (TVmaze read again).
     *
     * @param s the series
     * @param toImdb {@code true}: as IMDb; {@code false}: back to TVmaze
     * @return {@code rows} (each episode: {@code now}, {@code imdb}, {@code changed}, {@code file}), {@code unlinked}
     *         (the folder's files that fit no episode: {@code path}, {@code season}, {@code episodes},
     *         {@code fitsAfter}) and {@code summary}
     */
    public Map<String, Object> preview(Series s, boolean toImdb) {
        List<Episode> current = episodes.bySeries(s.id(), null).stream()
                .sorted(Comparator.comparingInt(Episode::seasonNumber).thenComparingInt(Episode::episodeNumber))
                .toList();
        List<ImdbTitle> imdb = datasets.episodes(s.imdbId());
        List<EpisodeInfo> base = current.stream().filter(e -> e.tvMazeId() >= 0).map(ImdbPreview::info).toList();
        Map<Integer, EpisodeInfo> renumbered = new HashMap<>();
        List<EpisodeInfo> imdbOnly = new ArrayList<>();
        for (EpisodeInfo e : toImdb ? (imdb.isEmpty() ? base : ImdbMerge.inImdbOrder(base, imdb)) : asTvmaze(s, imdb)) {
            if (e.tvMazeId() < 0 && current.stream().noneMatch(c -> c.tvMazeId() == e.tvMazeId())) {
                imdbOnly.add(e);
            } else {
                renumbered.put(e.tvMazeId(), e);
            }
        }
        Map<Integer, EpisodeFile> fileByEpisode = new HashMap<>();
        List<EpisodeFile> all = files.bySeries(s.id());
        all.forEach(f -> f.episodeIds().forEach(id -> fileByEpisode.put(id, f)));
        List<Map<String, Object>> rows = new ArrayList<>();
        int changed = 0;
        int fitNow = 0;
        int fitImdb = 0;
        for (Episode e : current) {
            EpisodeInfo after = renumbered.get(e.tvMazeId());
            boolean moves = after != null && (after.seasonNumber() != e.seasonNumber()
                    || after.episodeNumber() != e.episodeNumber());
            changed += moves ? 1 : 0;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("episodeId", e.id());
            row.put("now", Map.of("season", e.seasonNumber(), "episode", e.episodeNumber(),
                    "title", e.title() == null ? "" : e.title(), "airDate", e.airDate() == null ? "" : e.airDate()));
            row.put("after", after == null ? null : Map.of("season", after.seasonNumber(), "episode",
                    after.episodeNumber(), "title", after.title() == null ? "" : after.title()));
            row.put("changed", moves);
            EpisodeFile f = fileByEpisode.get(e.id());
            if (f != null) {
                ParsedEpisodeInfo p = formats.parseFile(f.relativePath(), s);
                boolean now = fits(p, e.seasonNumber(), e.episodeNumber());
                boolean then = after != null ? fits(p, after.seasonNumber(), after.episodeNumber()) : now;
                fitNow += now ? 1 : 0;
                fitImdb += then ? 1 : 0;
                row.put("file", Map.of("path", f.relativePath(), "fitsNow", now, "fitsAfter", then));
            }
            rows.add(row);
        }
        for (EpisodeInfo e : imdbOnly) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("episodeId", null);
            row.put("now", null);
            row.put("after", Map.of("season", e.seasonNumber(), "episode", e.episodeNumber(),
                    "title", e.title() == null ? "" : e.title()));
            row.put("changed", true);
            rows.add(row);
        }
        List<Map<String, Object>> unlinked = unlinked(s, all, current, renumbered, imdbOnly);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("imdbEpisodes", imdb.size());
        out.put("numbering", null);
        out.put("rows", rows);
        out.put("unlinked", unlinked);
        out.put("summary", Map.of("episodes", current.size(), "changed", changed, "imdbOnly", imdbOnly.size(),
                "filesFitNow", fitNow, "filesFitAfter", fitImdb, "files", fileByEpisode.values().stream()
                        .map(EpisodeFile::id).distinct().count(),
                "unlinked", unlinked.size(),
                "unlinkedWouldFit", unlinked.stream().filter(u -> Boolean.TRUE.equals(u.get("fitsAfter"))).count()));
        return out;
    }

    /** The folder's video files no episode has, each with the episode its name says and whether IMDb's has it. */
    private List<Map<String, Object>> unlinked(Series s, List<EpisodeFile> known, List<Episode> current,
                                               Map<Integer, EpisodeInfo> renumbered, List<EpisodeInfo> imdbOnly) {
        if (s.path() == null || !Files.isDirectory(Path.of(s.path()))) {
            return List.of();
        }
        Path folder = Path.of(s.path());
        Set<String> linked = new HashSet<>();
        known.forEach(f -> linked.add(folder.resolve(f.relativePath()).normalize().toString()));
        Set<String> nowNumbers = new HashSet<>();
        current.forEach(e -> nowNumbers.add(e.seasonNumber() + "x" + e.episodeNumber()));
        Set<String> imdbNumbers = new HashSet<>();
        renumbered.values().forEach(e -> imdbNumbers.add(e.seasonNumber() + "x" + e.episodeNumber()));
        imdbOnly.forEach(e -> imdbNumbers.add(e.seasonNumber() + "x" + e.episodeNumber()));
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> skip = ignored.of(s.id());
        for (Path p : EpisodeImporter.videoFiles(folder)) {
            if (linked.contains(p.normalize().toString()) || recycleBin.contains(p)
                    || IgnoredFiles.ignored(s, skip, p)) {
                continue;
            }
            String relative = folder.relativize(p).toString();
            ParsedEpisodeInfo parsed = formats.parseFile(relative, s);
            int season = parsed == null ? -1 : parsed.seasonNumber;
            int[] numbers = parsed == null ? new int[0] : parsed.episodeNumbers;
            boolean fitsNow = numbers.length > 0 && Arrays.stream(numbers)
                    .allMatch(n -> nowNumbers.contains(season + "x" + n));
            boolean fitsAfter = numbers.length > 0 && Arrays.stream(numbers)
                    .allMatch(n -> imdbNumbers.contains(season + "x" + n));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("path", relative);
            row.put("season", season);
            row.put("episodes", Arrays.stream(numbers).boxed().toList());
            row.put("fitsNow", fitsNow);
            row.put("fitsAfter", fitsAfter);
            out.add(row);
        }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("path"))));
        return out;
    }

    /** The episodes as TVmaze numbers them, IMDb joined where it agrees (as a refresh numbered as TVmaze would). */
    private List<EpisodeInfo> asTvmaze(Series s, List<ImdbTitle> imdb) {
        SeriesInfo tv = (s.tvMazeId() > 0 ? metadata.byTvMaze(s.tvMazeId(), s.tmdbId()) : metadata.byTvdb(s.tvdbId()))
                .orElseThrow(() -> new BadRequestException("seriesId", "TVmaze has no " + s.title()));
        return ImdbMerge.merge(tv, null, imdb, Map.of(), false).info().episodes();
    }

    private static boolean fits(ParsedEpisodeInfo p, int season, int episode) {
        return p != null && p.seasonNumber == season && Arrays.stream(p.episodeNumbers).anyMatch(n -> n == episode);
    }

    private static EpisodeInfo info(Episode e) {
        return new EpisodeInfo(e.tvMazeId(), e.seasonNumber(), e.episodeNumber(), e.absoluteEpisodeNumber(),
                e.title(), e.overview(), e.airDate(), e.airDateUtc(), e.runtime(), List.of());
    }
}
