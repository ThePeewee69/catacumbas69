package com.catacumbas69.catarr.controller;

import com.catacumbas69.catarr.service.ChangesService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Everything the application did (orch.md decision 213): Cataudit's audit trail of this application, for the page's
 * whole history. With the Dex session, as every {@code /api/v1}.
 */
@Tag(name = "Changes (own)")
@RestController
@RequestMapping("/api/v1/changes")
public class ChangesController {

    private final ChangesService changes;

    /**
     * Creates the controller.
     *
     * @param changes the changes, in Cataudit
     */
    public ChangesController(ChangesService changes) {
        this.changes = changes;
    }

    /**
     * Searches the application's changes, newest first.
     *
     * @param filters {@code kind} and {@code without} ({@code <entity>[.<action>][@app|@apiKey|@user]}, repeatable),
     *                {@code text}, {@code seriesId}, {@code who}, {@code trackingId}, {@code from}, {@code to},
     *                {@code page} (from 0) or a place, {@code olderThan} or {@code newerThan}
     *                ({@code <time>_<id>}, orch.md decision 216), {@code size} and {@code count}
     * @return {@code items}, {@code page}, {@code size} and {@code total} ({@code -1} with {@code count=false})
     */
    @Operation(summary = "Search everything the application did")
    @GetMapping
    public ResponseEntity<byte[]> search(@RequestParam MultiValueMap<String, String> filters) {
        return changes.search(filters);
    }

    /**
     * The kinds of change made, for the filter.
     *
     * @return {@code <entity>.<action>}, sorted
     */
    @Operation(summary = "The kinds of change the application made")
    @GetMapping("/kinds")
    public ResponseEntity<byte[]> kinds() {
        return changes.kinds();
    }

    /**
     * Counts the application's changes by kind and by day (orch.md decision 218).
     *
     * @param filters the search's, and {@code tz}, whose days, e.g. {@code Europe/Lisbon}
     * @return {@code total}, {@code kinds} (the most frequent first) and {@code days}
     */
    @Operation(summary = "Count everything the application did, by kind and by day")
    @GetMapping("/summary")
    public ResponseEntity<byte[]> summary(@RequestParam MultiValueMap<String, String> filters) {
        return changes.summary(filters);
    }
}
