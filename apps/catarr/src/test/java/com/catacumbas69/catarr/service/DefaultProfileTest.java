package com.catacumbas69.catarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.model.QualityProfile;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/** Decision 151: the default quality profile. */
class DefaultProfileTest {

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final ProfileRules rules = mock(ProfileRules.class);
    private final QualityService quality = new QualityService(mongo, mock(Sequences.class), events,
            new CatarrCollections("catasonarr_"), rules);
    private final QualityProfile hd = QualityService.defaultProfiles().get(3);
    private final QualityProfile sd = QualityService.defaultProfiles().get(1);

    @BeforeEach
    void setUp() {
        QualityProfile first = withId(sd, 1);
        QualityProfile chosen = withId(hd, 4);
        when(mongo.find(any(Query.class), eq(QualityProfile.class))).thenReturn(List.of(first, chosen));
        when(mongo.exists(any(Query.class), eq(QualityProfile.class))).thenAnswer(a -> {
            String q = a.getArgument(0, Query.class).getQueryObject().toJson();
            return q.contains(": 1}") || q.contains(": 4}");
        });
        when(mongo.findById(4, QualityProfile.class)).thenReturn(chosen);
    }

    @Test
    void withNoneChosen_theFirstProfile() {
        assertThat(quality.defaultProfileId()).isEqualTo(1);
    }

    @Test
    void theOneChosen_whileItExists() {
        when(mongo.findById(QualityService.DEFAULT_PROFILE, Document.class, "catasonarr_config"))
                .thenReturn(new Document("profileId", 4));

        assertThat(quality.defaultProfileId()).isEqualTo(4);
        assertThat(quality.profileOrDefault(0)).isEqualTo(4);
        assertThat(quality.profileOrDefault(99)).isEqualTo(4);
        assertThat(quality.profileOrDefault(1)).isEqualTo(1);
    }

    @Test
    void choosingIt_isKept_andSendsItsEvent() {
        quality.setDefaultProfile(4, "hugo");

        verify(mongo).save(any(Document.class), eq("catasonarr_config"));
        verify(events).change(eq("qualityprofile"), eq("defaultChanged"), any(), eq("hugo"), anyMap(), anyMap());
    }

    @Test
    void theDefault_cannotBeDeleted() {
        when(mongo.findById(QualityService.DEFAULT_PROFILE, Document.class, "catasonarr_config"))
                .thenReturn(new Document("profileId", 4));
        when(rules.profileInUse(4)).thenReturn(false);

        assertThatThrownBy(() -> quality.deleteProfile(4, "hugo")).hasMessageContaining("is the default");
    }

    private static QualityProfile withId(QualityProfile p, int id) {
        return new QualityProfile(id, p.name(), p.upgradeAllowed(), p.cutoff(), p.items(), p.minFormatScore(),
                p.cutoffFormatScore(), p.minUpgradeFormatScore(), p.formatItems());
    }
}
