package com.catacumbas69.cataudit.service;

import java.util.List;

/**
 * The filters of an audit search that go beyond one value of a column (orch.md decision 213); {@code null} or empty
 * means "any". A kind is {@code <entity>}, {@code <entity>.<action>} or either with {@code @<who>}, as the media apps'
 * notices name them, e.g. {@code command.received@apiKey}.
 *
 * @param kinds the kinds of event wanted: any of them
 * @param without the kinds of event left out
 * @param text what the subject, a detail or a value set contains, in any case
 * @param seriesId the media apps' series it is about, by id
 * @param who who did it: {@code app} (the app itself), {@code apiKey}, {@code recyclarr} (one of the keys)
 *            or {@code user}
 */
public record AuditMore(List<String> kinds, List<String> without, String text, Integer seriesId, String who) {

    /** No more filters. */
    public static final AuditMore NONE = new AuditMore(null, null, null, null, null);
}
