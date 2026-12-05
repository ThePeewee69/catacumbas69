package com.catacumbas69.catasonarr.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Decision 152: Recyclarr's own way in, /recyclarr/api/v3/... */
class RecyclarrPathFilterTest {

    private final RecyclarrPathFilter filter = new RecyclarrPathFilter();

    @Test
    void underRecyclarr_theRestSeesSonarrsPath_andTheMark() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/recyclarr/api/v3/system/status");
        AtomicReference<HttpServletRequest> seen = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set((HttpServletRequest) req));

        assertThat(seen.get().getRequestURI()).isEqualTo("/api/v3/system/status");
        assertThat(seen.get().getServletPath()).isEqualTo("/api/v3/system/status");
        assertThat(seen.get().getRequestURL().toString()).isEqualTo("http://localhost/api/v3/system/status");
        assertThat(seen.get().getAttribute(RecyclarrPathFilter.ATTRIBUTE)).isEqualTo(Boolean.TRUE);
    }

    @Test
    void otherPaths_passAsTheyAre() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v3/system/status");
        AtomicReference<HttpServletRequest> seen = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set((HttpServletRequest) req));

        assertThat(seen.get()).isSameAs(request);
        assertThat(request.getAttribute(RecyclarrPathFilter.ATTRIBUTE)).isNull();
    }

    @Test
    void underRecyclarr_onlySonarrsApi() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/recyclarr/index.html");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<HttpServletRequest> seen = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> seen.set((HttpServletRequest) req));

        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(seen.get()).isNull();
    }
}
