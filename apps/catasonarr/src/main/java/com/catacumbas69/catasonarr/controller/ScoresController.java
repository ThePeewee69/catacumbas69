package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catarr.dto.QualityProfileResource;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.QualityService;
import com.catacumbas69.catasonarr.service.FileScores;
import com.catacumbas69.catasonarr.service.SeriesScores;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Catasonarr's own (orch.md decision 151): each series' scores and qualities, for the lists by profile and by quality,
 * and the default quality profile that new series get when none is chosen.
 */
@Tag(name = "Scores and the default profile (Catasonarr's own)")
@RestController
public class ScoresController {

    private final SeriesScores scores;
    private final QualityService quality;
    private final FileScores files;

    /**
     * Creates the controller.
     *
     * @param scores the series' scores
     * @param quality the profiles
     * @param files what a file's score is made of
     */
    public ScoresController(SeriesScores scores, QualityService quality, FileScores files) {
        this.scores = scores;
        this.quality = quality;
        this.files = files;
    }

    /**
     * What a file's score is made of (orch.md decision 152): each custom format checked, condition by condition,
     * with its points; the quality against the cutoff; the score against the one the profile aims for; the most in
     * theory.
     *
     * @param id the file
     * @return the breakdown
     */
    @Operation(summary = "What an episode file's score is made of, and what it lacks for the cutoff")
    @GetMapping("/api/v1/episodefile/{id}/score")
    public FileScores.FileScore fileScore(@PathVariable int id) {
        return files.score(id);
    }

    /**
     * Each series' files: the lowest and the average custom format score, how many files have each score, how many
     * have each quality, and how many are below the cutoff.
     *
     * @param seriesId only this series
     * @param profileId only the series of this quality profile
     * @param qualityId only the series with a file of this quality
     * @return the series, by sort title
     */
    @Operation(summary = "Each series' scores and qualities")
    @GetMapping("/api/v1/series/scores")
    public List<SeriesScores.SeriesScore> scores(@RequestParam(required = false) Integer seriesId,
                                                 @RequestParam(required = false) Integer profileId,
                                                 @RequestParam(required = false) Integer qualityId) {
        return scores.scores(seriesId, profileId, qualityId);
    }

    /**
     * The default quality profile.
     *
     * @return {@code id}
     */
    @Operation(summary = "The default quality profile")
    @GetMapping("/api/v1/qualityprofile/default")
    public Map<String, Object> defaultProfile() {
        return Map.of("id", quality.defaultProfileId());
    }

    /**
     * Chooses the default quality profile; sends {@code qualityprofile.defaultChanged}.
     *
     * @param body {@code id}
     * @param principal who
     * @param request the request
     * @return the profile
     */
    @Operation(summary = "Choose the default quality profile")
    @PutMapping("/api/v1/qualityprofile/default")
    public QualityProfileResource chooseDefault(@RequestBody Map<String, Object> body, Principal principal,
                                                HttpServletRequest request) {
        if (!(body.get("id") instanceof Number id)) {
            throw new BadRequestException("id", "The profile's id is missing");
        }
        Map<Integer, String> names = new LinkedHashMap<>();
        quality.formats().forEach(f -> names.put(f.id(), f.name()));
        return SonarrResources.qualityProfile(quality.setDefaultProfile(id.intValue(),
                RequestActor.of(principal, request)), names);
    }
}
