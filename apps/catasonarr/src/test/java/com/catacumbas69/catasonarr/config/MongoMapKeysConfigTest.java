package com.catacumbas69.catasonarr.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catasonarr.model.Indexer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;

class MongoMapKeysConfigTest {

    @Test
    void anIndexersSettingWithADot_isKeptAndReadBackWithItsDot() {
        MongoMappingContext context = new MongoMappingContext();
        context.afterPropertiesSet();
        MappingMongoConverter converter = new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, context);
        converter.afterPropertiesSet();
        new MongoMapKeysConfig(converter);
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("baseUrl", "http://prowlarr.catacumbas69.com:8080/prowlarr/1/");
        settings.put("seedCriteria.seedRatio", 1.5);
        Indexer indexer = new Indexer(1, "Knaben (Prowlarr)", "Torznab", settings, true, true, true, 25, 0, 0,
                Set.of());

        Document document = new Document();
        converter.write(indexer, document);
        Indexer back = converter.read(Indexer.class, document);

        assertThat(((Document) document.get("settings")).keySet())
                .contains("seedCriteria" + MongoMapKeysConfig.DOT + "seedRatio")
                .doesNotContain("seedCriteria.seedRatio");
        assertThat(back.settings()).containsEntry("seedCriteria.seedRatio", 1.5);
    }
}
