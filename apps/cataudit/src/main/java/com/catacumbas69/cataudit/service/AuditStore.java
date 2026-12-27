package com.catacumbas69.cataudit.service;

import com.catacumbas69.cataudit.model.AuditEvent;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * Reads and writes {@code cataudit_events}. Writes are inserts keyed by event id, so storing the same event
 * twice has no effect (ADR 0012).
 */
@Service
public class AuditStore {

    private static final Pattern TYPE = Pattern.compile("^com\\.catacumbas69\\.[^.]+\\.([^.]+\\.[^.]+)\\.v\\d+$");

    private final MongoTemplate mongoTemplate;

    /**
     * Creates the store.
     *
     * @param mongoTemplate MongoDB access
     */
    public AuditStore(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /**
     * Stores an event unless one with the same id exists.
     *
     * @param event the event
     * @return {@code true} if stored, {@code false} if it was already there
     * @throws org.springframework.dao.DataAccessException if MongoDB fails
     */
    public boolean insert(AuditEvent event) {
        try {
            mongoTemplate.insert(event);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /**
     * Returns one event.
     *
     * @param id event id
     * @return the event, if any
     */
    public Optional<AuditEvent> get(String id) {
        return Optional.ofNullable(mongoTemplate.findById(id, AuditEvent.class));
    }

    /**
     * Searches, newest first. With a cursor the page starts from it, by the index of the times, instead of passing over
     * the pages before (orch.md decision 216); the total is always of every page.
     *
     * @param query filters and page
     * @return the page
     */
    public AuditPage find(AuditQuery query) {
        long total = query.count() ? mongoTemplate.count(filter(query), AuditEvent.class) : AuditPage.NOT_COUNTED;
        if (query.cursor() != null) {
            return new AuditPage(from(query), query.page(), query.size(), total);
        }
        Query page = filter(query)
                .with(order(query))
                .skip((long) query.page() * query.size())
                .limit(query.size());
        return new AuditPage(mongoTemplate.find(page, AuditEvent.class), query.page(), query.size(), total);
    }

    /** What is newer than the cursor is read nearest first, then put newest first as every page. */
    private List<AuditEvent> from(AuditQuery query) {
        Sort.Direction direction = query.cursor().older() ? Sort.Direction.DESC : Sort.Direction.ASC;
        Query page = new Query(new Criteria().andOperator(place(query)))
                .with(Sort.by(direction, "time", "_id")).limit(query.size());
        List<AuditEvent> items = new ArrayList<>(mongoTemplate.find(page, AuditEvent.class));
        if (!query.cursor().older()) {
            Collections.reverse(items);
        }
        return items;
    }

    /**
     * Returns the values in use, for the filter lists of the UI.
     *
     * @param field {@code app}, {@code entity} or {@code action}
     * @return distinct values, sorted
     */
    public List<String> distinct(String field) {
        List<String> values = new ArrayList<>(mongoTemplate.findDistinct(new Query(), field, AuditEvent.class,
                String.class));
        values.removeIf(value -> value == null || value.isBlank());
        values.sort(String::compareTo);
        return values;
    }

    /**
     * Returns the kinds of event in use, {@code <entity>.<action>}, for a filter list (orch.md decision 213).
     *
     * @param app the app whose kinds, or {@code null} for every app
     * @return the kinds, sorted
     */
    public List<String> kinds(String app) {
        Query query = hasText(app) ? new Query(Criteria.where("app").is(app.strip())) : new Query();
        return mongoTemplate.findDistinct(query, "type", AuditEvent.class, String.class).stream()
                .map(TYPE::matcher).filter(Matcher::matches).map(m -> m.group(1)).distinct().sorted().toList();
    }

    /**
     * Counts what a search finds by kind and by day, in one reading (orch.md decision 218).
     *
     * @param query the filters; its page and order do not matter
     * @param zone whose days
     * @return the counts
     */
    public AuditSummary summary(AuditQuery query, ZoneId zone) {
        AggregationOperation group = context -> group(zone);
        return AuditSummary.of(mongoTemplate.aggregate(
                Aggregation.newAggregation(Aggregation.match(criteria(query)), group), AuditEvent.class, Document.class)
                .getMappedResults().stream().map(AuditStore::cell).toList());
    }

    /**
     * The stage that counts each kind on each day.
     *
     * @param zone whose days
     * @return the stage
     */
    static Document group(ZoneId zone) {
        Document day = new Document("$dateToString", new Document("format", "%Y-%m-%d").append("date", "$time")
                .append("timezone", zone.getId()));
        return new Document("$group", new Document("_id", new Document("entity", "$entity")
                .append("action", "$action").append("day", day)).append("count", new Document("$sum", 1)));
    }

    private static AuditSummary.Cell cell(Document counted) {
        Document id = counted.get("_id", Document.class);
        return new AuditSummary.Cell(id.getString("entity") + "." + id.getString("action"), id.getString("day"),
                ((Number) counted.get("count")).longValue());
    }

    /**
     * Builds the MongoDB filter of a search.
     *
     * @param query filters
     * @return the query, without sort or page
     */
    static Query filter(AuditQuery query) {
        return new Query(criteria(query));
    }

    private static Criteria criteria(AuditQuery query) {
        Criteria criteria = new Criteria();
        List<Criteria> parts = parts(query);
        if (!parts.isEmpty()) {
            criteria.andOperator(parts);
        }
        return criteria;
    }

    /**
     * The filters of a search and the place its page starts from.
     *
     * @param query a search with a cursor
     * @return the criteria, each of which must hold
     */
    static List<Criteria> place(AuditQuery query) {
        AuditCursor cursor = query.cursor();
        Criteria time = Criteria.where("time");
        Criteria sameTime = Criteria.where("time").is(cursor.time());
        List<Criteria> parts = parts(query);
        parts.add(cursor.older() ? time.lte(cursor.time()) : time.gte(cursor.time()));
        parts.add(new Criteria().orOperator(List.of(
                cursor.older() ? Criteria.where("time").lt(cursor.time()) : Criteria.where("time").gt(cursor.time()),
                cursor.older() ? sameTime.and("_id").lt(cursor.id()) : sameTime.and("_id").gt(cursor.id()))));
        return parts;
    }

    private static List<Criteria> parts(AuditQuery query) {
        List<Criteria> parts = new ArrayList<>();
        equal(parts, "app", query.app());
        equal(parts, "entity", query.entity());
        equal(parts, "action", query.action());
        equal(parts, "actor", query.actor());
        equal(parts, "trackingId", query.trackingId());
        if (hasText(query.subject())) {
            parts.add(Criteria.where("subject").regex("^" + Pattern.quote(query.subject().strip())));
        }
        if (query.from() != null || query.to() != null) {
            Criteria time = Criteria.where("time");
            if (query.from() != null) {
                time = time.gte(query.from());
            }
            if (query.to() != null) {
                time = time.lt(query.to());
            }
            parts.add(time);
        }
        parts.addAll(AuditFilters.of(query.more(), query.app()));
        return parts;
    }

    /**
     * The order of a search (orch.md decision 138): the column asked, then the newest first.
     *
     * @param query the search
     * @return the sort
     */
    static Sort order(AuditQuery query) {
        Sort.Direction direction = query.ascending() ? Sort.Direction.ASC : Sort.Direction.DESC;
        String column = query.sort() == null ? "time" : query.sort();
        List<Sort.Order> orders = new ArrayList<>();
        switch (column) {
            case "app", "subject", "actor", "trackingId" -> orders.add(new Sort.Order(direction, column));
            case "event" -> {
                orders.add(new Sort.Order(direction, "entity"));
                orders.add(new Sort.Order(direction, "action"));
            }
            default -> orders.add(new Sort.Order(direction, "time"));
        }
        if (!"time".equals(column) && orders.stream().noneMatch(o -> "time".equals(o.getProperty()))) {
            orders.add(Sort.Order.desc("time"));
        }
        orders.add(new Sort.Order(direction, "_id"));
        return Sort.by(orders);
    }

    private static void equal(List<Criteria> parts, String field, String value) {
        if (hasText(value)) {
            parts.add(Criteria.where(field).is(value.strip()));
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
