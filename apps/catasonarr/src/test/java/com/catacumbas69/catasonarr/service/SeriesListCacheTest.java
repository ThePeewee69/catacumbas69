package com.catacumbas69.catasonarr.service;

import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.catacumbas69.catarr.service.CatarrEvents;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SeriesListCacheTest {

    private final SeriesService series = mock(SeriesService.class);
    private final EpisodeService episodes = mock(EpisodeService.class);
    private final SeriesListCache cache = new SeriesListCache(series, episodes);

    SeriesListCacheTest() {
        when(series.all()).thenReturn(List.of());
        when(episodes.statistics(isNull())).thenReturn(Map.of());
    }

    @Test
    void get_twice_makesTheListOnce() {
        cache.get();
        cache.get();

        verify(series, times(1)).all();
    }

    @Test
    void aChangeToSeriesOrTheirFiles_makesTheListAgain() {
        cache.get();

        cache.changed(new CatarrEvents.Changed("episodefile", "added"));

        verify(series, timeout(2000).times(2)).all();
    }

    @Test
    void anotherChange_keepsTheList() {
        cache.get();

        cache.changed(new CatarrEvents.Changed("downloadclient", "updated"));
        cache.get();

        verify(series, times(1)).all();
    }
}
