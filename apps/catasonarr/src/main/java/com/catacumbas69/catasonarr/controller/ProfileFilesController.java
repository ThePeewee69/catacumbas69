package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catarr.model.ProfileLimits;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.QualityService;
import com.catacumbas69.catarr.service.RecyclarrMarks;
import com.catacumbas69.catarr.service.TrashGuides;
import com.catacumbas69.catasonarr.service.CatasonarrFile;
import com.catacumbas69.catasonarr.service.RecyclarrFile;
import com.catacumbas69.catasonarr.service.RepoFiles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Catasonarr's own API for the profile files and the cap on each episode (orch.md decision 152): recyclarr.yml and
 * catasonarr.yml exported and imported, custom formats matched with the TRaSH Guides.
 */
@Tag(name = "Profile files, TRaSH Guides and the cap on each episode (Catasonarr's own)")
@RestController
public class ProfileFilesController {

    private static final MediaType YAML = new MediaType("application", "yaml", StandardCharsets.UTF_8);

    private final RecyclarrFile recyclarr;
    private final CatasonarrFile catasonarr;
    private final TrashGuides trash;
    private final QualityService quality;
    private final RepoFiles repo;
    private final RecyclarrMarks marks;

    /**
     * Creates the controller.
     *
     * @param recyclarr recyclarr.yml
     * @param catasonarr catasonarr.yml
     * @param trash the TRaSH Guides
     * @param quality the profiles
     * @param repo the repository's files, as mounted
     * @param marks what is Recyclarr's
     */
    public ProfileFilesController(RecyclarrFile recyclarr, CatasonarrFile catasonarr, TrashGuides trash,
                                  QualityService quality, RepoFiles repo, RecyclarrMarks marks) {
        this.recyclarr = recyclarr;
        this.catasonarr = catasonarr;
        this.trash = trash;
        this.quality = quality;
        this.repo = repo;
        this.marks = marks;
    }

    /**
     * The quality profiles and custom formats that are Recyclarr's: what recyclarr.yml is exported with.
     *
     * @return their ids
     */
    @Operation(summary = "The quality profiles and custom formats that are Recyclarr's")
    @GetMapping("/api/v1/recyclarr/managed")
    public RecyclarrMarks.Marked managed() {
        return marks.marked();
    }

    /**
     * Marks a quality profile as Recyclarr's, or unmarks it.
     *
     * @param id the profile
     * @param body {@code managed}: true or false
     * @param principal who
     * @param request the request
     * @return what is Recyclarr's now
     */
    @Operation(summary = "Mark a quality profile as Recyclarr's, or not")
    @PutMapping("/api/v1/qualityprofile/{id}/recyclarr")
    public RecyclarrMarks.Marked markProfile(@PathVariable int id, @RequestBody Map<String, Object> body,
                                             Principal principal, HttpServletRequest request) {
        marks.profile(id, quality.profile(id).name(), managed(body), RequestActor.of(principal, request));
        return marks.marked();
    }

    /**
     * Marks a custom format as Recyclarr's, or unmarks it.
     *
     * @param id the format
     * @param body {@code managed}: true or false
     * @param principal who
     * @param request the request
     * @return what is Recyclarr's now
     */
    @Operation(summary = "Mark a custom format as Recyclarr's, or not")
    @PutMapping("/api/v1/customformat/{id}/recyclarr")
    public RecyclarrMarks.Marked markFormat(@PathVariable int id, @RequestBody Map<String, Object> body,
                                            Principal principal, HttpServletRequest request) {
        marks.format(id, quality.format(id).name(), managed(body), RequestActor.of(principal, request));
        return marks.marked();
    }

    private static boolean managed(Map<String, Object> body) {
        if (!(body.get("managed") instanceof Boolean b)) {
            throw new BadRequestException("managed", "Must be true or false");
        }
        return b;
    }

    /**
     * The repository's recyclarr.yml and catasonarr.yml against what Catasonarr has now: each one that differs,
     * written again with what differs, for the user to commit (asked by the page after each change in Settings).
     *
     * @param principal who
     * @param request the request
     * @return both files
     */
    @Operation(summary = "The repository's profile files against what Catasonarr has")
    @GetMapping("/api/v1/profiles/changes")
    public List<RepoFiles.FileState> changes(Principal principal, HttpServletRequest request) {
        return repo.changes(RequestActor.of(principal, request));
    }

