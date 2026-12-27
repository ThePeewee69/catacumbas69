package com.catacumbas69.catarr.model;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Something a person watched to its end, as Tautulli tells it (orch.md decision 217): who, what and when; never the
 * address nor the device. Not backed up: Tautulli has it.
 *
 * @param id Tautulli's id of the viewing: the same when it was stopped and gone on with
 * @param userId Tautulli's id of the person
 * @param person the person's name in Tautulli
 * @param title the series' title in Plex
 * @param season the season, 0 for specials
 * @param episode the episode's number
 * @param episodeTitle the episode's title
 * @param startedAt when it was last started
 * @param seconds how long it played, without the pauses
 */
@Document("#{@catarrCollections.prefix}viewings")
public record Viewing(@Id Long id, Long userId, String person, String title, Integer season, Integer episode,
                      String episodeTitle, Instant startedAt, Long seconds) {

    /**
     * What Tautulli leaves out is read as nothing, never {@code null}.
     */
    public Viewing {
        season = season == null ? 0 : season;
        episode = episode == null ? 0 : episode;
        seconds = seconds == null ? 0 : seconds;
    }
}
