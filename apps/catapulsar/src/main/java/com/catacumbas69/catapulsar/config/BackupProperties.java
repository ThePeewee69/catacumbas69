package com.catacumbas69.catapulsar.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The backups of meloes (orch.md decision 170), under {@code catapulsar.backups.*}: where Catapulsar reads them and
 * which CronJob makes one by hand.
 *
 * @param dir the NAS folder of the backups, mounted read-only ({@code runs/<id>/run.json} in it); missing, the view
 *            says the backups are not here
 * @param namespace the CronJob's namespace
 * @param cronJob the CronJob's name
 * @param apiServer Kubernetes' API, inside the cluster
 * @param staleAfter how long a run may say it is running before it counts as failed (its Job stopped)
 */
@ConfigurationProperties(prefix = "catapulsar.backups")
public record BackupProperties(String dir, String namespace, String cronJob, String apiServer, Duration staleAfter) {
}
