package com.catacumbas69.catasonarr.indexers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.indexers.IndexerService;
import com.catacumbas69.catarr.indexers.IndexerStatusService;
import com.catacumbas69.catarr.indexers.TorznabClient;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catasonarr.decision.CustomFormatCalculator;
import com.catacumbas69.catasonarr.decision.DownloadDecision;
import com.catacumbas69.catasonarr.decision.DownloadDecisionMaker;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.decision.RemoteEpisode;
import com.catacumbas69.catasonarr.download.DecisionProcessor;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Season;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.EpisodeFileService;
import com.catacumbas69.catasonarr.service.PendingReleaseService;
import com.catacumbas69.catasonarr.service.SettingsService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Decision 141: Search missing grabs only what is missing, of a series or of one season; decision 161: so does a
 * series or season search, unless asked to upgrade.
 */
class MissingSearchTest {

    private static final Instant AIRED = Instant.parse("2026-01-01T00:00:00Z");

    private final ReleaseSearchService search = mock(ReleaseSearchService.class);
    private final DecisionProcessor processor = mock(DecisionProcessor.class);
    private final Library library = mock(Library.class);
    private final EpisodeFileService files = mock(EpisodeFileService.class);
    private final Series series = mock(Series.class);
    private final Episode e1 = episode(1, 5, 1);
    private final Episode e2 = episode(2, 5, 2);
    private final Episode e3 = episode(3, 5, 3);
    private final Episode other = episode(4, 4, 1);
    private AutomaticSearch automatic;

    @BeforeEach
    void setUp() {
        when(series.id()).thenReturn(7);
        when(series.monitored()).thenReturn(true);
        when(series.seriesType()).thenReturn("standard");
        when(series.seasons()).thenReturn(List.of(new Season(4, true), new Season(5, true)));
        when(library.series(7)).thenReturn(Optional.of(series));
        when(library.episodes(7)).thenReturn(List.of(e1, e2, e3, other));
        // S05E03 is on disk already
        when(files.byEpisode(List.of(7))).thenReturn(Map.of(3, mock(EpisodeFile.class)));
        when(processor.process(anyList(), anyString())).thenReturn(new DecisionProcessor.Result(List.of(), List.of(), 0));
        automatic = new AutomaticSearch(mock(IndexerService.class), mock(TorznabClient.class), search,
                mock(DownloadDecisionMaker.class), processor, mock(PendingReleaseService.class), library, files,
                mock(CustomFormatCalculator.class), mock(SettingsService.class), mock(CatarrEvents.class),
                Clock.fixed(Instant.parse("2026-12-01T21:00:00Z"), ZoneOffset.UTC),
                mock(IndexerStatusService.class));
    }

    @Test
    void aPackThatWouldReplaceAFile_isLeftOut_andTheMissingAreSearchedOneByOne() {
        DownloadDecision pack = approved(e1, e2, e3);
        DownloadDecision first = approved(e1);
        DownloadDecision second = approved(e2);
        when(search.seasonSearch(7, 5, true, false, false)).thenReturn(List.of(pack));
        when(search.episodeSearch(1, false, false)).thenReturn(List.of(first, pack));
        when(search.episodeSearch(2, false, false)).thenReturn(List.of(second));

        automatic.missingSearch(7, 5, "peewee69");

        assertThat(processed()).containsExactly(first, second);
        verify(search, never()).seasonSearch(eq(7), eq(4), anyBoolean(), anyBoolean(), anyBoolean());
    }

    @Test
    void aPackOfOnlyMissingEpisodes_isTaken_withoutSearchingThemOneByOne() {
        when(library.episodes(7)).thenReturn(List.of(e1, e2, other));
        when(files.byEpisode(List.of(7))).thenReturn(Map.of());
        DownloadDecision pack = approved(e1, e2);
        when(search.seasonSearch(7, 5, true, false, false)).thenReturn(List.of(pack));

        automatic.missingSearch(7, 5, "peewee69");

        assertThat(processed()).containsExactly(pack);
        verify(search, never()).episodeSearch(anyInt(), anyBoolean(), anyBoolean());
    }

    @Test
    void aSeasonSearch_withoutUpgrades_takesOnlyWhatIsMissing() {
        DownloadDecision pack = approved(e1, e2, e3);
        DownloadDecision first = approved(e1);
        DownloadDecision upgrade = approved(e3);
        when(search.seasonSearch(7, 5, true, true, false)).thenReturn(List.of(pack, first, upgrade));

        // Decision 161: the series page's Search asks; only what is missing by default
        automatic.seasonSearch(7, 5, false, "peewee69");

        assertThat(processed()).containsExactly(first);
    }

    @Test
    void aSeasonSearch_withUpgrades_takesEverything() {
        DownloadDecision pack = approved(e1, e2, e3);
        DownloadDecision upgrade = approved(e3);
        when(search.seasonSearch(7, 5, true, true, false)).thenReturn(List.of(pack, upgrade));

        automatic.seasonSearch(7, 5, true, "peewee69");

        assertThat(processed()).containsExactly(pack, upgrade);
    }

    @SuppressWarnings("unchecked")
    private List<DownloadDecision> processed() {
        ArgumentCaptor<List<DownloadDecision>> all = ArgumentCaptor.forClass(List.class);
        verify(processor).process(all.capture(), eq("peewee69"));
        return all.getValue();
    }

    private DownloadDecision approved(Episode... episodes) {
        RemoteEpisode remote = new RemoteEpisode();
        remote.series = series;
        remote.episodes = new ArrayList<>(List.of(episodes));
        return new DownloadDecision(remote, List.of());
    }

    private static Episode episode(int id, int season, int number) {
        return new Episode(id, 7, 0, season, number, null, null, null, null, AIRED, 0, true, List.of(), 0);
    }
}
