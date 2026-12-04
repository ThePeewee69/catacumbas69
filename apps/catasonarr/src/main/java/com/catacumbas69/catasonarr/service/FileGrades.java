package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.decision.ProfileQualities;
import com.catacumbas69.catasonarr.decision.Upgradable;
import com.catacumbas69.catasonarr.model.CustomFormat;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.QualityProfile;
import com.catacumbas69.catasonarr.model.Series;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Works out what a file keeps about its series' profile (orch.md decision 149): whether it is below the cutoff (its
 * quality or its custom formats' score, as Sonarr's {@code CutoffNotMet}) and its custom formats' score. Done when the
 * file is written, so the Wanted's cutoff unmet is one indexed query, and again by {@link WantedRecalculator} when the
 * profile, the custom formats or the series' profile change.
 */
@Component
public class FileGrades {

    /**
     * A file's grade.
     *
     * @param cutoffNotMet below the cutoff
     * @param score its custom formats' score
     */
    public record Grade(boolean cutoffNotMet, int score) {
    }

    private final Library library;
    private final CustomFormatCalculator formats;

    /**
     * Creates the grader.
     *
     * @param library the series and their profiles
     * @param formats the files' custom formats
     */
    public FileGrades(Library library, CustomFormatCalculator formats) {
        this.library = library;
        this.formats = formats;
    }

    /**
     * A file with its grade, its series and profile looked up.
     *
     * @param file the file
     * @return the file graded; not below the cutoff when its series or profile is gone
     */
    public EpisodeFile graded(EpisodeFile file) {
        Series series = library.series(file.seriesId()).orElse(null);
        return with(file, grade(file, series, library.profile(series)));
    }

    /**
     * A file's grade in a profile.
     *
     * @param file the file
     * @param series its series
     * @param profile its series' profile, or {@code null}
     * @return the grade; {@code (false, 0)} without a profile or a quality
     */
    public Grade grade(EpisodeFile file, Series series, QualityProfile profile) {
        if (profile == null || file.quality() == null || file.quality().quality == null) {
            return new Grade(false, 0);
        }
        List<CustomFormat> cfs = formats.forFile(file, series);
        return new Grade(Upgradable.cutoffNotMet(profile, file.quality(), cfs, null),
                ProfileQualities.score(profile, cfs));
    }

    /**
     * A file with another grade.
     *
     * @param f the file
     * @param g the grade
     * @return the copy, or the file itself when the grade is the same
     */
    public static EpisodeFile with(EpisodeFile f, Grade g) {
        if (f.cutoffNotMet() == g.cutoffNotMet() && f.customFormatScore() == g.score()) {
            return f;
        }
        return new EpisodeFile(f.id(), f.seriesId(), f.seasonNumber(), f.episodeIds(), f.relativePath(), f.size(),
                f.dateAdded(), f.sceneName(), f.releaseGroup(), f.quality(), f.languages(), f.mediaInfo(),
                f.originalFilePath(), f.indexerFlags(), f.releaseType(), g.cutoffNotMet(), g.score());
    }
}
