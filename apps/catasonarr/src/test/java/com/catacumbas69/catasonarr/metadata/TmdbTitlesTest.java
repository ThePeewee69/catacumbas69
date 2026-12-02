package com.catacumbas69.catasonarr.metadata;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catasonarr.model.SeriesTitles;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** Decision 146: a series' names from TMDB, the original romanized when it is not Latin. */
class TmdbTitlesTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void namesFromTheTranslations_andTheOriginal() throws Exception {
        JsonNode tv = json.readTree("""
                {"original_name":"La casa de papel","original_language":"es","translations":{"translations":[
                 {"iso_639_1":"pt","iso_3166_1":"PT","data":{"name":"A Casa de Papel"}},
                 {"iso_639_1":"pt","iso_3166_1":"BR","data":{"name":"La Casa de Papel BR"}},
                 {"iso_639_1":"en","iso_3166_1":"US","data":{"name":"Money Heist"}}]}}""");

        assertThat(TmdbTitles.titles(tv, "Money Heist", null))
                .isEqualTo(new SeriesTitles("Money Heist", "La casa de papel", "A Casa de Papel", "Money Heist"));
    }

    @Test
    void anOriginalNotInLatin_isRomanizedAsTvmazes_andPortugalsAliasStandsIn() throws Exception {
        JsonNode tv = json.readTree("""
                {"original_name":"シャングリラ・フロンティア","original_language":"ja",
                 "translations":{"translations":[
                 {"iso_639_1":"en","iso_3166_1":"US","data":{"name":"Shangri-La Frontier"}}]}}""");

        SeriesTitles t = TmdbTitles.titles(tv, "Shangri-La Frontier: Kusoge Hunter", "Shangri-La Frontier PT");

        assertThat(t.original()).isEqualTo("Shangri-La Frontier: Kusoge Hunter");
        assertThat(t.portuguese()).isEqualTo("Shangri-La Frontier PT");
        assertThat(t.english()).isEqualTo("Shangri-La Frontier");
    }

    @Test
    void anEnglishOriginal_isAlsoTheEnglishName_andWithoutTmdbOnlyTvmazes() throws Exception {
        JsonNode tv = json.readTree("""
                {"original_name":"Severance","original_language":"en","translations":{"translations":[]}}""");

        assertThat(TmdbTitles.titles(tv, "Severance", null).english()).isEqualTo("Severance");
        assertThat(TmdbTitles.titles(null, "Severance", null))
                .isEqualTo(new SeriesTitles("Severance", null, null, null));
    }
}
