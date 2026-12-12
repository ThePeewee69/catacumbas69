package com.catacumbas69.catasonarr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.config.CatarrProperties;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.YamlText;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Decision 152: the repository's files against what Catasonarr has. */
class RepoFilesTest {

    private final RecyclarrFile recyclarr = mock(RecyclarrFile.class);
    private final CatasonarrFile catasonarr = mock(CatasonarrFile.class);
    private final CatarrEvents events = mock(CatarrEvents.class);

    @TempDir
    Path dir;

    private static List<String> diff(String before, String after) {
        List<String> out = new ArrayList<>();
        RepoFiles.diff(YamlText.load(before), YamlText.load(after), "", out);
        return out;
    }

    @Test
    void commentsQuotesAndWholeNumbers_doNotCount() {
        assertThat(diff("# a\na:\n  - name: \"x\"\n    max: 45\n", "a:\n  - name: x\n    max: 45.0\n")).isEmpty();
    }

    @Test
    void namedEntries_areComparedByName_andTheirOrderCounts() {
        assertThat(diff("q:\n  - name: a\n    max: 45\n  - name: b\n", "q:\n  - name: a\n    max: 50\n  - name: b\n"))
                .containsExactly("q[a].max: 45 → 50");
        assertThat(diff("q:\n  - name: a\n  - name: b\n", "q:\n  - name: b\n  - name: a\n"))
                .containsExactly("q order: a, b → b, a");
        assertThat(diff("q:\n  - name: a\n", "q:\n  - name: a\n  - name: c\n")).containsExactly("q[c]: (none) → c");
    }

    @Test
    void aGroupsQualities_areEqual_inAnyOrder() {
        assertThat(diff("p:\n  - name: g\n    qualities: [x, y]\n", "p:\n  - name: g\n    qualities: [y, x]\n"))
                .isEmpty();
    }

    @Test
    void aFileThatDiffers_isWrittenAgain_onlyForWhatItNames() throws Exception {
        Path yml = dir.resolve("recyclarr.yml");
        Files.writeString(yml, "sonarr:\n  catasonarr:\n    quality_profiles:\n      - name: Séries 1080p\n"
                + "        min_format_score: 0\n");
        String now = "sonarr:\n  catasonarr:\n    quality_profiles:\n      - name: \"Séries 1080p\"\n"
                + "        min_format_score: 10\n";
        when(recyclarr.write(eq(Set.of("séries 1080p")), eq(Set.of()), anyBoolean())).thenReturn(now);
        RepoFiles repo = new RepoFiles(recyclarr, catasonarr, events, new CatarrProperties(null, null, null,
                null, null, new CatarrProperties.Profiles(null, yml.toString())));

        List<RepoFiles.FileState> states = repo.changes("hugo");

        assertThat(states.get(0).changed()).isTrue();
        assertThat(states.get(0).differences()).containsExactly("quality_profiles[Séries 1080p].min_format_score: 0 → 10");
        assertThat(states.get(0).text()).isEqualTo(now);
        assertThat(states.get(1).changed()).isFalse();
        verify(events).action(eq("profiles"), eq("repoFileDiffers"), eq("recyclarr.yml"), eq("hugo"), anyMap());
        verify(catasonarr, never()).write(any(), any(), any(), any(), any());
    }

    @Test
    void aProfileInTheFile_notInCatasonarrYet_isMarked_notToRemove() throws Exception {
        Path yml = dir.resolve("recyclarr.yml");
        Files.writeString(yml, "sonarr:\n  catasonarr:\n    quality_profiles:\n      - name: Séries 1080p\n"
                + "        min_format_score: 0\n      - name: Filmes 4K\n        min_format_score: 0\n");
        String now = "sonarr:\n  catasonarr:\n    quality_profiles:\n      - name: Séries 1080p\n"
                + "        min_format_score: 10\n";
        when(recyclarr.write(eq(Set.of("séries 1080p", "filmes 4k")), eq(Set.of()), anyBoolean())).thenReturn(now);
        RepoFiles repo = new RepoFiles(recyclarr, catasonarr, events, new CatarrProperties(null, null, null,
                null, null, new CatarrProperties.Profiles(null, yml.toString())));

        RepoFiles.FileState state = repo.changes("hugo").get(0);

        assertThat(state.differences()).containsExactly("quality_profiles[Séries 1080p].min_format_score: 0 → 10",
                "quality_profiles[Filmes 4K]: Filmes 4K → (none)");
        assertThat(state.notYet()).containsExactly("quality_profiles[Filmes 4K]: Filmes 4K → (none)");
    }
}
