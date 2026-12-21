package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catasonarr.media.EpisodeImporter;
import com.catacumbas69.catasonarr.media.IgnoredFiles;
import com.catacumbas69.catasonarr.media.ManualFiles;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.SeriesService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Import files… (orch.md decision 206): a series' files no episode has, imported by hand with their episodes, or
 * ignored when they are no episodes.
 */
@Tag(name = "Import files (Catasonarr's own)")
@RestController
@RequestMapping("/api/v1/series/{id}/files")
public class ManualFilesController {

    private final SeriesService series;
    private final ManualFiles manual;
    private final IgnoredFiles ignored;

    /**
     * What Import files… asks for.
     *
     * @param files each file (its path in the folder) and its episodes
     * @param rename whether to rename them to the series' format once imported
     */
    public record ImportRequest(List<EpisodeImporter.Choice> files, boolean rename) {
    }

    /**
     * Creates the controller.
     *
     * @param series the series
     * @param manual Import files…
     * @param ignored the files ignored
     */
    public ManualFilesController(SeriesService series, ManualFiles manual, IgnoredFiles ignored) {
        this.series = series;
        this.manual = manual;
        this.ignored = ignored;
    }

    /**
     * The folder's files no episode has, each with a guess of its episodes, and those ignored.
     *
     * @param id the series
     * @return {@code files} and {@code ignored}
     */
    @Operation(summary = "A series' files no episode has")
    @GetMapping("/unrecognised")
    public Map<String, Object> unrecognised(@PathVariable int id) {
        return manual.list(series.get(id));
    }

    /**
     * Imports the files chosen with their episodes, where they are, in the background; renamed if asked.
     *
     * @param id the series
     * @param body {@code files} ({@code file}, {@code episodeIds}) and {@code rename}
     * @param principal who
     * @param request the request
     * @return how many files
     */
    @Operation(summary = "Import a series' files with the episodes chosen, in the background")
    @PostMapping("/import")
    public ResponseEntity<Map<String, Object>> importFiles(@PathVariable int id, @RequestBody ImportRequest body,
                                                           Principal principal, HttpServletRequest request) {
        List<EpisodeImporter.Choice> files = body.files() == null ? List.of() : body.files().stream()
                .filter(c -> c.episodeIds() != null && !c.episodeIds().isEmpty()).toList();
        if (files.isEmpty()) {
            throw new BadRequestException("files", "Choose at least one file and its episode");
        }
        manual.start(series.get(id), files, body.rename(), RequestActor.of(principal, request));
        return ResponseEntity.accepted().body(Map.of("files", files.size()));
    }

    /**
     * Sets the series' files ignored (no episodes: a rescan leaves them, the Library check does not count them).
     * Audited.
     *
     * @param id the series
     * @param body {@code files}: their paths in the folder
     * @param principal who
     * @param request the request
     * @return the files no episode has, and those ignored
     */
    @Operation(summary = "Set a series' files ignored")
    @PutMapping("/ignored")
    public Map<String, Object> ignore(@PathVariable int id, @RequestBody Map<String, List<String>> body,
                                      Principal principal, HttpServletRequest request) {
        Series s = series.get(id);
        ignored.set(s, body.getOrDefault("files", List.of()), RequestActor.of(principal, request));
        return manual.list(s);
    }
}
