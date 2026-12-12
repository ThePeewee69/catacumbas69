package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.config.CatarrCollections;
import com.catacumbas69.catarr.config.CatarrProperties;
import com.catacumbas69.catarr.model.CustomFormat;
import com.catacumbas69.catarr.model.DelayProfile;
import com.catacumbas69.catarr.model.ProfileLimits;
import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.ProfileService;
import com.catacumbas69.catarr.service.QualityService;
import com.catacumbas69.catarr.service.RecyclarrMarks;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.mongodb.core.MongoTemplate;

/** Decision 152: catasonarr.yml, what Recyclarr does not cover. */
class CatasonarrFileTest {

    private final QualityService quality = mock(QualityService.class);
    private final ProfileService profiles = mock(ProfileService.class);
    private final TagService tags = mock(TagService.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-06T04:17:00Z"), ZoneOffset.UTC);
    private final QualityProfile series = RecyclarrFileTest.withId(QualityService.defaultProfiles().get(3), 7);

    @TempDir
    Path dir;

    @BeforeEach
    void setUp() {
        when(quality.limits(anyInt())).thenAnswer(a -> new ProfileLimits(a.getArgument(0), null, null));
        when(quality.setLimits(anyInt(), any(), any(), anyString()))
                .thenAnswer(a -> new ProfileLimits(a.getArgument(0), a.getArgument(1), a.getArgument(2)));
        when(quality.defaultProfileId()).thenReturn(1);
        when(quality.formatNamed(anyString())).thenReturn(Optional.empty());
        when(quality.addFormat(any(), anyString())).thenAnswer(a -> {
            CustomFormat f = a.getArgument(0);
            return new CustomFormat(9, f.name(), f.includeCustomFormatWhenRenaming(), f.specifications());
        });
        when(quality.setScores(anyInt(), anyMap(), anyString())).thenReturn(series);
        when(profiles.delayProfiles()).thenReturn(List.of(ProfileService.DEFAULT_DELAY));
        when(profiles.saveDelayProfile(anyInt(), any(), anyString())).thenAnswer(a -> a.getArgument(1));
    }

    private CatasonarrFile file(String path) {
        return new CatasonarrFile(quality, profiles, tags, mock(RecyclarrMarks.class), events, mongo, clock,
                new CatarrProperties(null, null, null, null, null, new CatarrProperties.Profiles(path, null)),
                new com.catacumbas69.catarr.tasks.TaskTracker(mock(MongoTemplate.class), events, clock,
                        java.time.Duration.ofDays(7),
                                new CatarrCollections("catasonarr_"), new CatarrApp("catasonarr", "Catasonarr")));
    }

    @Test
    void theRepositorysFile_capsTheProfile_waits24Hours_andPrefersWeb() throws Exception {
        Path repo = RecyclarrFileTest.REPO.resolve("catasonarr.yml");
        assumeThat(Files.isRegularFile(repo)).isTrue();
        when(quality.profileNamed("Séries 1080p")).thenReturn(Optional.of(series));

        CatasonarrFile.Result result = file(null).importText(Files.readString(repo), "hugo");

        assertThat(result.warnings()).isEmpty();
        assertThat(result.missingProfiles()).isEmpty();
        verify(quality).setLimits(7, 2048, 45, "hugo");
        verify(quality).setDefaultProfile(7, "hugo");
        verify(profiles).saveDelayProfile(eq(1), argThat((DelayProfile d) -> d.torrentDelay() == 1440
                && d.bypassIfHighestQuality() && !d.bypassIfAboveCustomFormatScore()), eq("hugo"));
        verify(quality).addFormat(argThat(f -> f.name().equals("WEB") && f.specifications().size() == 2
                && f.specifications().get(0).values().get("value").equals(3)), eq("hugo"));
        verify(quality).setScores(7, Map.of(9, 10), "hugo");
    }

    @Test
    void atStart_aProfileNotThereYet_isWaitedFor() throws Exception {
        Path yml = dir.resolve("catasonarr.yml");
        Files.writeString(yml, "catasonarr:\n  quality_profiles:\n    - name: Séries 1080p\n"
                + "      max_episode_size_mb: 2048\n");
        when(quality.profileNamed(anyString())).thenReturn(Optional.empty());
        CatasonarrFile file = file(yml.toString());

        file.started();

        assertThat(file.waiting()).isTrue();
        verify(mongo, never()).save(any(Document.class), eq("catasonarr_config"));

        when(quality.profileNamed("Séries 1080p")).thenReturn(Optional.of(series));
        file.changed(new CatarrEvents.Changed("qualityprofile", "added"));

        assertThat(file.waiting()).isFalse();
        verify(quality).setLimits(7, 2048, null, "catasonarr.yml");
        verify(mongo).save(any(Document.class), eq("catasonarr_config"));
    }

    @Test
    void atStart_theSameFile_isNotAppliedAgain() throws Exception {
        Path yml = dir.resolve("catasonarr.yml");
        String text = "catasonarr:\n  delay_profiles:\n    - tags: []\n      delay_minutes: 1440\n";
        Files.writeString(yml, text);
        CatasonarrFile file = file(yml.toString());
        file.started();
        verify(profiles).saveDelayProfile(eq(1), any(), eq("catasonarr.yml"));
        org.mockito.ArgumentCaptor<Document> kept = org.mockito.ArgumentCaptor.forClass(Document.class);
        verify(mongo).save(kept.capture(), eq("catasonarr_config"));
        when(mongo.findById("profilesFile", Document.class, "catasonarr_config")).thenReturn(kept.getValue());

        assertThat(file.applyFile("start")).isNull();
    }
}
