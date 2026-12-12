package com.catacumbas69.catarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.catacumbas69.catarr.model.FormatItem;
import com.catacumbas69.catarr.model.ProfileItem;
import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.model.Specification;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class QualityServiceTest {

    /** The conditions the application knows, as its {@code ProfileRules} says (Sonarr's, for Catasonarr). */
    private static final Predicate<String> KNOWN = Set.of("ReleaseTitleSpecification", "SizeSpecification",
            "SourceSpecification")::contains;

    @Test
    void defaultProfiles_areSonarrsSix() {
        assertThat(QualityService.defaultProfiles()).extracting(QualityProfile::name)
                .containsExactly("Any", "SD", "HD-720p", "HD-1080p", "Ultra-HD", "HD - 720p/1080p");
    }

    @Test
    void hd1080p_groupsTheWebQualities_andItsCutoffIsHdtv1080p() {
        QualityProfile hd = QualityService.defaultProfiles().get(3);
        assertThat(hd.cutoff()).isEqualTo(9);
        ProfileItem web1080 = hd.items().stream().filter(i -> "WEB 1080p".equals(i.name())).findFirst().orElseThrow();
        assertThat(web1080.id()).as("WEB 480p 1000, WEB 720p 1001, WEB 1080p 1002").isEqualTo(1002);
        assertThat(web1080.allowed()).isTrue();
        assertThat(web1080.items()).extracting(ProfileItem::quality).containsExactly(15, 3);
        assertThat(allowed(hd.items())).containsExactlyInAnyOrder(9, 15, 3, 7);
    }

    @Test
    void sd_cutoffInAGroup_becomesTheGroupsId() {
        QualityProfile any = QualityService.defaultProfiles().get(0);
        assertThat(any.cutoff()).as("SDTV is alone").isEqualTo(1);
        assertThat(QualityService.weight(3)).isEqualTo(QualityService.weight(15));
        assertThat(QualityService.weight(0)).isLessThan(QualityService.weight(21));
    }

    @Test
    void sameGrading_ignoresTheName_andScoresOfZero_butNotTheCutoffOrAScore() {
        QualityProfile hd = QualityService.defaultProfiles().get(3);
        QualityProfile renamed = profile(hd, "Full HD", hd.cutoff(), List.of(new FormatItem(7, 0)));
        QualityProfile otherCutoff = profile(hd, hd.name(), 3, hd.formatItems());
        QualityProfile scored = profile(hd, hd.name(), hd.cutoff(), List.of(new FormatItem(7, 10)));

        assertThat(QualityService.sameGrading(hd, renamed)).isTrue();
        assertThat(QualityService.sameGrading(hd, otherCutoff)).isFalse();
        assertThat(QualityService.sameGrading(hd, scored)).isFalse();
    }

    @Test
    void conditions_areCheckedAsSonarrChecksThem() {
        assertThatCode(() -> QualityService.validateCondition(condition("ReleaseTitleSpecification",
                Map.of("value", "\\b(x|h)265\\b")), KNOWN)).doesNotThrowAnyException();
        assertThatCode(() -> QualityService.validateCondition(condition("SizeSpecification",
                Map.of("min", 1, "max", 4.5)), KNOWN)).doesNotThrowAnyException();
        assertThatThrownBy(() -> QualityService.validateCondition(condition("ReleaseTitleSpecification",
                Map.of("value", "(x265")), KNOWN)).hasMessageContaining("invalid expression");
        assertThatThrownBy(() -> QualityService.validateCondition(condition("SizeSpecification",
                Map.of("min", 4, "max", 2)), KNOWN)).hasMessageContaining("maximum size");
        assertThatThrownBy(() -> QualityService.validateCondition(condition("NopeSpecification", Map.of()), KNOWN))
                .hasMessageContaining("Unknown condition");
        assertThatThrownBy(() -> QualityService.validateCondition(new Specification("SourceSpecification", " ",
                false, false, Map.of("value", 3)), KNOWN)).hasMessageContaining("needs a name");
    }

    private static Specification condition(String implementation, Map<String, Object> values) {
        return new Specification(implementation, "x265", false, false, values);
    }

    private static QualityProfile profile(QualityProfile p, String name, int cutoff, List<FormatItem> formats) {
        return new QualityProfile(p.id(), name, p.upgradeAllowed(), cutoff, p.items(), p.minFormatScore(),
                p.cutoffFormatScore(), p.minUpgradeFormatScore(), formats);
    }

    private static List<Integer> allowed(List<ProfileItem> items) {
        return items.stream().filter(ProfileItem::allowed)
                .flatMap(i -> i.quality() != null ? Stream.of(i.quality())
                        : i.items().stream().map(ProfileItem::quality))
                .toList();
    }
}
