package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.SeriesService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Every series in a few fields, for the page's lists that change many at once (orch.md decisions 161 and 163):
 * Wanted's *Upgrading* tab, the Series page's *Upgrades…* and *Monitoring…*; and the monitor option applied to series
 * already in the library. The automatic upgrades are turned on and off through the series editor
 * ({@code autoUpgrades}).
 */
@Tag(name = "Series (Catasonarr)")
@RestController
public class AutoUpgradesController {

    private final SeriesService series;

    /**
     * Which series, and the monitor option to apply.
     *
     * @param seriesIds the series
     * @param monitor one of Sonarr's monitor options: {@code all}, {@code future}, {@code missing},
     *                {@code existing}, {@code recent}, {@code pilot}, {@code firstSeason}, {@code lastSeason},
     *                {@code none}
     */
    public record MonitoringRequest(List<Integer> seriesIds, String monitor) {
    }

    /**
     * Creates the controller.
     *
     * @param series the series
     */
    public AutoUpgradesController(SeriesService series) {
        this.series = series;
    }

    /**
     * Every series, by title, with its quality profile, whether it is monitored, how its episodes are chosen to be
     * monitored and whether it upgrades automatically.
     *
     * @return {@code id}, {@code title}, {@code qualityProfileId}, {@code monitored}, {@code monitoring} and
     *     {@code autoUpgrades} of each
     */
    @Operation(summary = "Which series upgrade their files by themselves")
    @GetMapping("/api/v1/series/upgrades")
    public List<Map<String, Object>> upgrades() {
        return series.all().stream()
                .sorted(Comparator.comparing((Series s) -> Objects.toString(s.sortTitle() != null ? s.sortTitle()
                        : s.title(), "")))
                .map(AutoUpgradesController::row).toList();
    }

    private static Map<String, Object> row(Series s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.id());
        m.put("title", s.title());
        m.put("qualityProfileId", s.qualityProfileId());
        m.put("monitored", s.monitored());
        m.put("monitoring", s.monitoringMode());
        m.put("autoUpgrades", s.upgradesAutomatically());
        return m;
    }

    /**
     * Applies a monitor option to series already in the library (orch.md decision 163), as the add does: e.g.
     * {@code future} monitors only what has not aired and the seasons still to come. Each series is a
     * {@code series.updated}.
     *
     * @param body the series and the option
     * @param principal who is signed in
     * @param request the request, for the actor
     * @return each series' {@code id}, {@code title} and {@code monitoring} now
     */
    @Operation(summary = "Apply a monitor option to series already in the library")
    @PostMapping("/api/v1/series/monitoring")
    public List<Map<String, Object>> monitoring(@RequestBody MonitoringRequest body, Principal principal,
                                                HttpServletRequest request) {
        return series.applyMonitoring(body.seriesIds(), body.monitor(), RequestActor.of(principal, request)).stream()
                .map(AutoUpgradesController::row).toList();
    }
}
