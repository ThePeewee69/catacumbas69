package com.catacumbas69.catasonarr.formats;

import com.catacumbas69.catasonarr.parser.Parser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The formats Catasonarr reads by itself (orch.md decision 209): Sonarr's expressions, in Sonarr's order, each with
 * what Sonarr says it is for and a name it reads, from Sonarr's own tests ({@code formats/builtin-formats.tsv}).
 * Shown, not changed; a series may turn some off. Each is known by an id made from its expression, so a series' choice
 * stays with the same expression whatever its place.
 */
public final class BuiltInFormats {

    /** Where their descriptions and examples are. */
    static final String RESOURCE = "/formats/builtin-formats.tsv";

    /**
     * A built-in format.
     *
     * @param id its id, from its expression
     * @param place its place in Sonarr's list, from 0
     * @param description what Sonarr says it is for
     * @param example a name it reads, or {@code null} when Sonarr's tests have none
     * @param expression its expression
     */
    public record Format(String id, int place, String description, String example, String expression) {
    }

    private static final List<Format> ALL = load();

    private BuiltInFormats() {
    }

    /**
     * Every built-in format, in the order they are tried.
     *
     * @return the formats
     */
    public static List<Format> all() {
        return ALL;
    }

    /**
     * A built-in format by its id.
     *
     * @param id its id
     * @return the format, if there is one
     */
    public static Optional<Format> byId(String id) {
        return ALL.stream().filter(f -> f.id().equals(id)).findFirst();
    }

    /**
     * A built-in format's id: the start of its expression's SHA-256.
     *
     * @param expression its expression
     * @return 10 hexadecimal digits
     */
    public static String id(String expression) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(expression.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 10);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The descriptions and examples as written in the resource, by place: {@code id}, {@code description},
     * {@code example}.
     *
     * @return each place's line
     */
    static Map<Integer, String[]> lines() {
        Map<Integer, String[]> lines = new HashMap<>();
        try (InputStream in = BuiltInFormats.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                return lines;
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            reader.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).map(line -> line.split("\t", -1))
                    .filter(cells -> cells.length >= 4)
                    .forEach(cells -> lines.put(Integer.parseInt(cells[0]), new String[] {cells[1], cells[2],
                            cells[3]}));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return lines;
    }

    private static List<Format> load() {
        Map<Integer, String[]> lines = lines();
        List<Format> all = new ArrayList<>();
        for (int place = 0; place < Parser.builtInCount(); place++) {
            String expression = Parser.builtInSource(place);
            String id = id(expression);
            String[] line = lines.get(place);
            boolean same = line != null && line[0].equals(id);
            String description = line == null ? "Sonarr's format " + (place + 1) : line[1];
            String example = same && !line[2].isEmpty() ? line[2] : null;
            all.add(new Format(id, place, description, example, expression));
        }
        return List.copyOf(all);
    }
}
