package com.catacumbas69.catasonarr.model;

import java.time.Instant;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * What IMDb gave a series (orch.md decision 200), in {@code catasonarr_imdbseries}, one document a series: whether
 * it is numbered as IMDb (Hugo's choice, so backed up), the seasons IMDb numbers otherwise, which of its values and
 * of its episodes' came from IMDb (for the page's "from IMDb"), the episodes' ratings, and what IMDb's files said
 * when it was joined, so a change there refreshes it.
 *
 * @param id the series' id
 * @param imdbId its IMDb id when joined
 * @param imdbNumbering {@code true} when numbered as IMDb; {@code null} or {@code false}: as TVmaze
 * @param differingSeasons the seasons IMDb numbers otherwise (TVmaze's kept for them)
 * @param seriesFields the series' values that came from IMDb: {@code rating}, {@code year}, {@code runtime},
 *                     {@code genres}, {@code status}
 * @param episodes each episode IMDb knows
 * @param fingerprint what IMDb's files said of it, in short
 * @param joinedAt when it was joined
 * @param nextCheck when to ask OMDb again (a season airing), or {@code null}
 */
@Document("catasonarr_imdbseries")
public record ImdbOverlay(@Id int id, String imdbId, Boolean imdbNumbering, List<Integer> differingSeasons,
                          List<String> seriesFields, List<EpisodeNote> episodes, String fingerprint,
                          Instant joinedAt, Instant nextCheck) {

    /**
     * An episode IMDb knows.
     *
     * @param season its season, as numbered now
     * @param episode its number, as numbered now
     * @param imdbId its IMDb id
     * @param rating its IMDb rating, or {@code null}
     * @param votes how many voted, or {@code null}
     * @param fields its values that came from IMDb: {@code title}, {@code airDate}, {@code runtime},
     *               {@code number} (numbered as IMDb) or {@code added} (only IMDb has it)
     */
    public record EpisodeNote(int season, int episode, String imdbId, Double rating, Integer votes,
                              List<String> fields) {
    }

    /**
     * Whether it is numbered as IMDb.
     *
     * @return {@code true} only when chosen
     */
    public boolean numberedAsImdb() {
        return Boolean.TRUE.equals(imdbNumbering);
    }
}
