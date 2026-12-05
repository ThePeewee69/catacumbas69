package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catasonarr.model.ProfileLimits;
import org.junit.jupiter.api.Test;

/** Decision 152: the cap on each episode. */
class ProfileLimitsTest {

    @Test
    void upTo45Minutes_andForUnknownLengths() {
        ProfileLimits cap = new ProfileLimits(7, 2048, 45);

        assertThat(cap.appliesTo(22)).isTrue();
        assertThat(cap.appliesTo(45)).isTrue();
        assertThat(cap.appliesTo(0)).isTrue();
        assertThat(cap.appliesTo(60)).isFalse();
    }

    @Test
    void withoutALength_everyEpisode() {
        assertThat(new ProfileLimits(7, 2048, null).appliesTo(90)).isTrue();
        assertThat(new ProfileLimits(7, 2048, 0).appliesTo(90)).isTrue();
    }

    @Test
    void withoutASize_noCap() {
        assertThat(new ProfileLimits(7, null, 45).capped()).isFalse();
        assertThat(new ProfileLimits(7, 0, 45).appliesTo(30)).isFalse();
    }
}
