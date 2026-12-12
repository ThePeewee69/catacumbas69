package com.catacumbas69.catarr.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * What a quality profile adds to Sonarr's in Catasonarr (orch.md decision 152): a cap on the size of each episode,
 * for episodes up to a given length. Kept apart from the profile, which stays as Sonarr's API sends it, so a client
 * that replaces the profile (Recyclarr, Sonarr's own screens) never drops it.
 *
 * @param profileId the quality profile's id
 * @param maxEpisodeSizeMb the most an episode may take, in MB; {@code null} or {@code 0} for no cap
 * @param upToMinutes the cap applies to episodes this long or shorter; {@code null} or {@code 0} for every length
 */
@Document("#{@catarrCollections.prefix}profilelimits")
public record ProfileLimits(@Id int profileId, Integer maxEpisodeSizeMb, Integer upToMinutes) {

    /**
     * Whether there is a cap at all.
     *
     * @return {@code true} when the size is above 0
     */
    public boolean capped() {
        return maxEpisodeSizeMb != null && maxEpisodeSizeMb > 0;
    }

    /**
     * Whether the cap applies to an episode of this length. An unknown length (0) gets the cap (decision 152).
     *
     * @param runtime minutes, or {@code 0} when unknown
     * @return {@code true} when the cap applies
     */
    public boolean appliesTo(int runtime) {
        return capped() && (upToMinutes == null || upToMinutes <= 0 || runtime <= 0 || runtime <= upToMinutes);
    }
}
