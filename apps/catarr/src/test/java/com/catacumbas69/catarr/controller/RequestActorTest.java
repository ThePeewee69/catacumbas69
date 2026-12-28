package com.catacumbas69.catarr.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catarr.config.RecyclarrPathFilter;
import java.security.Principal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class RequestActorTest {

    private static final Principal KEY = () -> "api-key";

    @Test
    void anApiKey_isToldApartByItsAddress_andRecyclarrByItsPath() {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v3/qualityprofile/1");
        request.setRemoteAddr("10.0.0.5");
        assertThat(RequestActor.of(KEY, request)).isEqualTo("api-key@10.0.0.5");

        request.setAttribute(RecyclarrPathFilter.ATTRIBUTE, Boolean.TRUE);
        assertThat(RequestActor.of(KEY, request)).isEqualTo("api-key@recyclarr");
    }

    @Test
    void aPerson_isTheirName() {
        assertThat(RequestActor.of(() -> "hugo", new MockHttpServletRequest())).isEqualTo("hugo");
    }
}
