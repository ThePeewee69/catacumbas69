package com.catacumbas69.catasonarr.tasks;

import com.catacumbas69.catarr.indexers.IndexerHealthService;
import com.catacumbas69.catarr.imdb.ImdbDatasets;
import com.catacumbas69.catarr.jackett.JackettService;
import com.catacumbas69.catarr.tasks.Jobs;
import com.catacumbas69.catarr.tasks.ScheduledJob;
import com.catacumbas69.catarr.tasks.ScheduledTasks;
import com.catacumbas69.catarr.tautulli.TautulliService;
import com.catacumbas69.catasonarr.config.CatasonarrProperties;
import com.catacumbas69.catasonarr.download.TrackedDownloadService;
import com.catacumbas69.catasonarr.indexers.AutomaticSearch;
import com.catacumbas69.catasonarr.media.RecycleBin;
import com.catacumbas69.catasonarr.service.SeriesListCache;
import com.catacumbas69.catasonarr.service.SeriesRefresher;
import com.catacumbas69.catasonarr.statistics.LibraryStatistics;
import java.time.Duration;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Catasonarr's scheduled tasks (orch.md decision 153), with the times Spring's {@code @Scheduled} gave them before.
 * {@link ScheduledTasks} runs them; System → Tasks shows them.
 */
@Configuration
public class ScheduledJobs {

    /**
     * The tasks, in the order the page lists them.
     *
     * @param downloads the downloads followed
     * @param search the RSS sync
     * @param health the indexers' tests
     * @param refresher the series' refresh
     * @param list the list of series kept
     * @param jackett Jackett's sync
     * @param bin the recycle bin
     * @param properties the refresh's times
     * @param imdb IMDb's files (orch.md decision 200)
     * @param tautulli what was watched (orch.md decision 217)
     * @param statistics the library's size, kept daily
     * @return the tasks
     */
    @Bean
    @SuppressWarnings("checkstyle:parameternumber")
    public Jobs catasonarrScheduledJobs(TrackedDownloadService downloads, AutomaticSearch search,
                                        IndexerHealthService health, SeriesRefresher refresher, SeriesListCache list,
                                        JackettService jackett, RecycleBin bin, CatasonarrProperties properties,
                                        ImdbDatasets imdb, TautulliService tautulli,
                                        LibraryStatistics statistics) {
        return new Jobs(List.of(
                new ScheduledJob("download-clients", "Check downloads",
                        "Reads the download clients: imports what finished, handles what failed",
                        Duration.ofMinutes(1), Duration.ofSeconds(30), downloads::scheduledRefresh),
                new ScheduledJob("rss-sync", "RSS sync",
                        "Every minute, whether the RSS interval (Settings → Indexers) has passed; then reads the "
                                + "indexers' newest releases and grabs what is wanted",
                        Duration.ofMinutes(1), Duration.ofMinutes(2), search::tick),
                new ScheduledJob("indexer-tests", "Test indexers",
                        "Tests the indexers never tested, and those whose test failed once their time has come",
                        Duration.ofMinutes(1), Duration.ofMinutes(1), health::testNew),
                new ScheduledJob("series-refresh", "Refresh series",
                        "Reads again from TVmaze every series it changed, those IMDb's files changed, those with "
                                + "a season airing (OMDb, daily) and those not read for a week; then rescans their "
                                + "folders",
                        properties.metadata().refreshInterval(), properties.metadata().refreshInitialDelay(),
                        refresher::scheduled),
                new ScheduledJob("series-list", "Series list",
                        "Makes the Series page's list again, so it opens at once",
                        Duration.ofMinutes(10), Duration.ofMinutes(10), list::warm),
                new ScheduledJob("jackett-sync", "Jackett sync",
                        "Makes Catasonarr's indexers Jackett's, when Jackett is on",
                        Duration.ofHours(1), Duration.ofMinutes(5), jackett::hourly),
                new ScheduledJob("imdb-datasets", "IMDb's files",
                        "Downloads IMDb's daily files when IMDb changed them, and reads them on their own thread "
                                + "(Read IMDb's files); also when a series was added since (orch.md decision 200)",
                        Duration.ofHours(6), Duration.ofMinutes(20), imdb::scheduled),
                new ScheduledJob("tautulli-sync", "Read Tautulli",
                        "Reads who watched what in Plex, for Statistics, when Tautulli's key is set (orch.md "
                                + "decision 217)",
                        Duration.ofHours(1), Duration.ofMinutes(3), tautulli::read),
                new ScheduledJob("statistics-space", "Keep the library's size",
                        "Once a day, keeps how much space the series take, for Statistics; looked at every hour",
                        Duration.ofHours(1), Duration.ofMinutes(4), statistics::record),
                new ScheduledJob("recycle-bin", "Clean the recycle bin",
                        "Deletes what has been in the recycle bin longer than the days set",
                        Duration.ofHours(24), Duration.ofMinutes(15), bin::cleanup)));
    }
}
