package com.catacumbas69.catasonarr.config;

import com.catacumbas69.catasonarr.tasks.RecyclarrSyncs;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Recyclarr's own way in (orch.md decision 152): {@code /recyclarr/api/v3/...} is Sonarr's API v3, with the same API
 * key, except that {@code system/status} says {@code appName: Sonarr}. Recyclarr refuses to sync a service whose
 * name is not Sonarr; every other client keeps seeing Catasonarr. Runs before Spring Security, which then sees the
 * path without {@code /recyclarr}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class RecyclarrPathFilter extends OncePerRequestFilter {

    /** The request attribute set on requests that came through {@code /recyclarr}. */
    public static final String ATTRIBUTE = RecyclarrPathFilter.class.getName();

    private static final String PREFIX = "/recyclarr";

    private final ObjectProvider<RecyclarrSyncs> syncs;

    /**
     * Creates the filter.
     *
     * @param syncs Recyclarr's syncs, as System → Tasks shows them (orch.md decision 153); asked for only when
     *        there is one, so the controller tests, which load the filters but not the services, still start
     */
    public RecyclarrPathFilter(ObjectProvider<RecyclarrSyncs> syncs) {
        this.syncs = syncs;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI().substring(request.getContextPath().length());
        return !uri.equals(PREFIX) && !uri.startsWith(PREFIX + "/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String context = request.getContextPath();
        String path = request.getRequestURI().substring(context.length() + PREFIX.length());
        if (!path.startsWith("/api/v3/")) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        request.setAttribute(ATTRIBUTE, Boolean.TRUE);
        syncs.ifAvailable(s -> s.request(request.getMethod()));
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override
            public String getRequestURI() {
                return context + path;
            }

            @Override
            public StringBuffer getRequestURL() {
                StringBuffer url = new StringBuffer(super.getRequestURL());
                int at = url.indexOf(PREFIX + "/api/v3/");
                if (at >= 0) {
                    url.delete(at, at + PREFIX.length());
                }
                return url;
            }

            @Override
            public String getServletPath() {
                return path;
            }

            @Override
            public String getPathInfo() {
                return null;
            }
        }, response);
    }
}
