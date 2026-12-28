package com.catacumbas69.catasonarr.statistics;

import com.catacumbas69.catarr.model.Viewing;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * What was watched, and what was not (orch.md decision 217): plain sums over Tautulli's viewings.
 */
public final class WatchedUse {

    /** What a person's key starts with: Tautulli's id, or only a name. */
    static final String ID = "id:";
    static final String NAME = "name:";

    private WatchedUse() {
    }

    /**
     * What was watched in a day, a week or a month.
     *
     * @param start the day it starts on
     * @param seconds how long
     * @param viewings how many episodes
     */
    public record Part(LocalDate start, long seconds, int viewings) {
    }

    /**
     * How much a series was watched.
     *
     * @param seriesId the series in the library, or {@code null} when it is not in it
     * @param name the title in Plex
     * @param seconds how long
     * @param viewings how many episodes
     * @param others how many people watched it
     */
    public record Tally(Integer seriesId, String name, long seconds, int viewings, int others) {
    }

    /**
     * How much a person watched, and of what.
     *
     * @param key who it is, e.g. {@code id:3}
     * @param name the person's name
     * @param seconds how long
     * @param viewings how many episodes
     * @param others how many series
     * @param series each of them, the most watched first (orch.md decision 231)
     */
    public record Person(String key, String name, long seconds, int viewings, int others, List<Show> series) {
    }

    /**
     * How much a person watched of a series.
     *
     * @param seriesId the series in the library, or {@code null} when it is not in it
     * @param name the title in Plex
     * @param seconds how long
     * @param viewings how many episodes
     * @param last when the last one was started
     */
    public record Show(Integer seriesId, String name, long seconds, int viewings, Instant last) {
    }

    /**
     * What was watched in a period.
     *
     * @param seconds how long, in all
     * @param viewings how many episodes
     * @param parts over the time
     * @param series the most watched first
     * @param people who watched the most first
     */
    public record Watched(long seconds, int viewings, List<Part> parts, List<Tally> series, List<Person> people) {
    }

    /**
     * When a series was last watched.
     *
     * @param at when
     * @param person who
     */
    public record Last(Instant at, String person) {
    }

    /**
     * A series on the disk that nobody has watched for long.
     *
     * @param seriesId the series
     * @param bytes its files' sizes
     * @param files how many files
     * @param lastWatched when it was last watched, or {@code null} for never
     * @param lastPerson who watched it then, or {@code null}
     * @param since since when it waits: the last viewing, or the arrival of its last file
     */
    public record Waiting(int seriesId, long bytes, int files, Instant lastWatched, String lastPerson,
                          Instant since) {
    }

    /**
     * Adds up a period's viewings.
     *
     * @param viewings the viewings
     * @param period the period
     * @param find the library's series a title in Plex can be
     * @return the sums
     */
    public static Watched watched(List<Viewing> viewings, Period period, Function<String, Set<Integer>> find) {
        Map<LocalDate, long[]> parts = new LinkedHashMap<>();
        period.buckets().forEach(start -> parts.put(start, new long[2]));
        Map<String, Sum> series = new HashMap<>();
        Map<String, Sum> people = new HashMap<>();
        Map<String, Map<String, Sum>> shows = new HashMap<>();
        long seconds = 0;
        int count = 0;
        for (Viewing v : viewings) {
            if (!period.holds(v.startedAt())) {
                continue;
            }
            seconds += v.seconds();
            count++;
            long[] part = parts.get(period.bucketOf(v.startedAt()));
            part[0] += v.seconds();
            part[1]++;
            Integer id = only(find.apply(v.title()));
            String key = id == null ? "title:" + v.title() : "id:" + id;
            Sum all = series.computeIfAbsent(key, k -> new Sum(id, v.title()));
            all.add(v, person(v));
            people.computeIfAbsent(person(v), k -> new Sum(null, v.person())).add(v, key);
            shows.computeIfAbsent(person(v), k -> new HashMap<>())
                    .computeIfAbsent(key, k -> new Sum(id, all.name)).add(v, key);
        }
        return new Watched(seconds, count, parts.entrySet().stream()
                .map(e -> new Part(e.getKey(), e.getValue()[0], (int) e.getValue()[1])).toList(), sorted(series),
                people.entrySet().stream().map(e -> e.getValue().person(e.getKey(), shows.get(e.getKey()).values()))
                        .sorted(Comparator.comparingLong(Person::seconds).reversed().thenComparing(Person::name))
                        .toList());
    }

