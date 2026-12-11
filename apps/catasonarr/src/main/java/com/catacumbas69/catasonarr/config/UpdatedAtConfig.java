package com.catacumbas69.catasonarr.config;

import com.mongodb.client.result.UpdateResult;
import java.time.Clock;
import java.util.Date;
import org.bson.Document;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.mapping.event.AbstractMongoEventListener;
import org.springframework.data.mongodb.core.mapping.event.BeforeSaveEvent;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.core.query.UpdateDefinition;
import org.springframework.lang.Nullable;

/**
 * When each record last changed (orch.md decision 171), so loading a backup keeps what changed after it was made:
 * every document saved or inserted, and every update, gets {@code updatedAt}, here, for every collection at once.
 * The records do not carry it: Spring Data leaves a field it does not map alone when reading. What the backup's
 * load writes itself goes straight to the driver, untouched, so it keeps the backup's own {@code updatedAt}.
 * Records written before this have none, and count as older than any backup.
 */
@Configuration
public class UpdatedAtConfig {

    /** The field. */
    public static final String FIELD = "updatedAt";

    /**
     * MongoDB's template, with {@code updatedAt} on every update (Spring Boot's own is not made when this one is).
     *
     * @param factory the database
     * @param converter the converter Spring Boot made
     * @param clock the time
     * @return the template
     */
    @Bean
    public MongoTemplate mongoTemplate(MongoDatabaseFactory factory, MongoConverter converter, Clock clock) {
        return new StampingMongoTemplate(factory, converter, clock);
    }

    /**
     * {@code updatedAt} on every document saved or inserted.
     *
     * @param clock the time
     * @return the listener
     */
    @Bean
    public AbstractMongoEventListener<Object> updatedAtOnSave(Clock clock) {
        return new AbstractMongoEventListener<>() {
            @Override
            public void onBeforeSave(BeforeSaveEvent<Object> event) {
                Document document = event.getDocument();
                if (document != null) {
                    document.put(FIELD, Date.from(clock.instant()));
                }
            }
        };
    }

    /**
     * The template that adds {@code updatedAt} to every update, unless the update sets it itself or filters arrays
     * (none does).
     */
    static final class StampingMongoTemplate extends MongoTemplate {

        private final Clock clock;

        StampingMongoTemplate(MongoDatabaseFactory factory, MongoConverter converter, Clock clock) {
            super(factory, converter);
            this.clock = clock;
        }

        @Override
        protected UpdateResult doUpdate(String collectionName, Query query, UpdateDefinition update,
                                        @Nullable Class<?> entityClass, boolean upsert, boolean multi) {
            return super.doUpdate(collectionName, query, stamped(update, clock), entityClass, upsert, multi);
        }

        /**
         * A copy of the update with {@code updatedAt} set; a pipeline update, or one that sets it, as it is. Each
         * operator's fields are copied too: {@code getUpdateObject()} shares them, and {@code set} adds to them.
         */
        static UpdateDefinition stamped(UpdateDefinition update, Clock clock) {
            if (!(update instanceof Update u) || u.modifies(FIELD) || u.hasArrayFilters()) {
                return update;
            }
            Document copy = new Document();
            u.getUpdateObject().forEach((operator, fields) ->
                    copy.put(operator, fields instanceof Document d ? new Document(d) : fields));
            return Update.fromDocument(copy).set(FIELD, Date.from(clock.instant()));
        }
    }
}
