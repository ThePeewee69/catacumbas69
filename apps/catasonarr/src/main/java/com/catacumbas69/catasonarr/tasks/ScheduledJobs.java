package com.catacumbas69.catasonarr.tasks;

import com.catacumbas69.catasonarr.config.CatasonarrProperties;
import com.catacumbas69.catasonarr.download.TrackedDownloadService;
import com.catacumbas69.catasonarr.indexers.AutomaticSearch;
import com.catacumbas69.catasonarr.indexers.IndexerHealthService;
import com.catacumbas69.catasonarr.jackett.JackettService;
import com.catacumbas69.catasonarr.media.RecycleBin;
import com.catacumbas69.catasonarr.service.SeriesListCache;
import com.catacumbas69.catasonarr.service.SeriesRefresher;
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
     * The tasks, as one bean (a bean of type {@code List} would be taken for a list of beans).
     *
     * @param all the tasks, in the order the page lists them
     */
    public record Jobs(List<ScheduledJob> all) {
    }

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
     * @return the tasks
     */
    @Bean
    public Jobs catasonarrScheduledJobs(TrackedDownloadService downloads, AutomaticSearch search,
                                        IndexerHealthService health, SeriesRefresher refresher, SeriesListCache list,
                                        JackettService jackett, RecycleBin bin, CatasonarrProperties properties) {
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
                        "Reads again from TVmaze every series it changed, and those not read for a week; then "
                                + "rescans their folders",
                        properties.metadata().refreshInterval(), properties.metadata().refreshInitialDelay(),
                        refresher::scheduled),
                new ScheduledJob("series-list", "Series list",
                        "Makes the Series page's list again, so it opens at once",
                        Duration.ofMinutes(10), Duration.ofMinutes(10), list::warm),
                new ScheduledJob("jackett-sync", "Jackett sync",
                        "Makes Catasonarr's indexers Jackett's, when Jackett is on",
                        Duration.ofHours(1), Duration.ofMinutes(5), jackett::hourly),
                new ScheduledJob("recycle-bin", "Clean the recycle bin",
                        "Deletes what has been in the recycle bin longer than the days set",
                        Duration.ofHours(24), Duration.ofMinutes(15), bin::cleanup)));
    }
}
