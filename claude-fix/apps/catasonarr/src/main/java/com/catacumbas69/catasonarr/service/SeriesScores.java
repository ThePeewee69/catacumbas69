package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catasonarr.quality.Qualities;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.Fields;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * What each series has on disk (orch.md decision 151): its files' custom format scores (the lowest and the average,
 * and how many files have each score), its files by quality, and how many are below the cutoff. Read from what each
 * file keeps (decision 149), counted by MongoDB: one group per series, score, quality and grade, never a whole file.
 */
@Service
public class SeriesScores {

    /**
     * How many files of a series have a score.
     *
     * @param score the score
     * @param files how many
     */
    public record ScoreCount(int score, int files) {
    }

    /**
     * How many files of a series have a quality.
     *
     * @param qualityId the quality
     * @param name its name
     * @param files how many
     */
    public record QualityCount(int qualityId, String name, int files) {
    }

    /**
     * One series.
     *
     * @param seriesId the series
     * @param title its title
     * @param sortTitle its sort title
     * @param qualityProfileId its profile
     * @param files its files
     * @param minScore its lowest score, {@code null} without files
     * @param averageScore its files' average score, {@code null} without files
     * @param cutoffUnmet its files below the cutoff
     * @param scores its files by score, highest first
     * @param qualities its files by quality, most first
     */
    public record SeriesScore(int seriesId, String title, String sortTitle, int qualityProfileId, int files,
                              Integer minScore, Double averageScore, int cutoffUnmet, List<ScoreCount> scores,
                              List<QualityCount> qualities) {
    }

    /**
     * One group as MongoDB counts it: a series' files with the same score, quality and grade.
     *
     * @param seriesId the series
     * @param score the score
     * @param qualityId the quality
     * @param cutoffNotMet below the cutoff
     * @param files how many
     */
    record Group(int seriesId, int score, int qualityId, boolean cutoffNotMet, int files) {
    }

    /**
     * A series as the list needs it.
     *
     * @param id the id
     * @param title its title
     * @param sortTitle its sort title
     * @param qualityProfileId its profile
     */
    record Light(int id, String title, String sortTitle, int qualityProfileId) {
    }

    private static final String FILES = "catasonarr_episodefiles";
    private static final String SERIES = "catasonarr_series";

    private final MongoTemplate mongo;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     */
    public SeriesScores(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    /**
     * The series asked for, by sort title.
     *
     * @param seriesId only this series, or {@code null}
     * @param profileId only the series of this profile, or {@code null}
     * @param qualityId only the series with a file of this quality, or {@code null}
     * @return each series' scores and qualities
     */
    public List<SeriesScore> scores(Integer seriesId, Integer profileId, Integer qualityId) {
        Query which = new Query().with(Sort.by("sortTitle"));
        if (seriesId != null) {
            which.addCriteria(Criteria.where("id").is(seriesId));
        }
        if (profileId != null) {
            which.addCriteria(Criteria.where("qualityProfileId").is(profileId));
        }
        which.fields().include("title", "sortTitle", "qualityProfileId");
        List<Light> series = mongo.find(which, Document.class, SERIES).stream()
                .map(d -> new Light(number(d.get("_id")), text(d.get("title")), text(d.get("sortTitle")),
                        number(d.get("qualityProfileId")))).toList();
        if (series.isEmpty()) {
            return List.of();
        }
        Criteria files = seriesId != null || profileId != null
                ? Criteria.where("seriesId").in(series.stream().map(Light::id).toList()) : new Criteria();
        Aggregation count = Aggregation.newAggregation(Aggregation.match(files),
                Aggregation.group(Fields.from(Fields.field("seriesId", "seriesId"),
                        Fields.field("score", "customFormatScore"), Fields.field("quality", "quality.quality._id"),
                        Fields.field("unmet", "cutoffNotMet"))).count().as("files"));
        List<Group> groups = mongo.aggregate(count, FILES, Document.class).getMappedResults().stream()
                .map(SeriesScores::group).toList();
        return summarize(series, groups, qualityId);
    }

    /**
     * Each series' summary from MongoDB's groups.
     *
     * @param series the series, in order
     * @param groups their files, grouped
     * @param qualityId only the series with a file of this quality, or {@code null}
     * @return the summaries, in the series' order
     */
    static List<SeriesScore> summarize(List<Light> series, List<Group> groups, Integer qualityId) {
        Map<Integer, List<Group>> bySeries = new LinkedHashMap<>();
        groups.forEach(g -> bySeries.computeIfAbsent(g.seriesId(), k -> new ArrayList<>()).add(g));
        List<SeriesScore> result = new ArrayList<>();
        for (Light s : series) {
            List<Group> mine = bySeries.getOrDefault(s.id(), List.of());
            if (qualityId != null && mine.stream().noneMatch(g -> g.qualityId() == qualityId)) {
                continue;
            }
            int files = mine.stream().mapToInt(Group::files).sum();
            Map<Integer, Integer> byScore = new TreeMap<>(Comparator.reverseOrder());
            Map<Integer, Integer> byQuality = new LinkedHashMap<>();
            long total = 0;
            int unmet = 0;
            for (Group g : mine) {
                byScore.merge(g.score(), g.files(), Integer::sum);
                byQuality.merge(g.qualityId(), g.files(), Integer::sum);
                total += (long) g.score() * g.files();
                unmet += g.cutoffNotMet() ? g.files() : 0;
            }
            List<ScoreCount> scores = byScore.entrySet().stream()
                    .map(e -> new ScoreCount(e.getKey(), e.getValue())).toList();
            List<QualityCount> qualities = byQuality.entrySet().stream()
                    .sorted(Map.Entry.<Integer, Integer>comparingByValue().reversed())
                    .map(e -> new QualityCount(e.getKey(), qualityName(e.getKey()), e.getValue())).toList();
            Integer min = scores.isEmpty() ? null : scores.get(scores.size() - 1).score();
            Double average = files == 0 ? null : Math.round(total * 10.0 / files) / 10.0;
            result.add(new SeriesScore(s.id(), s.title(), s.sortTitle(), s.qualityProfileId(), files, min, average,
                    unmet, scores, qualities));
        }
        return result;
    }

    private static Group group(Document d) {
        Document id = d.get("_id", Document.class);
        return new Group(number(id.get("seriesId")), number(id.get("score")), number(id.get("quality")),
                Boolean.TRUE.equals(id.get("unmet")), number(d.get("files")));
    }

    private static String qualityName(int id) {
        return Qualities.byId(id).map(q -> q.quality().name()).orElse("Unknown");
    }

    private static int number(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }

    private static String text(Object o) {
        return o == null ? "" : o.toString();
    }
}
