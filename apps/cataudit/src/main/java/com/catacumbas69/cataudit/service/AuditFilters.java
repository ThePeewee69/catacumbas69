package com.catacumbas69.cataudit.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.data.mongodb.core.query.Criteria;

/**
 * The MongoDB criteria of {@link AuditMore}'s filters (orch.md decision 213).
 */
final class AuditFilters {

    private static final String ENTITY = "entity";
    private static final String ACTOR = "actor";
    private static final String DETAILS = "details";
    private static final String API_KEY = "^api-key@";
    private static final String RECYCLARR = "api-key@recyclarr";

    private AuditFilters() {
    }

    /**
     * The criteria of these filters, each of which must hold.
     *
     * @param more the filters
     * @param app the app searched, whose own name as actor is {@code app}; {@code null} for every app
     * @return the criteria, none without filters
     */
    static List<Criteria> of(AuditMore more, String app) {
        List<Criteria> parts = new ArrayList<>();
        List<Criteria> kinds = kinds(more.kinds(), app);
        if (!kinds.isEmpty()) {
            parts.add(new Criteria().orOperator(kinds));
        }
        List<Criteria> without = kinds(more.without(), app);
        if (!without.isEmpty()) {
            parts.add(new Criteria().norOperator(without));
        }
        if (hasText(more.text())) {
            Pattern text = Pattern.compile(Pattern.quote(more.text().strip()), Pattern.CASE_INSENSITIVE);
            parts.add(new Criteria().orOperator(List.of(Criteria.where("subject").regex(text),
                    Criteria.where("details.value").regex(text), Criteria.where("details.key").regex(text),
                    Criteria.where("after.value").regex(text))));
        }
        if (more.seriesId() != null) {
            parts.add(series(more.seriesId()));
        }
        if (hasText(more.who())) {
            parts.add(who(more.who().strip(), app));
        }
        return parts;
    }

    private static List<Criteria> kinds(List<String> kinds, String app) {
        List<Criteria> any = new ArrayList<>();
        if (kinds != null) {
            kinds.stream().filter(AuditFilters::hasText).forEach(kind -> any.add(kind(kind.strip(), app)));
        }
        return any;
    }

    private static Criteria kind(String kind, String app) {
        int at = kind.indexOf('@');
        String name = at < 0 ? kind : kind.substring(0, at);
        int dot = name.indexOf('.');
        List<Criteria> parts = new ArrayList<>();
        parts.add(Criteria.where(ENTITY).is(dot < 0 ? name : name.substring(0, dot)));
        if (dot >= 0) {
            parts.add(Criteria.where("action").is(name.substring(dot + 1)));
        }
        if (at >= 0) {
            parts.add(who(kind.substring(at + 1), app));
        }
        return new Criteria().andOperator(parts);
    }

    /**
     * The app itself is the actor by its own name; an API key's is {@code api-key@<address>}, and
     * Recyclarr's one of them; the rest are people.
     */
    private static Criteria who(String who, String app) {
        return switch (who) {
            case "app" -> Criteria.where(ACTOR).is(app);
            case "apiKey" -> Criteria.where(ACTOR).regex(API_KEY);
            case "recyclarr" -> Criteria.where(ACTOR).is(RECYCLARR);
            default -> new Criteria().norOperator(List.of(Criteria.where(ACTOR).is(app),
                    Criteria.where(ACTOR).regex(API_KEY)));
        };
    }

    /**
     * What is about a series: the events that name it ({@code seriesId}), and its own, which name it by {@code id} or
     * at the end of the subject ({@code Andor (12)}).
     */
    private static Criteria series(int id) {
        String value = String.valueOf(id);
        Criteria own = new Criteria().andOperator(List.of(Criteria.where(ENTITY).is("series"),
                new Criteria().orOperator(List.of(Criteria.where("subject").regex("\\(" + value + "\\)$"),
                        pair(DETAILS, "id", value), pair("after", "id", value), pair("before", "id", value)))));
        return new Criteria().orOperator(List.of(pair(DETAILS, "seriesId", value), pair("after", "seriesId", value),
                pair("before", "seriesId", value), own));
    }

    private static Criteria pair(String field, String key, String value) {
        return Criteria.where(field).elemMatch(Criteria.where("key").is(key).and("value").is(value));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
