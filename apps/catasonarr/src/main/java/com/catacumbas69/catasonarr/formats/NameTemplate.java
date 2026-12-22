package com.catacumbas69.catasonarr.formats;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A file name format written with tags (orch.md decision 209), e.g. {@code {series} - {season}x{absolute} - {title}},
 * made into an expression that reads names.
 *
 * <p>How it reads: the text between the tags is matched in any case; a run of spaces, dots, underscores and dashes
 * matches any such run ({@code " - "} matches {@code " - "}, {@code "."} or {@code "_-_"}); the name's video
 * extension is left out; after the last tag, anything may follow a separator ({@code .720p.WEB-DL}), unless the format
 * ends with a text tag, which then reads to the end.
 */
public final class NameTemplate {

    /** The longest format. */
    public static final int LONGEST = 200;

    private static final Pattern TAG = Pattern.compile("\\{([^{}]*)}");
    private static final String SEPARATORS = " ._-";
    private static final String AFTER = "(?:[ ._\\-\\[(].*)?";
    private static final int MOST_EPISODES = 50;

    private final String template;
    private final Pattern pattern;
    private final Set<String> tags;

    private NameTemplate(String template, Pattern pattern, Set<String> tags) {
        this.template = template;
        this.pattern = pattern;
        this.tags = tags;
    }

    /**
     * Makes a format into its expression.
     *
     * @param template the format, e.g. {@code {series} - {season}x{absolute} - {title}}
     * @return the format, ready to read names
     * @throws IllegalArgumentException with what is wrong: an unknown tag, one written twice, no tag that finds the
     *                                  episode, two text tags side by side...
     */
    public static NameTemplate compile(String template) {
        if (template == null || template.isBlank()) {
            throw new IllegalArgumentException("Write the format, with its tags, e.g. {series} - {season}x{episode}");
        }
        if (template.length() > LONGEST) {
            throw new IllegalArgumentException("A format has at most " + LONGEST + " characters");
        }
        List<Object> parts = parts(template.strip());
        Set<String> tags = new LinkedHashSet<>();
        StringBuilder regex = new StringBuilder("^");
        NameTags.Tag previous = null;
        for (int i = 0; i < parts.size(); i++) {
            Object part = parts.get(i);
            if (part instanceof String text) {
                regex.append(literal(text));
                previous = null;
                continue;
            }
            NameTags.Tag tag = (NameTags.Tag) part;
            if (!tag.repeatable() && !tags.add(tag.name())) {
                throw new IllegalArgumentException("{" + tag.name() + "} is written more than once");
            }
            if (previous != null && NameTags.TEXT.equals(previous.kind()) && NameTags.TEXT.equals(tag.kind())) {
                throw new IllegalArgumentException("{" + previous.name() + "}{" + tag.name() + "}: two text tags need"
                        + " something between them");
            }
            boolean last = i == parts.size() - 1;
            regex.append(last && NameTags.TEXT.equals(tag.kind()) ? greedy(tag) : tag.expression());
            previous = tag;
        }
        check(tags);
        Object end = parts.get(parts.size() - 1);
        boolean endsWithText = end instanceof NameTags.Tag t && NameTags.TEXT.equals(t.kind());
        regex.append(endsWithText ? "" : AFTER).append('$');
        return new NameTemplate(template.strip(), Pattern.compile(regex.toString(),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE), tags);
    }

