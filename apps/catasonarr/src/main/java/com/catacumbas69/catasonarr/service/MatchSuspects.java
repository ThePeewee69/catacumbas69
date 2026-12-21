package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.imdb.ImdbIds;
import com.catacumbas69.catasonarr.model.Season;
import com.catacumbas69.catasonarr.model.Series;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * The series that seem to be in another series' folder (orch.md decision 176): each rescan looks at the series'
 * folder; a folder with season folders the series does not have (a Season #22 for a series of two seasons), or with
 * many files that fit none of its episodes, is suspect. The Series page marks them (card, series' page, a filter) and
 * System → Health says how many there are; Fix match puts them right. Kept until the next rescan of the series.
 */
@Service
public class MatchSuspects {

    /** Where the suspects are kept: what the last rescan of each saw. */
    public static final String COLLECTION = "catasonarr_matchsuspects";

    /** A season folder's number: Season 1, Season #01, Season 01, Temporada 2, S03; Specials is 0. */
    static final Pattern SEASON_FOLDER = Pattern.compile("^(?:season|temporada|series|s)\\s*#?\\s*0*(\\d{1,4})$",
            Pattern.CASE_INSENSITIVE);

    /** The files that fit none of the episodes: at least this many, and at least a fifth of the folder's. */
    private static final int MANY = 3;
    private static final int SHARE = 5;
    private static final int EXAMPLES = 5;

    private static final Logger LOG = LoggerFactory.getLogger(MatchSuspects.class);

    /**
     * A suspect.
     *
     * @param seriesId the series
     * @param title its title
     * @param path its folder
     * @param seasonsNotInSeries season folders the series has no season for
     * @param notLinked files of the folder that fit none of its episodes
     * @param files the folder's video files
     * @param examples some of the files not linked
     * @param checkedAt when the rescan saw it
     */
    public record Suspect(int seriesId, String title, String path, List<Integer> seasonsNotInSeries, int notLinked,
                          int files, List<String> examples, Date checkedAt) {

        /**
         * Why it is suspect, in words.
         *
         * @return e.g. "Season folders 3, 4 and 22, which the series does not have"
         */
        public String why() {
            if (unrecognised()) {
                return notLinked + " of " + files + " files not recognised: their names hold no episode Catasonarr "
                        + "can read";
            }
            List<String> parts = new ArrayList<>();
            if (!seasonsNotInSeries.isEmpty()) {
                parts.add("season folder" + (seasonsNotInSeries.size() == 1 ? " " : "s ")
                        + seasonsNotInSeries.stream().map(String::valueOf).collect(Collectors.joining(", "))
                        + ", which the series does not have");
            }
            if (notLinked > 0) {
                parts.add(notLinked + " of " + files + " files fit none of its episodes");
            }
            return String.join("; ", parts);
        }

        /**
         * Whether the files that fit no episode are the series' own, only named in a way Catasonarr does not read
         * (orch.md decision 205): no season folder it lacks, and most of the files seen bear its name or its
         * folder's. Not another series' folder, then.
         *
         * @return {@code true} when they are its own
         */
        public boolean unrecognised() {
            if (!seasonsNotInSeries.isEmpty() || notLinked == 0 || examples.isEmpty()) {
                return false;
            }
            String series = ImdbIds.searchText(title);
            String folder = path == null ? "" : ImdbIds.searchText(Path.of(path).getFileName() == null ? path
                    : Path.of(path).getFileName().toString());
            long own = examples.stream().map(ImdbIds::searchText)
                    .filter(name -> !series.isEmpty() && (" " + name + " ").contains(" " + series + " ")
                            || !folder.isEmpty() && (" " + name + " ").contains(" " + folder + " "))
                    .count();
            return own * 2 > examples.size();
        }
    }

    private final MongoTemplate mongo;
    private final Clock clock;

    /**
     * Creates the suspects.
     *
     * @param mongo MongoDB
     * @param clock the time
     */
    public MatchSuspects(MongoTemplate mongo, Clock clock) {
        this.mongo = mongo;
        this.clock = clock;
    }

    /**
     * What a rescan saw of a series' folder: kept as a suspect, or forgotten when it fits.
     *
     * @param series the series
     * @param files the folder's video files
     * @param notLinked the files that fit none of its episodes, relative to the folder
     */
    public void seen(Series series, int files, List<String> notLinked) {
        try {
            List<Integer> foreign = seasonsNotInSeries(series);
            boolean many = notLinked.size() >= MANY && notLinked.size() * SHARE >= files;
            Query one = Query.query(Criteria.where("_id").is(series.id()));
            if (foreign.isEmpty() && !many) {
                mongo.remove(one, COLLECTION);
                return;
            }
            Document d = new Document("_id", series.id()).append("title", series.title())
                    .append("path", series.path()).append("seasonsNotInSeries", foreign)
                    .append("notLinked", notLinked.size()).append("files", files)
                    .append("examples", notLinked.stream().limit(EXAMPLES).toList())
                    .append("checkedAt", Date.from(clock.instant()));
            mongo.save(d, COLLECTION);
        } catch (RuntimeException e) {
            LOG.debug("Suspect of {} not kept: {}", series.title(), e.getMessage());
        }
    }

    /**
     * Forgets a series: it left the library, or a Fix match gave it its folder.
     *
     * @param seriesId the series
     */
    public void forget(int seriesId) {
        try {
            mongo.remove(Query.query(Criteria.where("_id").is(seriesId)), COLLECTION);
        } catch (RuntimeException e) {
            LOG.debug("Suspect {} not forgotten: {}", seriesId, e.getMessage());
        }
    }

    /**
     * The suspects of the series still in the library, by title.
     *
     * @param library the series' ids now
     * @return the suspects
     */
    public List<Suspect> list(Set<Integer> library) {
        List<Suspect> out = new ArrayList<>();
        for (Document d : mongo.findAll(Document.class, COLLECTION)) {
            int id = d.get("_id") instanceof Number n ? n.intValue() : -1;
            if (!library.contains(id)) {
                continue;
            }
            out.add(new Suspect(id, d.getString("title"), d.getString("path"), ints(d.get("seasonsNotInSeries")),
                    d.get("notLinked") instanceof Number n ? n.intValue() : 0,
                    d.get("files") instanceof Number n ? n.intValue() : 0, strings(d.get("examples")),
                    d.getDate("checkedAt")));
        }
        out.sort((a, b) -> String.valueOf(a.title()).compareToIgnoreCase(String.valueOf(b.title())));
        return out;
    }

    /** The season folders of the series' folder whose number the series has no season for. */
    static List<Integer> seasonsNotInSeries(Series series) {
        if (series.path() == null) {
            return List.of();
        }
        Path folder = Path.of(series.path());
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        Set<Integer> has = series.seasons() == null ? Set.of()
                : series.seasons().stream().map(Season::seasonNumber).collect(Collectors.toSet());
        Set<Integer> foreign = new TreeSet<>();
        try (Stream<Path> dirs = Files.list(folder)) {
            dirs.filter(Files::isDirectory).map(p -> seasonNumber(p.getFileName().toString()))
                    .filter(n -> n != null && !has.contains(n)).forEach(foreign::add);
        } catch (IOException e) {
            return List.of();
        }
        return List.copyOf(foreign);
    }

    /**
     * A season folder's number, 0 for the specials, or {@code null} when the name is no season's.
     *
     * @param name the folder's name, e.g. {@code Season #1}
     * @return its season
     */
    public static Integer seasonNumber(String name) {
        if ("specials".equalsIgnoreCase(name.trim())) {
            return 0;
        }
        Matcher m = SEASON_FOLDER.matcher(name.trim());
        return m.matches() ? Integer.valueOf(m.group(1)) : null;
    }

    private static String names(List<Suspect> suspects) {
        return suspects.stream().limit(EXAMPLES).map(Suspect::title).collect(Collectors.joining(", "))
                + (suspects.size() > EXAMPLES ? ", …" : "");
    }

    private static List<Integer> ints(Object o) {
        return o instanceof List<?> l ? l.stream().filter(Number.class::isInstance).map(n -> ((Number) n).intValue())
                .toList() : List.of();
    }

    private static List<String> strings(Object o) {
        return o instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of();
    }

    /**
     * Sonarr's health checks Catasonarr has: one for the suspects, when there are.
     *
     * @param library the series' ids now
     * @return Sonarr's {@code HealthResource}s
     */
    public List<Map<String, Object>> health(Set<Integer> library) {
        List<Suspect> suspects = list(library);
        if (suspects.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> checks = new ArrayList<>();
        List<Suspect> other = suspects.stream().filter(s -> !s.unrecognised()).toList();
        List<Suspect> unread = suspects.stream().filter(Suspect::unrecognised).toList();
        if (!other.isEmpty()) {
            checks.add(Map.of("id", 1, "source", "SeriesFolderMatchCheck", "type", "warning",
                    "message", other.size() + " series may be in another series' folder: " + names(other)
                            + ". Fix match puts them right.", "wikiUrl", "#/library-check"));
        }
        if (!unread.isEmpty()) {
            // Orch.md decision 205: their own files, named in a way Catasonarr does not read
            checks.add(Map.of("id", 2, "source", "SeriesFilesNotRecognisedCheck", "type", "warning",
                    "message", unread.size() + " series have files not recognised: " + names(unread)
                            + ". Their names hold no episode Catasonarr can read.", "wikiUrl", "#/library-check"));
        }
        return checks;
    }
}
