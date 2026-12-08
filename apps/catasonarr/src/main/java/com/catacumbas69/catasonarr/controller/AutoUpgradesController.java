package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.service.SeriesService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Which series upgrade their files by themselves (orch.md decision 161), for the page: Wanted's *Upgrading* tab and
 * the Series page's *Upgrades…*. Turned on and off through the series editor ({@code autoUpgrades}).
 */
@Tag(name = "Series (Catasonarr)")
@RestController
public class AutoUpgradesController {

    private final SeriesService series;

    /**
     * Creates the controller.
     *
     * @param series the series
     */
    public AutoUpgradesController(SeriesService series) {
        this.series = series;
    }

    /**
     * Every series, by title, with its quality profile and whether it upgrades automatically.
     *
     * @return {@code id}, {@code title}, {@code qualityProfileId} and {@code autoUpgrades} of each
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
        m.put("autoUpgrades", s.upgradesAutomatically());
        return m;
    }
}
