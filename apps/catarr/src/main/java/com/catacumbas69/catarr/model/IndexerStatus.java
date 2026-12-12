package com.catacumbas69.catarr.model;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * An indexer's health (orch.md decisions 131 and 134), as Sonarr's {@code IndexerStatus} and its last test: it is not
 * asked until {@code disabledTill}, which grows with each failure in a row in the searches, and which a test sets:
 * none when it passes, Prowlarr's "disabled till" or an hour when it fails.
 *
 * @param indexerId the indexer
 * @param escalationLevel failures in a row
 * @param initialFailure the first of them
 * @param mostRecentFailure the last
 * @param disabledTill not asked before this
 * @param lastError why it failed last
 * @param lastTest when it was last tested, or null when never
 * @param lastTestPassed whether that test passed
 * @param lastTestMessage why that test failed
 */
@Document("#{@catarrCollections.prefix}indexerstatus")
public record IndexerStatus(@Id int indexerId, int escalationLevel, Instant initialFailure, Instant mostRecentFailure,
                            Instant disabledTill, String lastError, Instant lastTest, Boolean lastTestPassed,
                            String lastTestMessage) {
}