    private static List<Object> parts(String template) {
        List<Object> parts = new ArrayList<>();
        Matcher m = TAG.matcher(template);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) {
                parts.add(template.substring(last, m.start()));
            }
            String name = m.group(1).strip();
            parts.add(NameTags.byName(name).orElseThrow(() -> new IllegalArgumentException(
                    "{" + name + "} is no tag: see the tags available")));
            last = m.end();
        }
        if (last < template.length()) {
            parts.add(template.substring(last));
        }
        String rest = String.join("", parts.stream().filter(String.class::isInstance).map(String.class::cast)
                .toList());
        if (rest.indexOf('{') >= 0 || rest.indexOf('}') >= 0) {
            throw new IllegalArgumentException("A brace without its pair: tags are written {season}");
        }
        return parts;
    }

    private static void check(Set<String> tags) {
        boolean parts = tags.contains("airyear") || tags.contains("airmonth") || tags.contains("airday");
        if (parts && !(tags.contains("airyear") && tags.contains("airmonth") && tags.contains("airday"))) {
            throw new IllegalArgumentException("A date in parts needs {airyear}, {airmonth} and {airday}");
        }
        if (parts && tags.contains("date")) {
            throw new IllegalArgumentException("{date} or {airyear}, {airmonth} and {airday}: not both");
        }
        if (!(tags.contains("episode") || tags.contains("absolute") || tags.contains("date") || parts)) {
            throw new IllegalArgumentException("A format needs what finds the episode: {episode}, {absolute} or"
                    + " {date}");
        }
        if (tags.contains("lastepisode") && !tags.contains("episode")) {
            throw new IllegalArgumentException("{lastepisode} goes with {episode}");
        }
        if (tags.contains("lastabsolute") && !tags.contains("absolute")) {
            throw new IllegalArgumentException("{lastabsolute} goes with {absolute}");
        }
        if (tags.contains("episode") && tags.contains("absolute")) {
            throw new IllegalArgumentException("{episode} or {absolute}: one number finds the episode");
        }
    }

    private static String greedy(NameTags.Tag tag) {
        return tag.expression().replace(".+?", ".+").replace(".*?", ".*");
    }

    private static String literal(String text) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (SEPARATORS.indexOf(c) >= 0) {
                while (i < text.length() && SEPARATORS.indexOf(text.charAt(i)) >= 0) {
                    i++;
                }
                out.append("[ ._\\-]+");
                continue;
            }
            out.append(Character.isLetterOrDigit(c) ? String.valueOf(c) : Pattern.quote(String.valueOf(c)));
            i++;
        }
        return out.toString();
    }

    /**
     * The format as written.
     *
     * @return the format
     */
    public String template() {
        return template;
    }

    /**
     * The tags it is written with.
     *
     * @return their names, e.g. {@code series}, {@code season}
     */
    public Set<String> tags() {
        return tags;
    }

    /**
     * The expression it is made into, for the curious.
     *
     * @return the expression
     */
    public String expression() {
        return pattern.pattern();
    }

    /**
     * Reads a name.
     *
     * @param name a file's name (its folders and video extension left out) or a release's title
     * @return what each tag read, if the name is in this format and its numbers make sense
     */
    public Optional<Reading> read(String name) {
        if (name == null) {
            return Optional.empty();
        }
        Matcher m = pattern.matcher(name);
        if (!m.matches()) {
            return Optional.empty();
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (String tag : tags) {
            if ("date".equals(tag)) {
                values.put("airyear", m.group("airyear"));
                values.put("airmonth", m.group("airmonth"));
                values.put("airday", m.group("airday"));
            } else if (!"any".equals(tag)) {
                values.put(tag, m.group(tag).strip());
            }
        }
        Reading reading = new Reading(values);
        return reading.valid() ? Optional.of(reading) : Optional.empty();
    }

    /**
     * What a format read in a name.
     *
     * @param values each tag's text, e.g. {@code season} → {@code 2}; a date's in {@code airyear}, {@code airmonth}
     *               and {@code airday}
     */
    public record Reading(Map<String, String> values) {

        /**
         * The series' title it read.
         *
         * @return the title, or {@code null} without {@code {series}}
         */
        public String series() {
            return values.get("series");
        }

        /**
         * The episode's title it read.
         *
         * @return the title, or {@code null} without {@code {title}}
         */
        public String title() {
            return values.get("title");
        }

        /**
         * The release group it read.
         *
         * @return the group, or {@code null} without {@code {group}}
         */
        public String group() {
            return values.get("group");
        }

        /**
         * The season it read.
         *
         * @return the season, or {@code null} without {@code {season}}
         */
        public Integer season() {
            return number("season");
        }

        /**
         * The episodes in the season it read: one, or a range with {@code {lastepisode}}.
         *
         * @return their numbers, none without {@code {episode}}
         */
        public int[] episodes() {
            return range("episode", "lastepisode");
        }

        /**
         * The episodes in the whole series it read: one, or a range with {@code {lastabsolute}}.
         *
         * @return their numbers, none without {@code {absolute}}
         */
        public int[] absolutes() {
            return range("absolute", "lastabsolute");
        }

        /**
         * The air date it read.
         *
         * @return {@code yyyy-MM-dd}, or {@code null} without a date
         */
        public String airDate() {
            Integer year = number("airyear");
            Integer month = number("airmonth");
            Integer day = number("airday");
            if (year == null || month == null || day == null) {
                return null;
            }
            try {
                return LocalDate.of(year, month, day).toString();
            } catch (DateTimeException e) {
                return null;
            }
        }

        boolean valid() {
            boolean dated = values.containsKey("airyear");
            if (dated && airDate() == null) {
                return false;
            }
            return dated || episodes().length > 0 || absolutes().length > 0;
        }

        private Integer number(String tag) {
            String value = values.get(tag);
            if (value == null) {
                return null;
            }
            try {
                return Integer.valueOf(value);
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private int[] range(String first, String last) {
            Integer from = number(first);
            if (from == null) {
                return new int[0];
            }
            Integer to = number(last);
            if (to == null || to.equals(from)) {
                return new int[] {from};
            }
            if (to < from || to - from >= MOST_EPISODES) {
                return new int[0];
            }
            int[] numbers = new int[to - from + 1];
            for (int i = 0; i < numbers.length; i++) {
                numbers[i] = from + i;
            }
            return numbers;
        }

        /**
         * What it read, in words, for the test of a format.
         *
         * @return e.g. {@code season 2, number in the series 19}
         */
        public String describe() {
            List<String> said = new ArrayList<>();
            values.forEach((k, v) -> said.add(k.toLowerCase(Locale.ROOT) + " " + v));
            return String.join(", ", said);
        }
    }
}
