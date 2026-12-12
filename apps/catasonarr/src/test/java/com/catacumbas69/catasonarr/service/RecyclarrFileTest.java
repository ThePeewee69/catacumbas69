package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.model.CustomFormat;
import com.catacumbas69.catarr.model.FormatItem;
import com.catacumbas69.catarr.model.ProfileItem;
import com.catacumbas69.catarr.model.QualityDefinition;
import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.model.Specification;
import com.catacumbas69.catarr.quality.Qualities;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.QualityService;
import com.catacumbas69.catarr.service.RecyclarrMarks;
import com.catacumbas69.catarr.service.TrashGuides;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Decision 152: recyclarr.yml read as Recyclarr's sync would apply it, and written back the same. */
class RecyclarrFileTest {

    /** The repository's files, from apps/catasonarr where Maven runs the tests: catasonarr.yml here. */
    static final Path REPO = Path.of("../../microshift/apps/catacumbas69-apps/catasonarr/profiles");
    /** recyclarr.yml, in Recyclarr's own app. */
    static final Path RECYCLARR = Path.of("../../microshift/apps/media/recyclarr/recyclarr.yml");

    private final QualityService quality = mock(QualityService.class);
    private final TrashGuides trash = mock(TrashGuides.class);
    private final CatarrEvents events = mock(CatarrEvents.class);
    private final RecyclarrMarks marks = mock(RecyclarrMarks.class);
    private final RecyclarrFile file = new RecyclarrFile(quality, trash, events, marks);
    private final CustomFormat web = new CustomFormat(9, "WEB", false,
            List.of(new Specification("SourceSpecification", "WEBDL", false, false, Map.of("value", 3))));

    @BeforeEach
    void setUp() {
        List<QualityDefinition> definitions = new ArrayList<>();
        for (Qualities.Default d : Qualities.DEFAULTS) {
            definitions.add(new QualityDefinition(definitions.size() + 1, d.quality().id(), d.quality().name(),
                    d.minSize(), d.maxSize(), d.preferredSize()));
        }
        when(quality.definitions()).thenReturn(definitions);
        when(quality.formats()).thenReturn(List.of(web));
        when(quality.profileNamed(anyString())).thenReturn(Optional.empty());
        when(quality.addProfile(any(), anyString())).thenAnswer(a -> withId(a.getArgument(0), 7));
        when(quality.setScores(anyInt(), anyMap(), anyString())).thenAnswer(a -> mock(QualityProfile.class));
    }

    @Test
    void theRepositorysFile_makesTheSeriesProfile_andTheSizes() throws Exception {
        Path repo = RECYCLARR;
        assumeThat(Files.isRegularFile(repo)).isTrue();

        RecyclarrFile.Result result = file.importText(Files.readString(repo), "hugo");

        assertThat(result.warnings()).isEmpty();
        ArgumentCaptor<QualityProfile> added = ArgumentCaptor.forClass(QualityProfile.class);
        verify(quality).addProfile(added.capture(), eq("hugo"));
        QualityProfile p = added.getValue();
        assertThat(p.name()).isEqualTo("Séries 1080p");
        verify(marks).profile(7, "Séries 1080p", true, "hugo");
        assertThat(p.upgradeAllowed()).isTrue();
        assertThat(p.minUpgradeFormatScore()).isEqualTo(1);
        assertThat(p.items()).hasSize(Qualities.DEFAULTS.size() - 4);   // two groups of three
        ProfileItem best = p.items().get(p.items().size() - 1);
        assertThat(best.name()).isEqualTo("WEB/Bluray 1080p");
        assertThat(best.allowed()).isTrue();
        assertThat(best.items()).extracting(ProfileItem::quality).containsExactlyInAnyOrder(3, 15, 7);
        assertThat(p.cutoff()).isEqualTo(best.id());
        assertThat(p.items().get(p.items().size() - 2).quality()).isEqualTo(9);   // HDTV-1080p
        assertThat(p.items().get(p.items().size() - 3).items()).extracting(ProfileItem::quality)
                .containsExactlyInAnyOrder(5, 14, 6);
        assertThat(allowed(p)).containsExactlyInAnyOrder(3, 15, 7, 9, 5, 14, 6);
        // WEB is the own format the file spares: its score is not reset
        verify(quality, never()).setScores(anyInt(), eq(Map.of(9, 0)), anyString());

        ArgumentCaptor<List<QualityDefinition>> sizes = ArgumentCaptor.captor();
        verify(quality).updateDefinitions(sizes.capture(), eq("hugo"));
        Map<Integer, QualityDefinition> byQuality = sizes.getValue().stream()
                .collect(Collectors.toMap(QualityDefinition::quality, d -> d));
        assertThat(byQuality.get(3).maxSize()).isEqualTo(45.0);
        assertThat(byQuality.get(3).preferredSize()).isEqualTo(45.0);
        assertThat(byQuality.get(7).minSize()).isEqualTo(15.0);
        assertThat(byQuality.get(6).minSize()).isEqualTo(17.1);
        assertThat(byQuality.get(20).maxSize()).isNull();
    }

    @Test
    void writtenAndReadAgain_changesNothing() throws Exception {
        Path repo = RECYCLARR;
        assumeThat(Files.isRegularFile(repo)).isTrue();
        file.importText(Files.readString(repo), "hugo");
        ArgumentCaptor<QualityProfile> added = ArgumentCaptor.forClass(QualityProfile.class);
        verify(quality).addProfile(added.capture(), eq("hugo"));
        QualityProfile kept = withFormats(withId(added.getValue(), 7), List.of(new FormatItem(9, 10)));
        when(quality.profiles()).thenReturn(List.of(kept));
        when(quality.profileNamed("Séries 1080p")).thenReturn(Optional.of(kept));
        when(quality.profileNamed("séries 1080p")).thenReturn(Optional.of(kept));

        String written = file.write(Set.of("séries 1080p"), Set.of());
        file.importText(written, "hugo");

        verify(quality, never()).updateProfile(anyInt(), any(), anyString());
        assertThat(written).contains("except:\n            - \"WEB\"").contains("until_quality: \"WEB/Bluray 1080p\"");
    }

    @Test
    void guideProfiles_byTrashId_areLeftOut() {
        RecyclarrFile.Result result = file.importText(
                "sonarr:\n  x:\n    quality_profiles:\n      - trash_id: abc\n        name: WEB-1080p\n", "hugo");

        assertThat(result.warnings()).anyMatch(w -> w.contains("trash_id are not supported"));
        verify(quality, never()).addProfile(any(), anyString());
    }

    private static List<Integer> allowed(QualityProfile p) {
        List<Integer> ids = new ArrayList<>();
        for (ProfileItem i : p.items()) {
            if (i.allowed()) {
                if (i.quality() != null) {
                    ids.add(i.quality());
                } else {
                    i.items().forEach(m -> ids.add(m.quality()));
                }
            }
        }
        return ids;
    }

    static QualityProfile withId(QualityProfile p, int id) {
        return new QualityProfile(id, p.name(), p.upgradeAllowed(), p.cutoff(), p.items(), p.minFormatScore(),
                p.cutoffFormatScore(), p.minUpgradeFormatScore(), p.formatItems());
    }

    private static QualityProfile withFormats(QualityProfile p, List<FormatItem> items) {
        return new QualityProfile(p.id(), p.name(), p.upgradeAllowed(), p.cutoff(), p.items(), p.minFormatScore(),
                p.cutoffFormatScore(), p.minUpgradeFormatScore(), items);
    }
}
