package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.indexers.IndexerStatusService;
import com.catacumbas69.catasonarr.model.IndexerStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sonarr's {@code /api/v3/indexerstatus} (orch.md decisions 131 and 134): the indexers left out after failing, and
 * each one's last test (Catasonarr's own fields).
 */
@Tag(name = "Indexers (Sonarr API v3)")
@RestController
public class IndexerStatusController {

    private final IndexerStatusService status;

    /**
     * Creates the controller.
     *
     * @param status the indexers that failed lately
     */
    public IndexerStatusController(IndexerStatusService status) {
        this.status = status;
    }

    /**
     * The indexers' health, as Sonarr's resource, with the last error and the last test (Catasonarr's own fields).
     *
     * @return the statuses
     */
    @Operation(summary = "The indexers that failed lately")
    @GetMapping("/api/v3/indexerstatus")
    public List<Map<String, Object>> list() {
        return status.all().stream().map(IndexerStatusController::resource).toList();
    }

    private static Map<String, Object> resource(IndexerStatus s) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", s.indexerId());
        r.put("indexerId", s.indexerId());
        r.put("disabledTill", s.disabledTill());
        r.put("mostRecentFailure", s.mostRecentFailure());
        r.put("initialFailure", s.initialFailure());
        r.put("escalationLevel", s.escalationLevel());
        r.put("lastError", s.lastError());
        r.put("lastTest", s.lastTest());
        r.put("lastTestPassed", s.lastTestPassed());
        r.put("lastTestMessage", s.lastTestMessage());
        return r;
    }
}
