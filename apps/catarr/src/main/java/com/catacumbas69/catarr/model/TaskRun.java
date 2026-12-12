package com.catacumbas69.catarr.model;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One run of background work (orch.md decision 153): a scheduled task, a command, or Catasonarr's own work (the
 * Wanted recalculation, the TRaSH Guides, catasonarr.yml, a Recyclarr sync). Kept 7 days, as the commands
 * ({@code catasonarr.commands.keep}), by a TTL index on {@code queuedAt}.
 *
 * @param id MongoDB's id
 * @param task what runs, e.g. {@code rss-sync}, {@code command:episodesearch}, {@code wanted-recalculation}
 * @param name its name, as the page shows it
 * @param kind {@code scheduled}, {@code command}, {@code internal} or {@code recyclarr}
 * @param trigger {@code schedule}, {@code manual} (Run now, or a command someone sent), {@code event} (after a
 *        change), {@code start} (when Catasonarr starts) or {@code recyclarr}
 * @param actor who asked: a user, an API key, or {@code catasonarr}
 * @param status {@code queued}, {@code running}, {@code completed}, {@code failed}, {@code cancelled} or
 *        {@code interrupted} (Catasonarr stopped while it ran)
 * @param queuedAt when it was asked for
 * @param startedAt when it started, or {@code null}
 * @param endedAt when it ended, or {@code null}
 * @param durationMs how long it ran, or {@code null}
 * @param message what it did, or why it failed
 * @param commandId the command's id, for a command
 */
@Document("#{@catarrCollections.prefix}taskruns")
public record TaskRun(@Id String id, String task, String name, String kind, String trigger, String actor,
                      String status, Instant queuedAt, Instant startedAt, Instant endedAt, Long durationMs,
                      String message, Integer commandId) {
}
