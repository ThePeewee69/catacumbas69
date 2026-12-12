package com.catacumbas69.catasonarr.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Catasonarr's own configuration, under {@code catasonarr.*}; what catarr reads is under {@code catarr.*}
 * ({@code CatarrProperties}, orch.md decision 180).
 *
 * @param metadata where series and episodes come from (orch.md decision 112)
 * @param commands how long commands are kept
 */
@Validated
@ConfigurationProperties(prefix = "catasonarr")
public record CatasonarrProperties(
        @Valid @NotNull Metadata metadata,
        @Valid @NotNull Commands commands) {

    /**
     * TVmaze (series and episodes) and TMDB (images and summaries in the configured language), orch.md decision 112.
     *
     * @param tvmazeUrl TVmaze's API, {@code https://api.tvmaze.com}
     * @param tvmazeSpacing the least time between two TVmaze calls (TVmaze allows 20 every 10 s per address)
     * @param tmdbUrl TMDB's API, {@code https://api.themoviedb.org/3}
     * @param tmdbImageUrl where TMDB's images are, {@code https://image.tmdb.org/t/p/original}
     * @param tmdbToken TMDB's API Read Access Token; empty turns TMDB off
     * @param language the language of TMDB's summaries, e.g. {@code pt-PT}; English when TMDB has none
     * @param connectTimeout connect timeout of both
     * @param readTimeout read timeout of both
     * @param refreshInterval how often every series is refreshed, as Sonarr does: 12 h
     * @param refreshInitialDelay how long after start-up the first refresh runs
     */
    public record Metadata(
            @NotBlank String tvmazeUrl,
            @NotNull Duration tvmazeSpacing,
            @NotBlank String tmdbUrl,
            @NotBlank String tmdbImageUrl,
            String tmdbToken,
            @NotBlank String language,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout,
            @NotNull Duration refreshInterval,
            @NotNull Duration refreshInitialDelay) {
    }

    /**
     * Commands sent to {@code POST /api/v3/command}.
     *
     * @param keep how long a command is kept after it arrives
     */
    public record Commands(@NotNull Duration keep) {
    }
}
