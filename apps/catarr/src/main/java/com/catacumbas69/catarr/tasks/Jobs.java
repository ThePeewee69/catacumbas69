package com.catacumbas69.catarr.tasks;

import java.util.List;

/**
 * The tasks System → Tasks runs, as one bean (a bean of type {@code List} would be taken for a list of beans): each
 * application makes it of its own tasks and the catarr ones it uses (orch.md decision 180).
 *
 * @param all the tasks, in the order the page lists them
 */
public record Jobs(List<ScheduledJob> all) {
}
