package com.catacumbas69.catasonarr.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApplicationVersionFilterTest {

    @Test
    void everyAnswer_carriesSonarrsVersion_asProwlarrsAppTestReadsIt() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v3/indexer/test");
        MockHttpServletResponse response = new MockHttpServletResponse();

        new ApplicationVersionFilter("4.0.20.0").doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader(ApplicationVersionFilter.HEADER)).isEqualTo("4.0.20.0");
    }
}
