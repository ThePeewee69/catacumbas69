package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.model.TaskRun;
import com.catacumbas69.catasonarr.service.BadRequestException;
import com.catacumbas69.catasonarr.tasks.ScheduledTasks;
import com.catacumbas69.catasonarr.tasks.TaskStats;
import com.catacumbas69.catasonarr.tasks.TaskTracker;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * System → Tasks (orch.md decision 153): what runs in the background now and what waits, the scheduled tasks, the
 * history of 7 days and the dashboard. A queued command is cancelled with Sonarr's {@code DELETE /api/v3/command/{id}}.
 */
@Tag(name = "Background tasks (Catasonarr's own)")
@RestController
@RequestMapping("/api/v1/tasks")
public class TasksController {

    private final TaskTracker tracker;
    private final ScheduledTasks scheduled;
    private final TaskStats stats;

    /**
     * Creates the controller.
     *
     * @param tracker the runs
     * @param scheduled the scheduled tasks
     * @param stats the dashboard
     */
    public TasksController(TaskTracker tracker, ScheduledTasks scheduled, TaskStats stats) {
        this.tracker = tracker;
        this.scheduled = scheduled;
        this.stats = stats;
    }

    /**
     * What runs now and what waits, oldest first: the badge and its panel.
     *
     * @return the runs
     */
    @Operation(summary = "What runs in the background now, and what waits")
    @GetMapping("/now")
    public List<OpenRun> now() {
        return tracker.open().stream().map(r -> OpenRun.of(r, tracker.progressOf(r.id()))).toList();
    }

    /**
     * A run that has not ended, with how far it is when it says (orch.md decision 172): {@link TaskRun}'s fields, and
     * {@code percent} and {@code detail}, {@code null} for a run that does not say.
     *
     * @param id the run
     * @param task what runs
     * @param name its name
     * @param kind its kind
     * @param trigger why
     * @param actor who asked
     * @param status {@code queued} or {@code running}
     * @param queuedAt when it was asked for
     * @param startedAt when it started
     * @param commandId the command's id, for a command
     * @param percent how far, 0 to 100
     * @param detail what it does now
     */
    public record OpenRun(String id, String task, String name, String kind, String trigger, String actor,
                          String status, Instant queuedAt, Instant startedAt, Integer commandId, Integer percent,
                          String detail) {

        /** A run, with how far it is when it says. */
        static OpenRun of(TaskRun r, TaskTracker.Progress p) {
            return new OpenRun(r.id(), r.task(), r.name(), r.kind(), r.trigger(), r.actor(), r.status(),
                    r.queuedAt(), r.startedAt(), r.commandId(), p == null ? null : p.percent(),
                    p == null ? null : p.detail());
        }
    }

    /**
     * The scheduled tasks: last and next run, switched on or off; Recyclarr's sync when it is set.
     *
     * @return the tasks
     */
    @Operation(summary = "The scheduled tasks")
    @GetMapping("/scheduled")
    public List<ScheduledTasks.Scheduled> scheduled() {
        return scheduled.list();
    }

    /**
     * Runs a scheduled task now.
     *
     * @param key the task
     * @param principal who
     * @param request the request
     * @return the run's id (Recyclarr's job's, for its sync)
     */
    @Operation(summary = "Run a scheduled task now")
    @PostMapping("/scheduled/{key}/run")
    public Map<String, String> runNow(@PathVariable String key, Principal principal, HttpServletRequest request) {
        return Map.of("id", String.valueOf(scheduled.runNow(key, RequestActor.of(principal, request))));
    }

    /**
     * Switches a scheduled task on or off.
     *
     * @param key the task
     * @param body {@code enabled}: true or false
     * @param principal who
     * @param request the request
     * @return the tasks
     */
    @Operation(summary = "Switch a scheduled task on or off")
    @PutMapping("/scheduled/{key}")
    public List<ScheduledTasks.Scheduled> enable(@PathVariable String key, @RequestBody Map<String, Object> body,
                                                 Principal principal, HttpServletRequest request) {
        if (!(body.get("enabled") instanceof Boolean on)) {
            throw new BadRequestException("enabled", "Must be true or false");
        }
        scheduled.enable(key, on, RequestActor.of(principal, request));
        return scheduled.list();
    }

    /**
     * The runs that ended, newest first, of the 7 days kept.
     *
     * @param kind only this kind
     * @param status only this status
     * @param task only this task
     * @param page the page, from 1
     * @param pageSize its size
     * @return the page
     */
    @Operation(summary = "The history of the background runs (7 days)")
    @GetMapping("/history")
    public TaskTracker.HistoryPage history(@RequestParam(required = false) String kind,
                                           @RequestParam(required = false) String status,
                                           @RequestParam(required = false) String task,
                                           @RequestParam(defaultValue = "1") int page,
                                           @RequestParam(defaultValue = "50") int pageSize) {
        return tracker.history(kind, status, task, page, pageSize);
    }

    /**
     * The tasks seen in the history, for its filter.
     *
     * @return task → name
     */
    @Operation(summary = "The tasks in the history")
    @GetMapping("/names")
    public Map<String, String> names() {
        return tracker.names();
    }

    /**
     * The dashboard's figures.
     *
     * @return runs by hour and by day, and each task's
     */
    @Operation(summary = "The background runs' figures")
    @GetMapping("/stats")
    public TaskStats.Stats stats() {
        return stats.stats();
    }
}
