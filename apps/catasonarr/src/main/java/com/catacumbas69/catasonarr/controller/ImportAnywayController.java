package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catasonarr.download.TrackedDownloadService;
import com.catacumbas69.catasonarr.media.EpisodeImporter;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Import anyway (orch.md decision 193): the files of a download the import blocked, and importing those chosen
 * whatever they were rejected for, with the episodes chosen by hand when it could not tell them.
 */
@Tag(name = "Import anyway (Catasonarr)")
@RestController
public class ImportAnywayController {

    private final TrackedDownloadService downloads;

    /**
     * Creates the controller.
     *
     * @param downloads the followed downloads
     */
    public ImportAnywayController(TrackedDownloadService downloads) {
        this.downloads = downloads;
    }

    /**
     * The files of a finished download, as an import sees them.
     *
     * @param downloadId the download's hash
     * @return each video file, with its episodes, quality and rejection
     */
    @Operation(summary = "The files of a blocked download")
    @GetMapping("/api/v1/queue/import/{downloadId}")
    public List<EpisodeImporter.Candidate> files(@PathVariable String downloadId) {
        return downloads.importCandidates(downloadId);
    }

    /**
     * Starts importing the files chosen, whatever they were rejected for, in the background: {@code 202} at once, as
     * moving them can take minutes; an existing file goes to the recycle bin, as for an upgrade. The queue shows how
     * it went. Audited ({@code download.importStarted} with {@code anyway}, {@code episodefile.imported} with
     * {@code importedAnyway}).
     *
     * @param downloadId the download's hash
     * @param body {@code {"files": [{"file": "...", "episodeIds": [...]}]}}
     * @param principal who
     * @param request the request
     * @return {@code {"files": n}}, the number of files being imported
     */
    @Operation(summary = "Import chosen files anyway, in the background")
    @PostMapping("/api/v1/queue/import/{downloadId}")
    public ResponseEntity<Map<String, Object>> importAnyway(@PathVariable String downloadId,
                                                            @RequestBody Map<String, List<EpisodeImporter.Choice>> body,
                                                            Principal principal, HttpServletRequest request) {
        List<EpisodeImporter.Choice> files = body.getOrDefault("files", List.of());
        if (files.isEmpty()) {
            throw new BadRequestException("files", "Choose at least one file");
        }
        downloads.startImportAnyway(downloadId, files, RequestActor.of(principal, request));
        return ResponseEntity.accepted().body(Map.of("files", files.size()));
    }
}
