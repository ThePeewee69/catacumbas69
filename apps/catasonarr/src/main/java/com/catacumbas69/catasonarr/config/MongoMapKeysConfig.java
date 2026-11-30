package com.catacumbas69.catasonarr.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;

/**
 * Map keys with dots in MongoDB (orch.md decision 124): an indexer's settings keep Sonarr's field names, some of
 * them with a dot ({@code seedCriteria.seedRatio}), which Spring Data refuses as a map key. The dot is written as
 * {@link #DOT} and read back as a dot, so the code and the API keep Sonarr's names.
 */
@Configuration
public class MongoMapKeysConfig {

    /** What a dot in a map key is kept as: the full-width full stop, never in Sonarr's names. */
    public static final String DOT = "．";

    /**
     * Sets the replacement on the converter Spring Boot made.
     *
     * @param converter MongoDB's converter
     */
    public MongoMapKeysConfig(MappingMongoConverter converter) {
        converter.setMapKeyDotReplacement(DOT);
    }
}
