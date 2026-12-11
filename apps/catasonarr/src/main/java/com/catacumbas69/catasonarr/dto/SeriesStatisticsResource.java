package com.catacumbas69.catasonarr.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/**
 * Sonarr's {@code SeriesStatisticsResource}.
 *
 * @param seasonCount seasons other than the specials
 * @param episodeFileCount episodes with a file
 * @param episodeCount monitored episodes that aired, or with a file
 * @param totalEpisodeCount every episode
 * @param sizeOnDisk bytes
 * @param releaseGroups release groups of the files
 * @param percentOfEpisodes files over the counted episodes, 0 to 100
 * @param lastFileAdded when its newest episode file was imported or found: Catasonarr's own, not Sonarr's, for the
 *        Series page's order (orch.md decision 173); left out when it has no file
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SeriesStatisticsResource(int seasonCount, int episodeFileCount, int episodeCount,
                                       int totalEpisodeCount, long sizeOnDisk, List<String> releaseGroups,
                                       double percentOfEpisodes, Instant lastFileAdded) {
}
