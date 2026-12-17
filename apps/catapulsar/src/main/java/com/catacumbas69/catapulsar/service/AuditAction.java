package com.catacumbas69.catapulsar.service;

/**
 * Audited actions. The entity and verb make the type of the event that records them,
 * {@code com.catacumbas69.catapulsar.<entity>.<verb>.v1} (ADR 0008, orch.md §4.4); the enum names are the
 * actions of the old {@code audit_logs}.
 */
public enum AuditAction {
    /** A message was produced. */
    PRODUCE("message", "produced"),
    /** A topic was created. */
    CREATE_TOPIC("topic", "created"),
    /** A topic was deleted. */
    DELETE_TOPIC("topic", "deleted"),
    /** A subscription was created. */
    CREATE_SUBSCRIPTION("subscription", "created"),
    /** A subscription was deleted. */
    DELETE_SUBSCRIPTION("subscription", "deleted"),
    /** Backlog messages were peeked. */
    PEEK_MESSAGES("message", "peeked"),
    /** Messages were skipped on a subscription. */
    SKIP_MESSAGES("message", "skipped"),
    /** The whole backlog of a subscription was skipped. */
    CLEAR_BACKLOG("subscription", "backlog-cleared"),
    /** A runtime setting was changed (details: setting, from, to). */
    CHANGE_SETTING("setting", "changed"),
    /**
     * A bridge creation was requested through Catapulsar ({@code bridge.create-requested}); Cataponte records the
     * change itself ({@code bridge.created}).
     */
    CREATE_BRIDGE("bridge", "create-requested"),
    /** A bridge was changed. */
    UPDATE_BRIDGE("bridge", "update-requested"),
    /** A bridge was deleted. */
    DELETE_BRIDGE("bridge", "delete-requested"),
    /** A bridge was enabled. */
    ENABLE_BRIDGE("bridge", "enable-requested"),
    /** A bridge was disabled. */
    DISABLE_BRIDGE("bridge", "disable-requested"),
    /** A pause of an app's consumer was requested (the app records the pause, orch.md decision 154). */
    PAUSE_CONSUMER("consumer", "pause-requested"),
    /** A resume of an app's consumer was requested. */
    RESUME_CONSUMER("consumer", "resume-requested"),
    /** A connection check of an app's consumers was requested. */
    CHECK_CONSUMER("consumer", "check-requested"),
    /** Check every connection of every app's replicas, from the Connections tab (orch.md decision 191). */
    CHECK_CONNECTIONS("connection", "check-requested"),
    /** A dead letter was sent back to its original topic (details: messageId, to). */
    SEND_BACK_DEAD_LETTER("dead-letter", "sent-back"),
    /** A dead letter was discarded (details: messageId, or count for all). */
    DISCARD_DEAD_LETTER("dead-letter", "discarded"),
    /** Skipping the message an ordered bridge is stuck on was requested (Cataponte records the skip). */
    SKIP_BRIDGE_MESSAGE("bridge", "skip-requested"),
    /**
     * An area creation was requested through Catapulsar ({@code area.create-requested}); Cataponte records the
     * change itself ({@code area.created}, ADR 0014).
     */
    CREATE_AREA("area", "create-requested"),
    /** An area change was requested. */
    UPDATE_AREA("area", "update-requested"),
    /** An area deletion was requested (details: what to do with its bridges). */
    DELETE_AREA("area", "delete-requested"),
    /** A backup of meloes was asked for by hand, Backup now (orch.md decision 170; details: job). */
    REQUEST_BACKUP("backup", "requested"),
    /** A backup of meloes ended well (details: trigger, requestedBy, bytes, seconds). */
    BACKUP_COMPLETED("backup", "completed"),
    /** A backup of meloes ended with a step failed, or never ended (details: the steps that failed). */
    BACKUP_FAILED("backup", "failed"),
    /** A backup of meloes was removed by the retention (the newest 20 and the first of each of 6 months). */
    BACKUP_PRUNED("backup", "pruned");

    private final String entity;
    private final String verb;

    AuditAction(String entity, String verb) {
        this.entity = entity;
        this.verb = verb;
    }

    /**
     * Returns what the matching event is about.
     *
     * @return entity, e.g. {@code topic}
     */
    public String entity() {
        return entity;
    }

    /**
     * Returns what happened, as used in the event type.
     *
     * @return verb, e.g. {@code created}
     */
    public String verb() {
        return verb;
    }
}
