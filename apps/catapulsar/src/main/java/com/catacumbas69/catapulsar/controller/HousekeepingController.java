package com.catacumbas69.catapulsar.controller;

import com.catacumbas69.catapulsar.service.SubscriptionHousekeeping;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The housekeeping of the subscriptions left behind (orch.md decision 162), in the Consumers panel: the list, the
 * deletion by hand, the settings of the hourly run and Run now. Every deletion and every change is audited.
 */
@Tag(name = "Consumers")
@RestController
@RequestMapping("/api/v1/housekeeping/subscriptions")
public class HousekeepingController {

    private final SubscriptionHousekeeping housekeeping;

    /**
     * Creates the controller.
     *
     * @param housekeeping the housekeeping
     */
    public HousekeepingController(SubscriptionHousekeeping housekeeping) {
        this.housekeeping = housekeeping;
    }

    /**
     * The settings and the subscriptions abandoned now.
     *
     * @return {@code settings} and {@code abandoned}
     */
    @Operation(summary = "The subscriptions left behind, and the housekeeping's settings")
    @GetMapping
    public Map<String, Object> list() {
        return Map.of("settings", housekeeping.settings(), "abandoned", housekeeping.abandoned());
    }

    /**
     * Changes the days without activity and the names the hourly run deletes.
     *
     * @param body {@code inactiveDays} and {@code patterns}
     * @param request the request, for the audit
     * @return the settings now
     */
    @Operation(summary = "Change the housekeeping's settings")
    @PutMapping("/settings")
    public SubscriptionHousekeeping.Settings settings(@RequestBody SettingsRequest body, HttpServletRequest request) {
        return housekeeping.change(body.inactiveDays(), body.patterns(), RequestActor.of(request));
    }

    /**
     * Deletes the subscriptions chosen.
     *
     * @param body {@code items}: each {@code topic} and {@code subscription}
     * @param request the request, for the audit
     * @return what happened to each
     */
    @Operation(summary = "Delete subscriptions left behind")
    @PostMapping("/delete")
    public List<SubscriptionHousekeeping.Outcome> delete(@RequestBody DeleteRequest body,
                                                         HttpServletRequest request) {
        return housekeeping.delete(body.items(), RequestActor.of(request));
    }

    /**
     * Runs the hourly housekeeping now: the abandoned subscriptions whose name matches a pattern are deleted.
     *
     * @param request the request, for the audit
     * @return what happened to each
     */
    @Operation(summary = "Run the housekeeping now")
    @PostMapping("/run")
    public List<SubscriptionHousekeeping.Outcome> run(HttpServletRequest request) {
        return housekeeping.run(RequestActor.of(request));
    }

    /**
     * New settings.
     *
     * @param inactiveDays days without activity, 1 to 365
     * @param patterns names deleted by the hourly run, {@code *} for any text
     */
    public record SettingsRequest(int inactiveDays, List<String> patterns) {
    }

    /**
     * The subscriptions to delete.
     *
     * @param items each topic and subscription
     */
    public record DeleteRequest(List<SubscriptionHousekeeping.Ref> items) {
    }
}
