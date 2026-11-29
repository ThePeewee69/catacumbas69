package com.catacumbas69.catasonarr.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Sonarr's header {@code X-Application-Version} on every answer (orch.md decision 124), with the Sonarr version
 * Catasonarr reports ({@code catasonarr.compat.version}): Prowlarr's app test reads it from the answer of
 * {@code POST /api/v3/indexer/test} and fails with "Failed to fetch Sonarr version" without it.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApplicationVersionFilter extends OncePerRequestFilter {

    /** The header, as Sonarr writes it. */
    public static final String HEADER = "X-Application-Version";

    private final String version;

    /**
     * Creates the filter.
     *
     * @param version the Sonarr version reported, e.g. {@code 4.0.20.0}
     */
    public ApplicationVersionFilter(@Value("${catasonarr.compat.version:4.0.20.0}") String version) {
        this.version = version;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader(HEADER, version);
        chain.doFilter(request, response);
    }
}
