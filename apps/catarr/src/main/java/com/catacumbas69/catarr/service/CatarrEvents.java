package com.catacumbas69.catarr.service;

import com.catacumbas69.catacommons.events.EventData;
import com.catacumbas69.catacommons.events.EventPublisher;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Everything the application does is an event on its one topic, e.g. {@code catacumbas69/catasonarr/events}, which
 * Cataudit stores (orch.md decision 109). Types are {@code com.catacumbas69.<app>.<entity>.<action>.v1}. Each is also
 * told inside the application ({@link Changed}), so what it keeps in memory (Catasonarr's list of series, decision
 * 128) follows. An event published inside a {@link Flow} carries its id as {@code trackingid} (rule EVT-9, decision
 * 138).
 */
@Component
public class CatarrEvents {

    /**
     * A change, told inside the application.
     *
     * @param entity e.g. {@code series}
     * @param action e.g. {@code added}
     */
    public record Changed(String entity, String action) {
    }

    /**
     * An event as told, inside the application, for its metrics (orch.md decision 157).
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
    public CatarrEvents(EventPublisher events, ApplicationEventPublisher local) {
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
     * Tells this application something, inside it only: whoever listens for its type acts on it (e.g. the Wanted,
     * told its files may have moved above or below their cutoff, orch.md decision 149, recalculates and sends its
     * own event, with the counts).
     *
     * @param news what to tell
     */
    public void tell(Object news) {
        local.publishEvent(news);
    }
}
