package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.model.SeriesTitles;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Which of a series' names it goes by (orch.md decision 146): {@code original}, {@code portuguese},
 * {@code english} or {@code tvmaze}. The name chosen is its title everywhere: the pages, Sonarr's API, its folder and
 * its files. A name that is not known falls back to TVmaze's, and the page says so. A new series goes by its original
 * name; one added before the choice existed keeps TVmaze's. Releases are still found and recognised by every name.
 */
public final class SeriesNames {

    /** The original name. */
    public static final String ORIGINAL = "original";
    /** The name in Portugal. */
    public static final String PORTUGUESE = "portuguese";
    /** The name in English. */
    public static final String ENGLISH = "english";
    /** TVmaze's name. */
    public static final String TVMAZE = "tvmaze";
    /** Every choice. */
    public static final Set<String> CHOICES = Set.of(ORIGINAL, PORTUGUESE, ENGLISH, TVMAZE);

    private SeriesNames() {
    }

    /**
     * A series' choice, TVmaze's for one added before choices existed.
     *
     * @param series the series
     * @return the choice
     */
    public static String choice(Series series) {
        return series.titleChoice() == null ? TVMAZE : series.titleChoice();
    }

    /**
     * The name a choice gives.
     *
     * @param titles the names, or {@code null}
     * @param choice the choice
     * @param fallback the name when the one chosen is not known (the series' title until now)
     * @return the name
     */
    public static String title(SeriesTitles titles, String choice, String fallback) {
        String chosen = named(titles, choice);
        if (chosen != null) {
            return chosen;
        }
        if (titles != null && !blank(titles.tvmaze())) {
            return titles.tvmaze();
        }
        return fallback;
    }

    /**
     * The name of a choice, if known.
     *
     * @param titles the names, or {@code null}
     * @param choice the choice
     * @return the name, or {@code null}
     */
    public static String named(SeriesTitles titles, String choice) {
        if (titles == null || choice == null) {
            return null;
        }
        String name = switch (choice) {
            case ORIGINAL -> titles.original();
            case PORTUGUESE -> titles.portuguese();
            case ENGLISH -> titles.english();
            default -> titles.tvmaze();
        };
        return blank(name) ? null : name;
    }

    /**
     * New names, each kept from before when not given now.
     *
     * @param now the names read now, or {@code null}
     * @param before the names before, or {@code null}
     * @return the names
     */
    public static SeriesTitles merge(SeriesTitles now, SeriesTitles before) {
        if (before == null) {
            return now;
        }
        if (now == null) {
            return before;
        }
        return new SeriesTitles(or(now.tvmaze(), before.tvmaze()), or(now.original(), before.original()),
                or(now.portuguese(), before.portuguese()), or(now.english(), before.english()));
    }

    /**
     * What the indexers are asked for, one after the other until one finds releases: the titles saved for its
     * searches first (orch.md decision 181), then every name a series is known by, the one it goes by first.
     *
     * @param series the series
     * @return its names, without repeats
     */
    public static List<String> searchTitles(Series series) {
        Set<String> names = new LinkedHashSet<>();
        if (series.searchTerms() != null) {
            series.searchTerms().forEach(term -> add(names, term));
        }
        knownTitles(series).forEach(name -> add(names, name));
        return new ArrayList<>(names);
    }

    /**
     * Every name a series is known by, the one it goes by first (not the titles saved for its searches).
     *
     * @param series the series
     * @return its names, without repeats
     */
    public static List<String> knownTitles(Series series) {
        Set<String> names = new LinkedHashSet<>();
        add(names, series.title());
        SeriesTitles t = series.titles();
        if (t != null) {
            add(names, t.original());
            add(names, t.english());
            add(names, t.tvmaze());
        }
        return new ArrayList<>(names);
    }

    /**
     * A title the interactive search offers to search by (orch.md decision 181).
     *
     * @param title the title
     * @param kind {@code saved} (saved for its searches), {@code goesBy}, {@code original}, {@code portuguese},
     *     {@code english}, {@code tvmaze} or {@code alternate} (TVmaze's other names)
     */
    public record Choice(String title, String kind) {
    }

    /**
     * Every title of a series to search by, each once: those saved for its searches first, then the one it goes by,
     * its other names and TVmaze's alternative titles.
     *
     * @param series the series
     * @return the titles
     */
    public static List<Choice> choices(Series series) {
        Map<String, Choice> out = new LinkedHashMap<>();
        if (series.searchTerms() != null) {
            series.searchTerms().forEach(term -> choice(out, term, "saved"));
        }
        choice(out, series.title(), "goesBy");
        SeriesTitles t = series.titles();
        if (t != null) {
            choice(out, t.original(), ORIGINAL);
            choice(out, t.portuguese(), PORTUGUESE);
            choice(out, t.english(), ENGLISH);
            choice(out, t.tvmaze(), TVMAZE);
        }
        if (series.alternateTitles() != null) {
            series.alternateTitles().forEach(a -> choice(out, a.title(), "alternate"));
        }
        return new ArrayList<>(out.values());
    }

    private static void choice(Map<String, Choice> out, String title, String kind) {
        if (!blank(title)) {
            out.putIfAbsent(title.strip().toLowerCase(Locale.ROOT), new Choice(title.strip(), kind));
        }
    }

    /**
     * Every name of a series, to recognise it in a release's name; the titles saved for its searches are not
     * (orch.md decision 181).
     *
     * @param series the series
     * @return its names
     */
    public static List<String> allTitles(Series series) {
        List<String> names = new ArrayList<>(knownTitles(series));
        SeriesTitles t = series.titles();
        if (t != null && !blank(t.portuguese()) && !names.contains(t.portuguese())) {
            names.add(t.portuguese());
        }
        return names;
    }

    /**
     * Whether a name is in the Latin alphabet (letters of other scripts make it not).
     *
     * @param name the name
     * @return {@code true} when every letter is Latin
     */
    public static boolean latin(String name) {
        if (name == null) {
            return false;
        }
        return name.codePoints().filter(Character::isLetter)
                .allMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN);
    }

    private static void add(Set<String> names, String name) {
        if (!blank(name) && names.stream().noneMatch(n -> n.toLowerCase(Locale.ROOT)
                .equals(name.toLowerCase(Locale.ROOT)))) {
            names.add(name);
        }
    }

    private static String or(String value, String fallback) {
        return blank(value) ? fallback : value;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
