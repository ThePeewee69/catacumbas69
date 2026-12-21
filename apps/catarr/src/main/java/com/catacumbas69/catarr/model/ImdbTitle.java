package com.catacumbas69.catarr.model;

import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A title from IMDb's daily files (orch.md decision 200), in {@code catasonarr_imdb_titles}: every series (for
 * searching), and the episodes of those the app wants, with their ratings and, for a series wanted, its names in
 * other countries. Made again from the files every time they change, so never backed up.
 *
 * @param id IMDb's id, e.g. {@code tt0944947}
 * @param type IMDb's type: {@code tvSeries}, {@code tvMiniSeries} or {@code tvEpisode}
 * @param title its name
 * @param originalTitle its name in its own language
 * @param startYear the year it started (an episode's: the year it aired), or {@code null}
 * @param endYear the year a series ended, or {@code null} while it goes on
 * @param runtime minutes, or {@code null}
 * @param genres its genres
 * @param rating IMDb's weighted rating, 1 to 10, or {@code null}
 * @param votes how many voted, or {@code null}
 * @param parent an episode's series, or {@code null}
 * @param season an episode's season, or {@code null}
 * @param episode an episode's number in its season, or {@code null}
 * @param search the text it is searched by
 * @param akas a series' names in other countries, when wanted
 * @param generation the load that wrote it (the older are removed once a load ends)
 */
@Document("#{@catarrCollections.prefix}imdb_titles")
public record ImdbTitle(@Id String id, String type, String title, String originalTitle, Integer startYear,
                        Integer endYear, Integer runtime, List<String> genres, Double rating, Integer votes,
                        String parent, Integer season, Integer episode, String search, List<Aka> akas,
                        Long generation) {

    /**
     * A name in a country.
     *
     * @param title the name
     * @param region the country, e.g. {@code PT}, or {@code null}
     * @param language its language, e.g. {@code pt}, or {@code null}
     */
    public record Aka(String title, String region, String language) {
    }
}