    /**
     * When each series of the library was last watched. A title that can be two of them counts for both: one that may
     * have been watched is not said to wait.
     *
     * @param viewings the viewings
     * @param find the library's series a title in Plex can be
     * @return the last viewing of each series watched
     */
    public static Map<Integer, Last> last(List<Viewing> viewings, Function<String, Set<Integer>> find) {
        Map<String, Last> byTitle = new HashMap<>();
        viewings.forEach(v -> byTitle.merge(v.title(), new Last(v.startedAt(), v.person()), WatchedUse::later));
        Map<Integer, Last> bySeries = new HashMap<>();
        byTitle.forEach((title, last) -> find.apply(title).forEach(id -> bySeries.merge(id, last, WatchedUse::later)));
        return bySeries;
    }

    /**
     * The series with files that nobody watched since a time, those that take the most first.
     *
     * @param files the episode files
     * @param last when each series was last watched
     * @param before the time
     * @return the series that wait
     */
    public static List<Waiting> waiting(List<SpaceUse.FileUse> files, Map<Integer, Last> last, Instant before) {
        Map<Integer, Instant> arrived = new HashMap<>();
        for (SpaceUse.FileUse f : files) {
            Instant added = f.added() == null ? Instant.EPOCH : f.added();
            arrived.merge(f.seriesId(), added, (a, b) -> a.isAfter(b) ? a : b);
        }
        List<Waiting> all = new ArrayList<>();
        for (SpaceUse.Use use : SpaceUse.by(files, f -> String.valueOf(f.seriesId()))) {
            int id = Integer.parseInt(use.key());
            Last seen = last.get(id);
            Instant since = seen == null ? arrived.get(id) : seen.at();
            if (since.isBefore(before)) {
                all.add(new Waiting(id, use.bytes(), use.files(), seen == null ? null : seen.at(),
                        seen == null ? null : seen.person(), since));
            }
        }
        return all;
    }

    /**
     * The one series a title is.
     *
     * @param found the series it can be
     * @return its id, or {@code null} when it is none or can be more than one
     */
    static Integer only(Set<Integer> found) {
        return found.size() == 1 ? found.iterator().next() : null;
    }

    private static Last later(Last a, Last b) {
        return a.at().isAfter(b.at()) ? a : b;
    }

    /**
     * Who watched something. Two people can have the same name; one can change theirs.
     *
     * @param v the viewing
     * @return Tautulli's id of the person, or the name when it has none, e.g. {@code id:3}, {@code name:Ana}
     */
    static String person(Viewing v) {
        return v.userId() == null || v.userId() == 0 ? NAME + v.person() : ID + v.userId();
    }

    private static List<Tally> sorted(Map<String, Sum> sums) {
        return sums.values().stream()
                .map(s -> new Tally(s.seriesId, s.name, s.seconds, s.viewings, s.others.size()))
                .sorted(Comparator.comparingLong(Tally::seconds).reversed().thenComparing(Tally::name)).toList();
    }

    /** A sum being made. */
    private static final class Sum {
        private final Integer seriesId;
        private final String name;
        private final Set<String> others = new HashSet<>();
        private long seconds;
        private int viewings;
        private Instant last = Instant.MIN;

        Sum(Integer seriesId, String name) {
            this.seriesId = seriesId;
            this.name = name;
        }

        void add(Viewing v, String other) {
            seconds += v.seconds();
            viewings++;
            others.add(other);
            last = v.startedAt().isAfter(last) ? v.startedAt() : last;
        }

        Person person(String key, Collection<Sum> shows) {
            return new Person(key, name, seconds, viewings, others.size(), shows.stream()
                    .map(s -> new Show(s.seriesId, s.name, s.seconds, s.viewings, s.last))
                    .sorted(Comparator.comparingLong(Show::seconds).reversed().thenComparing(Show::name)).toList());
        }
    }
}
