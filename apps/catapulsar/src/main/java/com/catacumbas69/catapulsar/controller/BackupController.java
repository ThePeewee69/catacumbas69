package com.catacumbas69.catapulsar.controller;

import com.catacumbas69.catapulsar.service.BackupProgress;
import com.catacumbas69.catapulsar.service.BackupRuns;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The backups of meloes (orch.md decision 170), in the Backups view: the runs, and Backup now. Each run that ends,
 * each one the retention removes and each Backup now is recorded for the audit.
 */
@Tag(name = "Backups")
@RestController
@RequestMapping("/api/v1/backups")
public class BackupController {

    private final BackupRuns backups;
    private final BackupProgress progress;

    /**
     * Creates the controller.
     *
     * @param backups the backups
     * @param progress what the backup is doing now
     */
    public BackupController(BackupRuns backups, BackupProgress progress) {
        this.backups = backups;
        this.progress = progress;
    }

    /**
     * The runs, newest first, and whether the NAS folder is here.
     *
     * @return {@code available} and {@code runs}
     */
    @Operation(summary = "The backups of meloes")
    @GetMapping
    public BackupRuns.Listing list() {
        return backups.list();
    }

    /**
     * What the backup is doing now, with a percentage (decision 172): the run and each of its parts, the Job that
     * starts, or nothing, with the newest run as it ended.
     *
     * @return the progress
     */
    @Operation(summary = "What the backup of meloes is doing now")
    @GetMapping("/progress")
    public BackupProgress.Progress progress() {
        return progress.now();
    }

    /**
     * Makes a backup now, from the CronJob; 409 while one runs.
     *
     * @param request the request, for the audit
     * @return {@code job}: the Job's name
     */
    @Operation(summary = "Back up meloes now")
    @PostMapping("/run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> run(HttpServletRequest request) {
        return Map.of("job", backups.requestNow(RequestActor.of(request)));
    }
}
