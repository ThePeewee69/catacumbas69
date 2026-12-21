package com.catacumbas69.catasonarr.media;

import com.catacumbas69.catarr.service.Flow;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.decision.ReleaseMatcher;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.parser.ParsedEpisodeInfo;
import com.catacumbas69.catasonarr.parser.Parser;
import com.catacumbas69.catasonarr.service.EpisodeFileService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Import files… (orch.md decision 206): the files of a series' folder no episode has, each with a guess of its
 * episodes (its name read, the "101" in a season folder, the episode's title in it), to import by hand where they are
 * with the episodes chosen, renamed to the series' format if asked; and the files ignored, which are no episodes.
 */
@Service
public class ManualFiles {

    private static final Logger LOG = LoggerFactory.getLogger(ManualFiles.class);

    private final EpisodeFileService files;
    private final Library library;
    private final ReleaseMatcher matcher;
    private final RecycleBin recycleBin;
    private final IgnoredFiles ignored;
    private final EpisodeImporter importer;
    private final RenameService rename;

    /**
     * Creates the service.
     *
     * @param files the episodes' files
     * @param library the library
     * @param matcher a name's episodes
     * @param recycleBin the recycle bin (its files are left out)
     * @param ignored the files ignored
     * @param importer the import
     * @param rename the rename, when asked
     */
    public ManualFiles(EpisodeFileService files, Library library, ReleaseMatcher matcher, RecycleBin recycleBin,
                       IgnoredFiles ignored, EpisodeImporter importer, RenameService rename) {
        this.files = files;
        this.library = library;
        this.matcher = matcher;
        this.recycleBin = recycleBin;
        this.ignored = ignored;
        this.importer = importer;
        this.rename = rename;
    }

    /**
     * The folder's video files no episode has, with a guess, and those ignored.
     *
     * @param s the series
     * @return {@code files} (each {@code file}, {@code size}, {@code episodeIds}, {@code episodes}, {@code how}) and
     *         {@code ignored} (their paths)
     */
    public Map<String, Object> list(Series s) {
        List<Map<String, Object>> found = new ArrayList<>();
        Set<String> skip = ignored.of(s.id());
        List<String> ignoredHere = new ArrayList<>();
        Path folder = Path.of(s.path());
        if (Files.isDirectory(folder)) {
            Set<String> known = new HashSet<>();
            files.bySeries(s.id()).forEach(f -> known.add(folder.resolve(f.relativePath()).normalize().toString()));
            for (Path p : EpisodeImporter.videoFiles(folder)) {
                String file = IgnoredFiles.relative(s, p);
                if (known.contains(p.normalize().toString()) || recycleBin.contains(p)) {
                    continue;
                }
                if (skip.contains(file)) {
                    ignoredHere.add(file);
                    continue;
                }
                found.add(row(s, p, file));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("files", found);
        out.put("ignored", ignoredHere);
        return out;
    }

    /**
     * Imports the files chosen with their episodes, in the background (a file's quality is read with ffprobe), and
     * renames them to the series' format when asked. The import is audited as any; the rename too.
     *
     * @param s the series
     * @param choices each file and its episodes
     * @param renameAfter whether to rename them once imported
     * @param actor who chose
     */
    public void start(Series s, List<EpisodeImporter.Choice> choices, boolean renameAfter, String actor) {
        Thread.ofVirtual().name("catasonarr-import-files").start(() -> {
            try {
                List<EpisodeImporter.Outcome> out = Flow.with(Flow.newId(),
                        () -> importer.importInFolderChosen(s, choices, actor));
                if (renameAfter) {
                    renameImported(s, out, actor);
                }
            } catch (RuntimeException e) {
                LOG.warn("Files of {} not imported: {}", s.title(), e.getMessage());
            }
        });
    }

    private void renameImported(Series s, List<EpisodeImporter.Outcome> out, String actor) {
        Path folder = Path.of(s.path());
        Set<String> imported = new HashSet<>();
        out.stream().filter(EpisodeImporter.Outcome::imported).forEach(o -> imported.add(o.path().normalize()
                .toString()));
        List<Integer> ids = files.bySeries(s.id()).stream()
                .filter(f -> imported.contains(folder.resolve(f.relativePath()).normalize().toString()))
                .map(EpisodeFile::id).toList();
        if (!ids.isEmpty()) {
            rename.rename(s.id(), null, false, ids, actor);
        }
    }

    private Map<String, Object> row(Series s, Path p, String file) {
        ParsedEpisodeInfo parsed = Parser.parsePath(p.toString());
        List<Episode> episodes = parsed == null || parsed.fullSeason ? List.of() : matcher.episodesFor(parsed, s);
        String how = episodes.isEmpty() ? null : "name";
        if (episodes.isEmpty()) {
            var byName = NameFallback.match(library, s, p);
            episodes = byName.map(NameFallback.Match::episodes).orElse(List.of());
            how = byName.map(NameFallback.Match::how).orElse(null);
        }
        long size;
        try {
            size = Files.size(p);
        } catch (IOException e) {
            size = 0;
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("file", file);
        row.put("size", size);
        row.put("episodeIds", episodes.stream().map(Episode::id).toList());
        row.put("episodes", EpisodeImporter.labels(episodes));
        row.put("how", how);
        return row;
    }
}
