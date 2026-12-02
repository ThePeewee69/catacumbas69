package com.catacumbas69.catasonarr.metadata;

import com.catacumbas69.catasonarr.model.SeriesTitles;
import com.catacumbas69.catasonarr.service.SeriesNames;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * A series' names from TMDB (orch.md decision 146): the original ({@code original_name}, romanized when it is not
 * in the Latin alphabet: TVmaze's name, else the English), and the pt-PT and en-US translations, read with the
 * series ({@code append_to_response=translations}). TVmaze's Portuguese alias stands in when TMDB has no pt-PT name.
 */
public final class TmdbTitles {

    private TmdbTitles() {
    }

    /**
     * The names.
     *
     * @param tv TMDB's series, with its translations, or {@code null} when TMDB is off or did not have it
     * @param tvmaze TVmaze's name
     * @param portugueseAlias TVmaze's alias in Portugal, or {@code null}
     * @return the names
     */
    public static SeriesTitles titles(JsonNode tv, String tvmaze, String portugueseAlias) {
        if (tv == null) {
            return new SeriesTitles(tvmaze, null, portugueseAlias, null);
        }
        String english = translation(tv, "en", "US");
        if (english == null) {
            english = translation(tv, "en", "GB");
        }
        String original = text(tv, "original_name");
        if (english == null && "en".equals(text(tv, "original_language"))) {
            english = original;
        }
        if (original != null && !SeriesNames.latin(original)) {
            original = SeriesNames.latin(tvmaze) ? tvmaze : SeriesNames.latin(english) ? english : original;
        }
        String portuguese = translation(tv, "pt", "PT");
        return new SeriesTitles(tvmaze, original, portuguese != null ? portuguese : portugueseAlias, english);
    }

    private static String translation(JsonNode tv, String language, String country) {
        for (JsonNode t : tv.path("translations").path("translations")) {
            if (language.equals(t.path("iso_639_1").asText()) && country.equals(t.path("iso_3166_1").asText())) {
                return text(t.path("data"), "name");
            }
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asText(null);
        return value == null || value.isBlank() ? null : value.strip();
    }
}
