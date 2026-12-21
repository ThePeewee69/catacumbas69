package com.catacumbas69.catarr.imdb;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/**
 * Reads one of IMDb's gzipped TSV files line by line, without holding it: its first line names the columns, a
 * missing value is {@code \N}, and no value holds a tab.
 */
final class TsvReader {

    private static final String NONE = "\\N";
    private static final int BUFFER = 1 << 16;

    private TsvReader() {
    }

    /**
     * Gives each row after the first.
     *
     * @param file the file
     * @param row given the row's values, {@code null} for {@code \N}
     * @return how many rows
     * @throws IOException if it cannot be read
     */
    static long read(Path file, Consumer<String[]> row) throws IOException {
        long n = 0;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(file), BUFFER), StandardCharsets.UTF_8), BUFFER)) {
            String header = in.readLine();
            int columns = header == null ? 0 : header.split("\t", -1).length;
            String line;
            while ((line = in.readLine()) != null) {
                row.accept(split(line, columns));
                n++;
            }
        }
        return n;
    }

    /**
     * A line's values.
     *
     * @param line the line
     * @param columns how many the file has
     * @return its values, {@code null} for {@code \N} or one missing
     */
    static String[] split(String line, int columns) {
        String[] values = new String[Math.max(columns, 1)];
        int from = 0;
        for (int i = 0; i < values.length; i++) {
            int tab = line.indexOf('\t', from);
            int end = tab < 0 || i == values.length - 1 ? line.length() : tab;
            if (from > line.length()) {
                break;
            }
            String v = line.substring(from, end);
            values[i] = NONE.equals(v) ? null : v;
            from = end + 1;
        }
        return values;
    }

    /**
     * A number, or {@code null}.
     *
     * @param value the text
     * @return the number
     */
    static Integer integer(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