    /**
     * recyclarr.yml: profiles, sizes and the TRaSH Guides' custom formats, as Recyclarr reads them.
     *
     * @param principal who
     * @param request the request
     * @return the YAML
     */
    @Operation(summary = "Export recyclarr.yml")
    @GetMapping("/api/v1/profiles/recyclarr.yml")
    public ResponseEntity<String> exportRecyclarr(Principal principal, HttpServletRequest request) {
        return yaml("recyclarr.yml", recyclarr.export(RequestActor.of(principal, request)));
    }

    /**
     * catasonarr.yml: what Recyclarr does not cover.
     *
     * @param principal who
     * @param request the request
     * @return the YAML
     */
    @Operation(summary = "Export catasonarr.yml")
    @GetMapping("/api/v1/profiles/catasonarr.yml")
    public ResponseEntity<String> exportCatasonarr(Principal principal, HttpServletRequest request) {
        return yaml("catasonarr.yml", catasonarr.export(RequestActor.of(principal, request)));
    }

    /**
     * Imports recyclarr.yml, as Recyclarr's sync would apply it.
     *
     * @param body the YAML
     * @param principal who
     * @param request the request
     * @return what changed and what was left out
     */
    @Operation(summary = "Import recyclarr.yml")
    @PostMapping("/api/v1/profiles/recyclarr.yml")
    public RecyclarrFile.Result importRecyclarr(@RequestBody String body, Principal principal,
                                                HttpServletRequest request) {
        return recyclarr.importText(body, RequestActor.of(principal, request));
    }

    /**
     * Imports catasonarr.yml.
     *
     * @param body the YAML
     * @param principal who
     * @param request the request
     * @return what changed, what was left out and the profiles it names that do not exist
     */
    @Operation(summary = "Import catasonarr.yml")
    @PostMapping("/api/v1/profiles/catasonarr.yml")
    public CatasonarrFile.Result importCatasonarr(@RequestBody String body, Principal principal,
                                                  HttpServletRequest request) {
        return catasonarr.importText(body, RequestActor.of(principal, request));
    }

    /**
     * Gives a {@code trash_id} to every custom format without one whose name the TRaSH Guides have.
     *
     * @param principal who
     * @param request the request
     * @return the formats matched and those the guides do not have
     */
    @Operation(summary = "Match custom formats with the TRaSH Guides by name")
    @PostMapping("/api/v1/customformat/trash/match")
    public TrashGuides.Match matchTrash(Principal principal, HttpServletRequest request) {
        return trash.match(RequestActor.of(principal, request));
    }

    /**
     * A profile's cap on each episode.
     *
     * @param id the profile
     * @return the cap
     */
    @Operation(summary = "A quality profile's cap on each episode")
    @GetMapping("/api/v1/qualityprofile/{id}/limits")
    public ProfileLimits limits(@PathVariable int id) {
        return quality.limits(id);
    }

    /**
     * Changes a profile's cap on each episode.
     *
     * @param id the profile
     * @param body {@code maxEpisodeSizeMb} and {@code upToMinutes}; 0 or absent for none
     * @param principal who
     * @param request the request
     * @return the cap as kept
     */
    @Operation(summary = "Change a quality profile's cap on each episode")
    @PutMapping("/api/v1/qualityprofile/{id}/limits")
    public ProfileLimits setLimits(@PathVariable int id, @RequestBody Map<String, Object> body, Principal principal,
                                   HttpServletRequest request) {
        return quality.setLimits(id, whole(body, "maxEpisodeSizeMb"), whole(body, "upToMinutes"),
                RequestActor.of(principal, request));
    }

    private static Integer whole(Map<String, Object> body, String field) {
        Object v = body.get(field);
        if (v == null) {
            return null;
        }
        if (v instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) {
            return n.intValue();
        }
        throw new BadRequestException(field, "Must be a whole number");
    }

    private static ResponseEntity<String> yaml(String name, String text) {
        return ResponseEntity.ok()
                .contentType(YAML)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(name).build().toString())
                .body(text);
    }
}
