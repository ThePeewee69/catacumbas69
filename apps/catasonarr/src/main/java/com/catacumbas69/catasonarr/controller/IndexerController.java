package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.indexers.IndexerService;
import com.catacumbas69.catasonarr.indexers.IndexerStatusService;
import com.catacumbas69.catasonarr.model.Indexer;
import com.catacumbas69.catasonarr.providers.ProviderResources;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sonarr's {@code /api/v3/indexer} (orch.md decision 122): Torznab indexers (Prowlarr pushes them here, as to
 * Sonarr). Secrets are kept in MongoDB and shown as {@code ********}.
 */
@Tag(name = "Indexers (Sonarr API v3)")
@RestController
@RequestMapping("/api/v3/indexer")
public class IndexerController {

    /** How long an indexer whose test failed is left out of the searches, at least (decision 133). */
    private static final Duration TEST_FAILED = Duration.ofHours(1);

    private final IndexerService indexers;
    private final IndexerStatusService status;

    /**
     * Creates the controller.
     *
     * @param indexers the indexers
     * @param status the indexers that failed lately
     */
    public IndexerController(IndexerService indexers, IndexerStatusService status) {
        this.indexers = indexers;
        this.status = status;
    }

    /**
     * Every one.
     *
     * @return them
     */
    @Operation(summary = "Every one")
    @GetMapping
    public List<Map<String, Object>> list() {
        return indexers.all().stream().map(ProviderResources::indexer).toList();
    }

    /**
     * One.
     *
     * @param id the id
     * @return it
     */
    @Operation(summary = "One")
    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable int id) {
        return ProviderResources.indexer(indexers.get(id));
    }

    /**
     * The kinds that can be added, with their fields.
     *
     * @return the schema
     */
    @Operation(summary = "The kinds that can be added")
    @GetMapping("/schema")
    public List<Map<String, Object>> schema() {
        return ProviderResources.indexerSchema();
    }

    /**
     * Adds one; it is tested first unless {@code forceSave}.
     *
     * @param body Sonarr's resource
     * @param forceSave save even when the test fails
     * @param principal who
     * @param request the request
     * @return {@code 201} with it
     */
    @Operation(summary = "Add one")
    @PostMapping
    public ResponseEntity<Map<String, Object>> add(@RequestBody Map<String, Object> body,
                                                   @RequestParam(defaultValue = "false") boolean forceSave,
                                                   Principal principal, HttpServletRequest request) {
        Indexer added = indexers.add(body, forceSave, RequestActor.of(principal, request));
        return ResponseEntity.status(HttpStatus.CREATED).body(ProviderResources.indexer(added));
    }

    /**
     * Changes one; it is tested first unless {@code forceSave}. A secret sent as {@code ********} is kept.
     *
     * @param id the id
     * @param body Sonarr's resource
     * @param forceSave save even when the test fails
     * @param principal who
     * @param request the request
     * @return {@code 202} with it
     */
    @Operation(summary = "Change one")
    @PutMapping("/{id}")
    public ResponseEntity<Map<String, Object>> update(@PathVariable int id, @RequestBody Map<String, Object> body,
                                                      @RequestParam(defaultValue = "false") boolean forceSave,
                                                      Principal principal, HttpServletRequest request) {
        Indexer saved = indexers.update(id, body, forceSave, RequestActor.of(principal, request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ProviderResources.indexer(saved));
    }

    /**
     * Deletes one.
     *
     * @param id the id
     * @param principal who
     * @param request the request
     * @return nothing
     */
    @Operation(summary = "Delete one")
    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable int id, Principal principal, HttpServletRequest request) {
        indexers.delete(id, RequestActor.of(principal, request));
        return Map.of();
    }

    /**
     * Tests one, not saved.
     *
     * @param body Sonarr's resource
     * @return nothing when it works; {@code 400} with why when not
     */
    @Operation(summary = "Test one, not saved")
    @PostMapping("/test")
    public Map<String, Object> test(@RequestBody Map<String, Object> body) {
        int id = body.get("id") instanceof Number n ? n.intValue() : 0;
        try {
            indexers.test(body);
        } catch (RuntimeException e) {
            if (id > 0) {
                // A saved one that fails is left out of the searches
                status.failure(id, e.getMessage(), TEST_FAILED);
            }
            throw e;
        }
        if (id > 0) {
            status.success(id); // a test that passes forgets its failures, as in Sonarr
        }
        return Map.of();
    }

    /**
     * Tests every one saved.
     *
     * @return for each, whether it works and why not
     */
    @Operation(summary = "Test every one")
    @PostMapping("/testall")
    public List<Map<String, Object>> testAll() {
        // Every indexer at once, each on a virtual thread: one after the other took minutes (decision 131)
        List<Map<String, Object>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Map<String, Object>>> futures = indexers.all().stream()
                    .map(each -> pool.submit(() -> testOne(each))).toList();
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

    private Map<String, Object> testOne(Indexer each) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", each.id());
        try {
            indexers.test(each);
            status.success(each.id());
            r.put("isValid", true);
            r.put("validationFailures", List.of());
        } catch (RuntimeException e) {
            // Left out of the searches until it works again (decision 133): only those that work are asked
            status.failure(each.id(), e.getMessage(), TEST_FAILED);
            r.put("isValid", false);
            r.put("validationFailures", List.of(Map.of("propertyName", "", "errorMessage",
                    String.valueOf(e.getMessage()), "severity", "error")));
        }
        return r;
    }
}
