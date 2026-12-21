package com.catacumbas69.catarr.imdb;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Where IMDb's files and OMDb are, and how much of OMDb a day (orch.md decision 200), {@code catarr.imdb.*}.
 *
 * @param datasetsUrl where IMDb's daily files are (its non-commercial datasets)
 * @param dir where they are kept on disk (the app's own volume), so a restart does not download them again
 * @param omdbUrl OMDb's address
 * @param omdbDailyBudget how many OMDb requests a day at most (its free key allows 1,000)
 * @param connectTimeout to connect to either
 * @param readTimeout to read an answer (a file is read for minutes)
 */
@ConfigurationProperties(prefix = "catarr.imdb")
public record ImdbProperties(
        @DefaultValue("https://datasets.imdbws.com/") String datasetsUrl,
        @DefaultValue("/imdb") String dir,
        @DefaultValue("https://www.omdbapi.com/") String omdbUrl,
        @DefaultValue("900") int omdbDailyBudget,
        @DefaultValue("20s") Duration connectTimeout,
        @DefaultValue("15m") Duration readTimeout) {
}
