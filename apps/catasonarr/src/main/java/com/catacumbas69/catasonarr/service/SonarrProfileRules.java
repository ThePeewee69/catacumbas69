package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.ProfileRules;
import com.catacumbas69.catasonarr.controller.SonarrResources;
import com.catacumbas69.catasonarr.model.Series;
import java.util.Set;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

/**
 * Catasonarr's answers to catarr's quality profiles (orch.md decision 180): a profile a series uses may not be
 * deleted; the conditions are Sonarr's; when the grading changes, the Wanted is told (decision 149).
 */
@Component
public class SonarrProfileRules implements ProfileRules {

    private final MongoTemplate mongo;
    private final CatarrEvents events;

    /**
     * Creates the rules.
     *
     * @param mongo MongoDB
     * @param events events, to tell the Wanted
     */
    public SonarrProfileRules(MongoTemplate mongo, CatarrEvents events) {
        this.mongo = mongo;
        this.events = events;
    }

    @Override
    public boolean profileInUse(int profileId) {
        return mongo.exists(Query.query(Criteria.where("qualityProfileId").is(profileId)), Series.class);
    }

    @Override
    public boolean knownCondition(String implementation) {
        return SonarrResources.knownCondition(implementation);
    }

    @Override
    public void gradingChanged(String reason, Set<Integer> profileIds, String subject, String actor) {
        events.tell(WantedStale.profiles(reason, profileIds, subject, actor));
    }
}
