package com.catacumbas69.catasonarr.indexers;

import com.catacumbas69.catasonarr.model.Indexer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * The indexers' tests (orch.md decisions 134 and 136): each test's result and time are kept; only the indexers whose
 * last test passed are asked. A new indexer (added by Prowlarr, by the Jackett sync or by hand) is tested within a
 * minute, and one whose test failed is tested again when its time comes (Prowlarr's date, or an hour).
 */
@Service
public class IndexerHealthService {

    /** How long an indexer whose test failed, without Prowlarr's date, is left out of the searches. */
    public static final Duration TEST_FAILED = Duration.ofHours(1);

    private static final Logger LOG = LoggerFactory.getLogger(IndexerHealthService.class);

    private final IndexerService indexers;
    private final IndexerStatusService status;

    /**
     * Creates the service.
     *
     * @param indexers the indexers
     * @param status their health
     */
    public IndexerHealthService(IndexerService indexers, IndexerStatusService status) {
        this.indexers = indexers;
        this.status = status;
    }

    /**
     * Tests a saved indexer and keeps the result.
     *
     * @param indexer the indexer
     * @return as Sonarr's {@code testall}: {@code id}, {@code isValid}, {@code validationFailures}
     */
    public Map<String, Object> test(Indexer indexer) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", indexer.id());
        try {
            indexers.test(indexer);
            status.tested(indexer.id(), true, null, TEST_FAILED);
            r.put("isValid", true);
            r.put("validationFailures", List.of());
        } catch (RuntimeException e) {
            status.tested(indexer.id(), false, e.getMessage(), TEST_FAILED);
            r.put("isValid", false);
            r.put("validationFailures", List.of(Map.of("propertyName", "", "errorMessage",
                    String.valueOf(e.getMessage()), "severity", "error")));
        }
        return r;
    }

    /**
     * Tests indexers at once, each on a virtual thread (one after the other took minutes), and keeps each result.
     *
     * @param which the indexers
     * @return each one's result
     */
    public List<Map<String, Object>> test(List<Indexer> which) {
        List<Map<String, Object>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Map<String, Object>>> futures = which.stream()
                    .map(each -> pool.submit(() -> test(each))).toList();
            for (Future<Map<String, Object>> f : futures) {
                try {
                    results.add(f.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (ExecutionException e) {
                    throw new IllegalStateException(e.getCause());
                }
            }
        }
        return results;
    }

    /**
     * Tests every indexer.
     *
     * @return each one's result
     */
    public List<Map<String, Object>> testAll() {
        return test(indexers.all());
    }

    /**
     * Every minute, tests the indexers never tested (the new ones) and those whose test failed once their time has
     * come (Prowlarr's date, or an hour): only those whose last test passed are asked (decision 136).
     */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
    public void testNew() {
        try {
            List<Indexer> due = indexers.all().stream()
                    .filter(i -> !status.tested(i.id()) || status.dueForRetest(i.id())).toList();
            if (!due.isEmpty()) {
                long failed = test(due).stream().filter(r -> !Boolean.TRUE.equals(r.get("isValid"))).count();
                LOG.info("Tested {} new or due indexers: {} failed", due.size(), failed);
            }
        } catch (RuntimeException e) {
            LOG.warn("New indexers not tested, tried again in a minute: {}", e.getMessage());
        }
    }
}
