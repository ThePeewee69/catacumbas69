package com.catacumbas69.catasonarr.model;

/**
 * A series' names (orch.md decision 146): TVmaze's, the original (TMDB's {@code original_name}, romanized when it is
 * not in the Latin alphabet), the Portuguese (TMDB's pt-PT translation, else TVmaze's Portuguese alias) and the
 * English (TMDB's en-US translation). Any may be {@code null} when unknown.
 *
 * @param tvmaze TVmaze's name, as the series came
 * @param original the original name
 * @param portuguese the name in Portugal
 * @param english the name in English
 */
public record SeriesTitles(String tvmaze, String original, String portuguese, String english) {
}
