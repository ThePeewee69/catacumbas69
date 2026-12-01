package com.catacumbas69.catasonarr.model;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * An indexer that failed (orch.md decision 131), as Sonarr's {@code IndexerStatus}: it is not asked again until
 * {@code disabledTill}, which grows with each failure in a row; a success forgets it.
 *
 * @param indexerId the indexer
 * @param escalationLevel failures in a row
 * @param initialFailure the first of them
 * @param mostRecentFailure the last
 * @param disabledTill not asked before this
 * @param lastError why it failed last
 */
@Document("catasonarr_indexerstatus")
public record IndexerStatus(@Id int indexerId, int escalationLevel, Instant initialFailure, Instant mostRecentFailure,
                            Instant disabledTill, String lastError) {
}
