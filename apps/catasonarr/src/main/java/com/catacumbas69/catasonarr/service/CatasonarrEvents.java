package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catacommons.events.EventData;
import com.catacumbas69.catacommons.events.EventPublisher;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Everything Catasonarr does is an event on its one topic, {@code catacumbas69/catasonarr/events}, which Cataudit
 * stores (orch.md decision 109). Types are {@code com.catacumbas69.catasonarr.<entity>.<action>.v1}. Each is also
 * told inside Catasonarr ({@link Changed}), so what it keeps in memory (the list of series, decision 128) follows.
 * An event published inside a {@link Flow} carries its id as {@code trackingid} (rule EVT-9, decision 138).
 */
@Component
public class CatasonarrEvents {

    /** The actor of what Catasonarr does by itself (the 12-hourly refresh). */
    public static final String SELF = "catasonarr";

    /**
     * A change, told inside Catasonarr.
     *
     * @param entity e.g. {@code series}
     * @param action e.g. {@code added}
     */
    public record Changed(String entity, String action) {
    }

    /**
     * An event as told, inside Catasonarr, for its metrics (orch.md decision 157).
     *
     * @param entity e.g. {@code release}
     * @param action e.g. {@code grabbed}
     * @param details what the event keeps
     */
    public record Told(String entity, String action, Map<String, ?> details) {
    }

    private final EventPublisher events;
    private final ApplicationEventPublisher local;

    /**
     * Creates the publisher.
     *
     * @param events catacommons' publisher
     * @param local Spring's, for {@link Changed}
     */
    public CatasonarrEvents(EventPublisher events, ApplicationEventPublisher local) {
        this.events = events;
        this.local = local;
    }

    /**
     * Publishes a change.
     *
     * @param entity e.g. {@code series}
     * @param action e.g. {@code added}
     * @param subject e.g. the series' title and id
     * @param actor who did it
     * @param before state before, or {@code null}
     * @param after state after, or {@code null}
     */
    public void change(String entity, String action, String subject, String actor, Map<String, ?> before,
                       Map<String, ?> after) {
        events.publish(entity, action, subject, EventData.change(actor, before, after, null), Flow.current());
        local.publishEvent(new Changed(entity, action));
        local.publishEvent(new Told(entity, action, after == null ? Map.of() : after));
    }

    /**
     * Publishes an action that changes no stored state, or whose details say it all.
     *
     * @param entity e.g. {@code command}
     * @param action e.g. {@code received}
     * @param subject e.g. the command's name
     * @param actor who did it
     * @param details what to keep
     */
    public void action(String entity, String action, String subject, String actor, Map<String, ?> details) {
        events.publish(entity, action, subject, EventData.action(actor, details), Flow.current());
        local.publishEvent(new Changed(entity, action));
        local.publishEvent(new Told(entity, action, details == null ? Map.of() : details));
    }

    /**
     * Tells the Wanted that files may have moved above or below their cutoff (orch.md decision 149); its
     * recalculation sends its own event, with the counts.
     *
     * @param stale what changed
     */
    public void wantedStale(WantedStale stale) {
        local.publishEvent(stale);
    }
}
