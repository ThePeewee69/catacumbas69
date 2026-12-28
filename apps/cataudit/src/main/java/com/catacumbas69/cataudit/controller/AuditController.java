package com.catacumbas69.cataudit.controller;

import com.catacumbas69.cataudit.config.CatauditProperties;
import com.catacumbas69.cataudit.dto.AuditEventResponse;
import com.catacumbas69.cataudit.dto.AuditFacetsResponse;
import com.catacumbas69.cataudit.dto.AuditPageResponse;
import com.catacumbas69.cataudit.service.AuditCursor;
import com.catacumbas69.cataudit.service.AuditMore;
import com.catacumbas69.cataudit.service.AuditPage;
import com.catacumbas69.cataudit.service.AuditQuery;
import com.catacumbas69.cataudit.service.AuditStore;
import com.catacumbas69.cataudit.service.AuditSummary;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Read-only audit API (ADR 0009). Catapulsar's audit view calls it through its backend-for-frontend.
 */
@Tag(name = "Audit")
@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {

    private final AuditStore store;
    private final CatauditProperties.Api limits;

    /**
     * Creates the controller.
     *
     * @param store audit storage
     * @param properties application properties, for the page limits
     */
    public AuditController(AuditStore store, CatauditProperties properties) {
        this.store = store;
        this.limits = properties.api();
    }

    /**
     * Searches the audit trail, newest first unless sorted by another column. Every filter is optional.
     *
     * @param app app name, exact
     * @param entity entity, exact (e.g. {@code topic})
     * @param action action, exact (e.g. {@code created})
     * @param subject start of the subject
     * @param actor actor, exact
     * @param trackingId the flow, exact (orch.md EVT-9)
     * @param from first instant (ISO-8601), included
     * @param to end of the range (ISO-8601), excluded
     * @param page zero-based page
     * @param size entries per page; capped at the configured maximum
     * @param sort the column to sort by: time (default), app, event, subject, actor or trackingId
     * @param direction {@code asc} or {@code desc} (default)
     * @param kind kinds of event wanted, any of them: {@code <entity>[.<action>][@app|@apiKey|@user]}, repeatable
     *             (orch.md decision 213)
     * @param without kinds of event left out, repeatable
     * @param text what the subject, a detail or a value set contains, in any case
     * @param seriesId the media apps' series it is about
     * @param who who did it: {@code app} (the app itself; with {@code app}), {@code apiKey}, {@code recyclarr}
     *            or {@code user}
     * @param olderThan a place, {@code <time>_<id>} of an entry: the page is what is older, instead of {@code page}
     *                  (orch.md decision 216); newest first only
     * @param newerThan the same, for what is newer: the page before
     * @param count {@code false} not to count every entry that matches; {@code total} is then {@code -1}
     * @return the page
     */
    @Operation(summary = "Search the audit trail")
    @GetMapping
    public AuditPageResponse search(@RequestParam(required = false) String app,
                                    @RequestParam(required = false) String entity,
                                    @RequestParam(required = false) String action,
                                    @RequestParam(required = false) String subject,
                                    @RequestParam(required = false) String actor,
                                    @RequestParam(required = false) String trackingId,
                                    @RequestParam(required = false) Instant from,
                                    @RequestParam(required = false) Instant to,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(required = false) Integer size,
                                    @RequestParam(required = false) String sort,
                                    @RequestParam(defaultValue = "desc") String direction,
                                    @RequestParam(required = false) List<String> kind,
                                    @RequestParam(required = false) List<String> without,
                                    @RequestParam(required = false) String text,
                                    @RequestParam(required = false) Integer seriesId,
                                    @RequestParam(required = false) String who,
                                    @RequestParam(required = false) String olderThan,
                                    @RequestParam(required = false) String newerThan,
                                    @RequestParam(defaultValue = "true") boolean count) {
        int pageSize = Math.min(Math.max(size == null ? limits.defaultPageSize() : size, 1), limits.maxPageSize());
        AuditPage result = store.find(new AuditQuery(app, entity, action, subject, actor, trackingId, from, to,
                Math.max(page, 0), pageSize, sort, "asc".equalsIgnoreCase(direction),
                new AuditMore(kind, without, text, seriesId, who),
                cursor(olderThan, newerThan, sort, direction), count));
        return new AuditPageResponse(result.items().stream().map(AuditEventResponse::from).toList(), result.page(),
                result.size(), result.total());
    }

    private static AuditCursor cursor(String olderThan, String newerThan, String sort, String direction) {
        if (olderThan == null && newerThan == null) {
            return null;
        }
        boolean newestFirst = (sort == null || "time".equals(sort)) && !"asc".equalsIgnoreCase(direction);
        if (!newestFirst || (olderThan != null && newerThan != null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "olderThan or newerThan, one of them, with the newest first");
        }
        try {
            return AuditCursor.parse(olderThan == null ? newerThan : olderThan, olderThan != null);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    /**
     * Returns one entry.
     *
     * @param id event id
     * @return the entry
     */
    @Operation(summary = "Get one audit entry")
    @GetMapping("/{id}")
    public AuditEventResponse get(@PathVariable String id) {
        return store.get(id).map(AuditEventResponse::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No audit entry " + id));
    }

    /**
     * Returns the apps, entities and actions in use, for the filter lists.
     *
     * @return the values
     */
    @Operation(summary = "Values in use, for filters")
    @GetMapping("/facets")
    public AuditFacetsResponse facets() {
        return new AuditFacetsResponse(store.distinct("app"), store.distinct("entity"), store.distinct("action"));
    }

    /**
     * Returns the kinds of event in use, for a filter list (orch.md decision 213).
     *
     * @param app the app whose kinds; every app's without it
     * @return the kinds, {@code <entity>.<action>}, sorted
     */
    @Operation(summary = "Kinds of event in use, by app")
    @GetMapping("/kinds")
    public List<String> kinds(@RequestParam(required = false) String app) {
        return store.kinds(app);
    }

    /**
     * Counts the entries by kind and by day (orch.md decision 218), with the search's filters.
     *
     * @param app app name, exact
     * @param trackingId the flow, exact
     * @param from first instant, included
     * @param to end of the range, excluded
     * @param kind kinds of event wanted, as in the search
     * @param without kinds of event left out
     * @param text what the subject, a detail or a value set contains
     * @param seriesId the media apps' series it is about
     * @param who {@code app}, {@code apiKey}, {@code recyclarr} or {@code user}
     * @param tz whose days, e.g. {@code Europe/Lisbon}
     * @return the counts
     */
    @Operation(summary = "Count the entries by kind and by day")
    @GetMapping("/summary")
    @SuppressWarnings("checkstyle:parameternumber")
    public AuditSummary summary(@RequestParam(required = false) String app,
                                @RequestParam(required = false) String trackingId,
                                @RequestParam(required = false) Instant from,
                                @RequestParam(required = false) Instant to,
                                @RequestParam(required = false) List<String> kind,
                                @RequestParam(required = false) List<String> without,
                                @RequestParam(required = false) String text,
                                @RequestParam(required = false) Integer seriesId,
                                @RequestParam(required = false) String who,
                                @RequestParam(defaultValue = "UTC") String tz) {
        ZoneId zone;
        try {
            zone = ZoneId.of(tz);
        } catch (DateTimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No such time zone: " + tz, e);
        }
        return store.summary(new AuditQuery(app, null, null, null, null, trackingId, from, to, 0, 1, null, false,
                new AuditMore(kind, without, text, seriesId, who), null, false), zone);
    }
}
