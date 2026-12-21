package com.catacumbas69.catarr.imdb;

import java.time.LocalDate;

/**
 * An episode as OMDb gives it in a season (orch.md decision 200).
 *
 * @param imdbId its IMDb id
 * @param episode its number in the season
 * @param title its name
 * @param released the day it aired, or {@code null} (OMDb gives no time)
 * @param rating its IMDb rating, or {@code null}
 */
public record OmdbEpisode(String imdbId, int episode, String title, LocalDate released, Double rating) {
}
