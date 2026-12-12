package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.decision.ProfileQualities;
import com.catacumbas69.catarr.model.CustomFormat;
import com.catacumbas69.catarr.model.FormatItem;
import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.decision.Upgradable;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Series;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * What a file's score is made of (orch.md decision 152): each custom format checked against it, condition by
 * condition, with the points its profile gives; the file's quality against the profile's cutoff; the score against
 * the score the profile aims for; and the highest score in theory (every format with points above 0, though not all
 * can come together).
 */
@Service
public class FileScores {

    /**
     * A custom format in a file's score.
     *
     * @param id the format
     * @param name its name
     * @param points what the profile gives it
     * @param matched whether the file has it
     * @param conditions its conditions, checked, in the format's order
     */
    public record FormatPart(int id, String name, int points, boolean matched,
                             List<CustomFormatCalculator.ConditionCheck> conditions) {
    }

    /**
     * A file's score, piece by piece.
     *
     * @param fileId the file
     * @param relativePath its path in the series' folder
     * @param checkedName the name the formats' release titles are checked against (the release's, else the file's)
     * @param releaseGroup its group
     * @param profileId its series' profile
     * @param profileName that profile's name
     * @param quality the file's quality
     * @param qualityAllowed whether the profile allows that quality
     * @param cutoff the profile's cutoff, a quality or a group (without upgrades, the worst quality it allows)
     * @param qualityMet whether the quality is at the cutoff or above
     * @param score the file's score
     * @param untilScore the score the profile aims for: with upgrades, until this score; without, its minimum
     * @param scoreMet whether the score reaches it
     * @param missingPoints how many points it lacks, 0 when met
     * @param maxScore the sum of every format's points above 0: the most in theory
     * @param upgradeAllowed whether the profile allows upgrades
     * @param cutoffMet both quality and score at the cutoff
     * @param upgradable whether better releases still replace it
     * @param formats every custom format, checked
     */
    public record FileScore(int fileId, String relativePath, String checkedName, String releaseGroup, int profileId,
                            String profileName, String quality, boolean qualityAllowed, String cutoff,
                            boolean qualityMet, int score, int untilScore, boolean scoreMet, int missingPoints,
                            int maxScore, boolean upgradeAllowed, boolean cutoffMet, boolean upgradable,
                            List<FormatPart> formats) {
    }

    private final EpisodeFileService files;
    private final Library library;
    private final CustomFormatCalculator calculator;

    /**
     * Creates the service.
     *
     * @param files the files
     * @param library the series and their profiles
     * @param calculator the custom formats' checks
     */
    public FileScores(EpisodeFileService files, Library library, CustomFormatCalculator calculator) {
        this.files = files;
        this.library = library;
        this.calculator = calculator;
    }

    /**
     * A file's score, piece by piece.
     *
     * @param fileId the file
     * @return the breakdown
     * @throws BadRequestException when its series has no profile or the file no quality
     */
    public FileScore score(int fileId) {
        EpisodeFile file = files.get(fileId);
        Series series = library.series(file.seriesId()).orElse(null);
        QualityProfile profile = library.profile(series);
        if (profile == null || file.quality() == null || file.quality().quality == null) {
            throw new BadRequestException(null, "This file has no quality profile or no quality to score against");
        }
        Map<Integer, Integer> points = new HashMap<>();
        if (profile.formatItems() != null) {
            for (FormatItem i : profile.formatItems()) {
                points.put(i.format(), i.score());
            }
        }
        List<CustomFormatCalculator.FormatCheck> checks = calculator.explain(file, series);
        List<FormatPart> parts = checks.stream().map(c -> new FormatPart(c.format().id(), c.format().name(),
                points.getOrDefault(c.format().id(), 0), c.matched(), c.conditions())).toList();
        List<CustomFormat> matched = checks.stream().filter(CustomFormatCalculator.FormatCheck::matched)
                .map(CustomFormatCalculator.FormatCheck::format).toList();
        int score = ProfileQualities.score(profile, matched);
        int until = profile.upgradeAllowed() ? profile.cutoffFormatScore() : profile.minFormatScore();
        // As Upgradable: without upgrades the cutoff is the worst quality allowed
        int cutoffId = profile.upgradeAllowed() ? profile.cutoff() : ProfileQualities.firstAllowed(profile).id();
        boolean qualityMet = !Upgradable.qualityCutoffNotMet(profile, file.quality(), null);
        boolean cutoffMet = qualityMet && score >= until;
        int max = points.values().stream().filter(p -> p > 0).mapToInt(Integer::intValue).sum();
        String checkedName = CustomFormatCalculator.inputOf(file, series).releaseTitle();
        return new FileScore(file.id(), file.relativePath(), checkedName, file.releaseGroup(), profile.id(),
                profile.name(), file.quality().quality.name(),
                ProfileQualities.allowed(profile, file.quality().quality),
                ProfileQualities.name(profile, cutoffId), qualityMet, score, until, score >= until,
                Math.max(0, until - score), max, profile.upgradeAllowed(), cutoffMet,
                profile.upgradeAllowed() && !cutoffMet, parts);
    }
}
