package com.catacumbas69.catarr.imdb;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** IMDb's ids ({@code tt0944947}) and the text a title is searched by. */
public final class ImdbIds {

    private static final Pattern ID = Pattern.compile("tt(\\d{1,10})");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NOT_WORD = Pattern.compile("[^a-z0-9]+");

    private ImdbIds() {
    }

    /**
     * The number in an id.
     *
     * @param tconst e.g. {@code tt0944947}
     * @return e.g. {@code 944947}, or {@code -1} when it is not an id
     */
    public static int number(String tconst) {
        if (tconst == null) {
            return -1;
        }
        var m = ID.matcher(tconst.strip());
        if (!m.matches()) {
            return -1;
        }
        long n = Long.parseLong(m.group(1));
        return n > Integer.MAX_VALUE ? -1 : (int) n;
    }

    /**
     * An id from its number, as IMDb writes it (at least seven digits).
     *
     * @param number e.g. {@code 944947}
     * @return e.g. {@code tt0944947}
     */
    public static String id(int number) {
        return String.format(Locale.ROOT, "tt%07d", number);
    }

    /**
     * What a title is searched by: lower case, without accents, words apart by one space.
     *
     * @param title e.g. {@code Amélie: Le Film}
     * @return e.g. {@code amelie le film}
     */
    public static String searchText(String title) {
        if (title == null) {
            return "";
        }
        String plain = MARKS.matcher(Normalizer.normalize(title, Normalizer.Form.NFD)).replaceAll("");
        return NOT_WORD.matcher(plain.toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
    }
}
