package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.media.RenameService;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.SeriesService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * What a rename would do (orch.md decision 147): Sonarr's {@code GET /api/v3/rename} (the files of a series or a
 * season whose name the naming would change) and Catasonarr's own {@code GET /api/v1/rename}, which adds the name
 * the series would go by and its folder, for one series, several, or every one with something to rename. The rename
 * itself is a command: Sonarr's {@code RenameFiles} and {@code RenameSeries}, and Catasonarr's own {@code Rename}.
 */
@Tag(name = "Rename")
@RestController
public class RenameController {

    private final RenameService rename;
    private final SeriesService series;

    /**
     * Creates the controller.
     *
     * @param rename the previews
     * @param series every series, for the whole library
     */
    public RenameController(RenameService rename, SeriesService series) {
        this.rename = rename;
        this.series = series;
    }

    /**
     * Sonarr's preview: the files whose name changes.
     *
     * @param seriesId the series
     * @param seasonNumber only this season, or none
     * @return the files, with their path now and after
     */
    @Operation(summary = "The files a rename would change (Sonarr's)")
    @GetMapping("/api/v3/rename")
    public List<RenameService.FileMove> files(@RequestParam int seriesId,
                                              @RequestParam(required = false) Integer seasonNumber) {
        return rename.preview(seriesId, seasonNumber, null).files();
    }

    /**
     * What folder formats would make, without saving them (decision 175): examples, the changes and the clashes.
     *
     * @param seriesFolderFormat the series folder format, or none for the one saved
     * @param seasonFolderFormat the season folder format, or none for the one saved
     * @param specialsFolderFormat the specials folder format, or none for the one saved
     * @return the preview
     */
    @Operation(summary = "What folder formats would make, without saving them (Catasonarr's own)")
    @GetMapping("/api/v1/rename/folders")
    public RenameService.FolderPreview folders(@RequestParam(required = false) String seriesFolderFormat,
                                               @RequestParam(required = false) String seasonFolderFormat,
                                               @RequestParam(required = false) String specialsFolderFormat) {
        return rename.folders(seriesFolderFormat, seasonFolderFormat, specialsFolderFormat);
    }

    /**
     * Catasonarr's preview: for each series, the name it would go by, its folder and its files.
     *
     * @param seriesIds the series; none with {@code all}
     * @param all every series with something to rename (after the naming changed)
     * @param seasonNumber only this season (one series), or none
     * @param titleChoice the name to go by ({@code original}, {@code portuguese}, {@code english}, {@code tvmaze}),
     *                    or none for the one each goes by
     * @param keepNames only where the files go: their season folders, names kept (decision 177)
     * @return the previews
     */
    @Operation(summary = "What a rename would do: names, folders and files (Catasonarr's own)")
    @GetMapping("/api/v1/rename")
    public List<RenameService.Preview> preview(@RequestParam(required = false) List<Integer> seriesIds,
                                               @RequestParam(defaultValue = "false") boolean all,
                                               @RequestParam(required = false) Integer seasonNumber,
                                               @RequestParam(required = false) String titleChoice,
                                               @RequestParam(defaultValue = "false") boolean keepNames) {
        List<RenameService.Preview> previews = new ArrayList<>();
        if (all) {
            for (Series s : series.all()) {
                RenameService.Preview p = rename.preview(s.id(), null, titleChoice, keepNames);
                if (p.folder() != null || !p.files().isEmpty()) {
                    previews.add(p);
                }
            }
            return previews;
        }
        for (int id : seriesIds == null ? List.<Integer>of() : seriesIds) {
            previews.add(rename.preview(id, seriesIds.size() == 1 ? seasonNumber : null, titleChoice, keepNames));
        }
        return previews;
    }
}
