package com.catacumbas69.catasonarr.tasks;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * A task Catasonarr runs on its own, again and again (orch.md decision 153): {@link ScheduledTasks} runs it after
 * {@code firstAfter}, then {@code every} after each run ends (as Spring's {@code fixedDelay}, which ran them
 * before), unless it is switched off; and at once with Run now.
 *
 * @param key its key, e.g. {@code rss-sync}
 * @param name its name, as the page shows it
 * @param description what it does
 * @param every the time between the end of a run and the next one
 * @param firstAfter the time from Catasonarr's start to the first run
 * @param work the work: returns what it did, or {@code null} when nothing; a failure is thrown
 */
public record ScheduledJob(String key, String name, String description, Duration every, Duration firstAfter,
                           Supplier<String> work) {
}
