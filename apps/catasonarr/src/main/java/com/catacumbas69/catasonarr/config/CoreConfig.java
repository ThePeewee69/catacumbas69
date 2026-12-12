package com.catacumbas69.catasonarr.config;

import java.net.http.HttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

/**
 * Catasonarr's clients: TVmaze, TMDB and the TRaSH Guides; the clock, MongoDB's timeouts and Pulsar's clients are
 * catarr's ({@code CatarrConfig}, orch.md decision 180).
 */
@Configuration
public class CoreConfig {

    /**
     * HTTP client for TVmaze (orch.md decision 112). It follows redirects: TVmaze answers a lookup by TheTVDB's id
     * with a redirect to the show.
     *
     * @param builder Spring Boot's builder, with its JSON converters
     * @param properties address and timeouts
     * @return the client
     */
    @Bean
    public RestClient tvmazeRestClient(RestClient.Builder builder, CatasonarrProperties properties) {
        CatasonarrProperties.Metadata metadata = properties.metadata();
        return builder.clone()
                .baseUrl(metadata.tvmazeUrl())
                .requestFactory(requestFactory(metadata))
                .defaultHeader(HttpHeaders.USER_AGENT, "Catasonarr (https://github.com/ThePeewee69/catacumbas69)")
                .build();
    }

    /**
     * HTTP client for TMDB (orch.md decision 112), with the API Read Access Token when there is one.
     *
     * @param builder Spring Boot's builder, with its JSON converters
     * @param properties address, token and timeouts
     * @return the client
     */
    @Bean
    public RestClient tmdbRestClient(RestClient.Builder builder, CatasonarrProperties properties) {
        CatasonarrProperties.Metadata metadata = properties.metadata();
        RestClient.Builder tmdb = builder.clone()
                .baseUrl(metadata.tmdbUrl())
                .requestFactory(requestFactory(metadata));
        if (StringUtils.hasText(metadata.tmdbToken())) {
            tmdb.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + metadata.tmdbToken().strip());
        }
        return tmdb.build();
    }

    /**
     * HTTP client for the TRaSH Guides on GitHub (orch.md decision 152): absolute addresses, GitHub's API and raw
     * files.
     *
     * @param builder Spring Boot's builder, with its JSON converters
     * @param properties timeouts
     * @return the client
     */
    @Bean
    public RestClient trashRestClient(RestClient.Builder builder, CatasonarrProperties properties) {
        return builder.clone()
                .requestFactory(requestFactory(properties.metadata()))
                .defaultHeader(HttpHeaders.USER_AGENT, "Catasonarr (https://github.com/ThePeewee69/catacumbas69)")
                .build();
    }

    private static JdkClientHttpRequestFactory requestFactory(CatasonarrProperties.Metadata metadata) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(metadata.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(metadata.readTimeout());
        return factory;
    }
}
