package com.catacumbas69.catasonarr.statistics;

import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.parser.Parser;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the library's series by the title Plex gives them (orch.md decision 217): the title, then the other titles;
 * a year in brackets at its end tells two of the same name apart.
 */
final class SeriesFinder {

    private static final Pattern YEAR = Pattern.compile("^(.+?)\\s*\\((\\d{4})\\)$");

    private final Map<String, Set<Integer>> byTitle = new HashMap<>();
    private final Map<String, Set<Integer>> byOther = new HashMap<>();
    private final Map<Integer, Integer> years = new HashMap<>();

    SeriesFinder(Collection<Series> library) {
        for (Series s : library) {
            years.put(s.id(), s.year());
            add(byTitle, s.title(), s.id());
            if (s.alternateTitles() != null) {
                s.alternateTitles().forEach(a -> add(byOther, a.title(), s.id()));
            }
            if (s.titles() != null) {
                add(byOther, s.titles().original(), s.id());
                add(byOther, s.titles().portuguese(), s.id());
                add(byOther, s.titles().english(), s.id());
                add(byOther, s.titles().tvmaze(), s.id());
            }
        }
    }

    /**
     * The series a title can be.
     *
     * @param title as Plex gives it
     * @return their ids: none, one, or more when the title does not tell them apart
     */
    Set<Integer> find(String title) {
        Matcher m = YEAR.matcher(title == null ? "" : title.strip());
        if (m.matches()) {
            int year = Integer.parseInt(m.group(2));
            Set<Integer> named = new TreeSet<>(named(m.group(1)));
            named.removeIf(id -> years.get(id) != year);
            if (!named.isEmpty()) {
                return named;
            }
        }
        return named(title);
    }

    private Set<Integer> named(String title) {
        String clean = title == null ? "" : Parser.cleanSeriesTitle(title);
        Set<Integer> found = byTitle.getOrDefault(clean, Set.of());
        return found.isEmpty() ? byOther.getOrDefault(clean, Set.of()) : found;
    }

    private static void add(Map<String, Set<Integer>> index, String title, int id) {
        String clean = title == null ? "" : Parser.cleanSeriesTitle(title);
        if (!clean.isEmpty()) {
            index.computeIfAbsent(clean, k -> new TreeSet<>()).add(id);
        }
    }
}
