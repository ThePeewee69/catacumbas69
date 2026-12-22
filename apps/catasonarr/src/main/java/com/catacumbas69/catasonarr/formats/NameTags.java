package com.catacumbas69.catasonarr.formats;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The tags a file name format is written with (orch.md decision 209), such as {@code {season}x{absolute}}: what each
 * reads, as an expression, and what it means. Settings → Media → File name formats lists them.
 */
public final class NameTags {

    /** Text: the series' title, the episode's, the quality, anything. */
    public static final String TEXT = "text";

    /** A number or a date: what finds the episode. */
    public static final String NUMBER = "number";

    /**
     * A tag.
     *
     * @param name its name, written in braces, e.g. {@code season}
     * @param kind {@link #TEXT} or {@link #NUMBER}
     * @param expression what it reads; its groups are named as the tag (the date's are {@code airyear},
     *                   {@code airmonth} and {@code airday})
     * @param description what it means
     * @param example what it reads in a name
     * @param repeatable whether it may be written more than once (only {@code {any}})
     */
    public record Tag(String name, String kind, String expression, String description, String example,
                      boolean repeatable) {
    }

    private static final String YEAR = "(?:19|20)\\d{2}";
    private static final String MONTH = "0?[1-9]|1[0-2]";
    private static final String DAY = "0?[1-9]|[12]\\d|3[01]";

    /** Every tag, in the order they are listed. */
    public static final List<Tag> ALL = List.of(
            new Tag("series", TEXT, "(?<series>.+?)", "The series' title, as the name writes it", "Carnivale",
                    false),
            new Tag("year", NUMBER, "(?<year>" + YEAR + ")", "A year, such as the series' after its title", "2003",
                    false),
            new Tag("season", NUMBER, "(?<season>\\d{1,4})", "The season's number. Without it, a file's season is"
                    + " its folder's (Season 2, Season #02)", "2", false),
            new Tag("episode", NUMBER, "(?<episode>\\d{1,4})", "The episode's number in its season", "07", false),
            new Tag("lastepisode", NUMBER, "(?<lastepisode>\\d{1,4})", "The last episode of several in one file, in"
                    + " the season (with {episode})", "08", false),
            new Tag("absolute", NUMBER, "(?<absolute>\\d{1,4})", "The episode's number in the whole series, counting"
                    + " the seasons before (the 19th of the series)", "19", false),
            new Tag("lastabsolute", NUMBER, "(?<lastabsolute>\\d{1,4})", "The last episode of several in one file,"
                    + " in the whole series (with {absolute})", "20", false),
            new Tag("date", NUMBER, "(?<airyear>" + YEAR + ")(?<airsep>[-._ ]?)(?<airmonth>0[1-9]|1[0-2])\\k<airsep>"
                    + "(?<airday>0[1-9]|[12]\\d|3[01])", "The air date, year first: 2005-02-20, 2005.02.20,"
                    + " 20050220", "2005-02-20", false),
            new Tag("airyear", NUMBER, "(?<airyear>" + YEAR + ")", "The air date's year, for a date in another"
                    + " order (with {airmonth} and {airday})", "2005", false),
            new Tag("airmonth", NUMBER, "(?<airmonth>" + MONTH + ")", "The air date's month", "02", false),
            new Tag("airday", NUMBER, "(?<airday>" + DAY + ")", "The air date's day", "20", false),
            new Tag("title", TEXT, "(?<title>.+?)", "The episode's title, as the name writes it (shown, not used to"
                    + " find the episode)", "Damascus", false),
            new Tag("quality", TEXT, "(?<quality>.+?)", "The quality, as the name writes it (the quality is read"
                    + " from the whole name anyway)", "720p.WEB-DL", false),
            new Tag("group", TEXT, "(?<group>[A-Za-z0-9]+)", "The release group", "DEFLATE", false),
            new Tag("any", TEXT, ".*?", "Any text, not kept: what changes from one file to the next", "INTERNAL",
                    true));

    private NameTags() {
    }

    /**
     * A tag by its name.
     *
     * @param name its name, in any case, without braces
     * @return the tag, if there is one
     */
    public static Optional<Tag> byName(String name) {
        String wanted = name.toLowerCase(Locale.ROOT);
        return ALL.stream().filter(t -> t.name().equals(wanted)).findFirst();
    }
}
