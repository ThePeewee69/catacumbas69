package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catasonarr.service.CatasonarrBackups;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Catasonarr's backups (orch.md decision 171), in System → Backups: the list, Backup now, a backup downloaded, and
 * a backup loaded from the folder or from a file, merged or forced. {@code POST /api/v1/backups} also takes the API
 * key, for the backup of meloes (decision 170). Every backup, load and download is audited.
 */
@Tag(name = "Backups (Catasonarr)")
@RestController
public class BackupController {

    private final CatasonarrBackups backups;
    private final CatarrEvents events;

    /**
     * Why a backup is made.
     *
     * @param reason e.g. {@code by hand}; {@code by hand} when empty
     */
    public record BackupRequest(String reason) {
    }

    /**
     * Creates the controller.
     *
     * @param backups the backups
     * @param events the events, for the downloads' audit
     */
    public BackupController(CatasonarrBackups backups, CatarrEvents events) {
        this.backups = backups;
        this.events = events;
    }

    /**
     * The backups, newest first, whether the folder is here, the one being made with how far it is (decision 172), and
     * the one being loaded with how far it is (decision 174).
     *
     * @return {@code available}, {@code backups}, {@code making} and {@code loading} ({@code null} when none is)
     */
    @Operation(summary = "Catasonarr's backups")
    @GetMapping("/api/v1/backups")
    public Map<String, Object> list() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", backups.available());
        out.put("backups", backups.list());
        out.put("making", backups.making());
        out.put("loading", backups.loadingNow());
        return out;
    }

    /**
     * Makes a backup now; after the one being made, if one is. The page reads how far it is from the list.
     *
     * @param body {@code reason}, optional
     * @param principal who asked
     * @param request the request
     * @return the backup ({@code 201})
     */
    @Operation(summary = "Back up Catasonarr now")
    @PostMapping("/api/v1/backups")
    @ResponseStatus(HttpStatus.CREATED)
    public CatasonarrBackups.Backup create(@RequestBody(required = false) BackupRequest body, Principal principal,
                                           HttpServletRequest request) {
        String reason = body == null || body.reason() == null || body.reason().isBlank() ? "by hand" : body.reason();
        return backups.create(reason, "manual", RequestActor.of(principal, request));
    }

    /**
     * A backup as a file, with every secret it holds (Hugo's choice): audited.
     *
     * @param name the backup
     * @param principal who asked
     * @param request the request
     * @return the file
     */
    @Operation(summary = "Download a backup (it holds the passwords, API keys and Plex's token)")
    @GetMapping("/api/v1/backups/{name}/download")
    public ResponseEntity<Resource> download(@PathVariable String name, Principal principal,
                                             HttpServletRequest request) {
        Path file = backups.file(name);
        events.action("backup", "downloaded", name, RequestActor.of(principal, request), Map.of());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build()
                        .toString())
                .body(new FileSystemResource(file));
    }

    /**
     * Loads a backup of the folder: merged, or forced to be exactly it.
     *
     * @param name the backup
     * @param force exactly as the backup, deleting what it does not have
     * @param principal who asked
     * @param request the request
     * @return what it did
     */
    @Operation(summary = "Load a backup of the folder")
    @PostMapping("/api/v1/backups/{name}/load")
    public CatasonarrBackups.Outcome load(@PathVariable String name,
                                          @RequestParam(defaultValue = "false") boolean force, Principal principal,
                                          HttpServletRequest request) {
        return backups.load(name, force, RequestActor.of(principal, request));
    }

    /**
     * Loads a backup from a file of the computer: merged, or forced.
     *
     * @param file the file, as downloaded
     * @param force exactly as the backup, deleting what it does not have
     * @param principal who asked
     * @param request the request
     * @return what it did
     */
    @Operation(summary = "Load a backup from a file")
    @PostMapping(path = "/api/v1/backups/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public CatasonarrBackups.Outcome upload(@RequestPart("file") MultipartFile file,
                                            @RequestParam(defaultValue = "false") boolean force, Principal principal,
                                            HttpServletRequest request) {
        String source = file.getOriginalFilename() == null ? "a file" : "the file " + file.getOriginalFilename();
        try (InputStream in = file.getInputStream()) {
            return backups.load(in, source, force, RequestActor.of(principal, request));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
