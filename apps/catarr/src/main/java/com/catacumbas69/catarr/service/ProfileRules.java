package com.catacumbas69.catarr.service;

import java.util.Set;

/**
 * What only the application knows of its quality profiles and custom formats (orch.md decision 180): catarr's
 * {@link QualityService} asks it, so the service itself knows nothing of series or films.
 */
public interface ProfileRules {

    /**
     * Whether something in the library uses a quality profile, so it may not be deleted.
     *
     * @param profileId the profile's id
     * @return it is in use
     */
    boolean profileInUse(int profileId);

    /**
     * Whether a custom format's condition is one the application knows, as its original (Sonarr or Radarr) checks.
     *
     * @param implementation e.g. {@code ReleaseTitleSpecification}
     * @return it is known
     */
    boolean knownCondition(String implementation);

    /**
     * Tells the application the profiles grade files differently now (their qualities, or a custom format they
     * score), so it can grade its files again.
     *
     * @param reason {@code qualityprofile} or {@code customformat}
     * @param profileIds the profiles whose grading changed
     * @param subject what changed, e.g. the format's name and id
     * @param actor who changed it
     */
    void gradingChanged(String reason, Set<Integer> profileIds, String subject, String actor);
}
