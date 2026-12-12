package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.service.Flow;
import java.util.Set;

/**
 * Something changed that can move files above or below their cutoff (orch.md decision 149): a quality profile, a
 * custom format, a series' profile, or an import of profiles. {@link WantedRecalculator} grades again the files of
 * the series it touches, in the background, and sends one {@code wanted.recalculated} with the counts.
 *
 * @param reason what changed: {@code qualityprofile}, {@code customformat}, {@code series} or {@code import}
 * @param subject e.g. the profile's name and id
 * @param actor who changed it
 * @param seriesIds the series touched, or empty
 * @param profileIds the series of these profiles are touched, or empty
 * @param all every series is touched
 * @param flow the change's flow, so the recalculation's event shares its tracking id
 */
public record WantedStale(String reason, String subject, String actor, Set<Integer> seriesIds,
                          Set<Integer> profileIds, boolean all, String flow) {

    /**
     * A series' profile changed.
     *
     * @param seriesId the series
     * @param subject the series' title and id
     * @param actor who changed it
     * @return the notice
     */
    public static WantedStale series(int seriesId, String subject, String actor) {
        return new WantedStale("series", subject, actor, Set.of(seriesId), Set.of(), false, Flow.current());
    }

    /**
     * Several series' profiles changed at once, as the series editor changes them (orch.md decision 151).
     *
     * @param seriesIds the series
     * @param subject what changed
     * @param actor who changed it
     * @return the notice
     */
    public static WantedStale manySeries(Set<Integer> seriesIds, String subject, String actor) {
        return new WantedStale("series", subject, actor, Set.copyOf(seriesIds), Set.of(), false, Flow.current());
    }

    /**
     * Profiles changed, or a custom format they score.
     *
     * @param reason {@code qualityprofile} or {@code customformat}
     * @param profileIds the profiles
     * @param subject what changed
     * @param actor who changed it
     * @return the notice
     */
    public static WantedStale profiles(String reason, Set<Integer> profileIds, String subject, String actor) {
        return new WantedStale(reason, subject, actor, Set.of(), Set.copyOf(profileIds), false, Flow.current());
    }

    /**
     * Everything may have changed.
     *
     * @param reason e.g. {@code import}
     * @param subject what changed
     * @param actor who changed it
     * @return the notice
     */
    public static WantedStale everything(String reason, String subject, String actor) {
        return new WantedStale(reason, subject, actor, Set.of(), Set.of(), true, Flow.current());
    }
}
