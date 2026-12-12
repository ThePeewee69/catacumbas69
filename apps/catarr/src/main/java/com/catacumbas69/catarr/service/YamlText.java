package com.catacumbas69.catarr.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.AbstractConstruct;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.Tag;

/**
 * Reading and writing the YAML of recyclarr.yml and catasonarr.yml (orch.md decision 152). Reading is safe (no Java
 * types) and keeps Recyclarr's {@code !env_var} and {@code !secret} as text. Writing is by hand, so the files keep
 * their comments and Recyclarr's tags; every name is written in double quotes.
 */
public final class YamlText {

    private static final int MAX_BYTES = 1024 * 1024;

    private YamlText() {
    }

    /**
     * Reads a YAML document.
     *
     * @param text the YAML
     * @return its top mapping
     * @throws BadRequestException when it is not YAML, too big, or not a mapping
     */
    public static Map<String, Object> load(String text) {
        if (text == null || text.isBlank()) {
            throw new BadRequestException(null, "The file is empty");
        }
        if (text.length() > MAX_BYTES) {
            throw new BadRequestException(null, "The file is larger than 1 MB");
        }
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(50);
        options.setCodePointLimit(MAX_BYTES);
        Object root;
        try {
            root = new Yaml(new Tagged(options)).load(text);
        } catch (YAMLException e) {
            throw new BadRequestException(null, "Not valid YAML: " + firstLine(e.getMessage()));
        }
        if (!(root instanceof Map<?, ?>)) {
            throw new BadRequestException(null, "The file must be a YAML mapping");
        }
        return map(root, "the file");
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "";
        }
        int end = message.indexOf('\n');
        return end < 0 ? message : message.substring(0, end);
    }

    /** Keeps {@code !env_var NAME} and {@code !secret name} as the text {@code "!env_var NAME"}. */
    private static final class Tagged extends SafeConstructor {

        Tagged(LoaderOptions options) {
            super(options);
            AbstractConstruct asText = new AbstractConstruct() {
                @Override
                public Object construct(Node node) {
                    String value = node instanceof ScalarNode s ? s.getValue() : "";
                    return node.getTag().getValue() + " " + value;
                }
            };
            this.yamlConstructors.put(new Tag("!env_var"), asText);
            this.yamlConstructors.put(new Tag("!secret"), asText);
        }
    }

    // ── Reading values ────────────────────────────────────────────────────────

    /**
     * A mapping.
     *
     * @param o the value
     * @param where what it is, for the message
     * @return the mapping; empty for {@code null}
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object o, String where) {
        if (o == null) {
            return Map.of();
        }
        if (!(o instanceof Map<?, ?> m)) {
            throw new BadRequestException(null, where + " must be a mapping");
        }
        for (Object key : m.keySet()) {
            if (!(key instanceof String)) {
                throw new BadRequestException(null, where + ": the key " + key + " must be text");
            }
        }
        return (Map<String, Object>) m;
    }

    /**
     * A list.
     *
     * @param o the value
     * @param where what it is, for the message
     * @return the list; empty for {@code null}
     */
    public static List<Object> list(Object o, String where) {
        if (o == null) {
            return List.of();
        }
        if (!(o instanceof List<?> l)) {
            throw new BadRequestException(null, where + " must be a list");
        }
        return List.copyOf(l.stream().map(x -> x == null ? (Object) "" : x).toList());
    }

    /**
     * A text.
     *
     * @param o the value
     * @return the text, or {@code null}
     */
    public static String text(Object o) {
        return o == null ? null : o.toString();
    }

    /**
     * A yes or no.
     *
     * @param o the value
     * @param where what it is, for the message
     * @return the value, or {@code null} when absent
     */
    public static Boolean bool(Object o, String where) {
        if (o == null || o instanceof Boolean) {
            return (Boolean) o;
        }
        throw new BadRequestException(null, where + " must be true or false");
    }

    /**
     * A whole number.
     *
     * @param o the value
     * @param where what it is, for the message
     * @return the number, or {@code null} when absent
     */
    public static Integer integer(Object o, String where) {
        if (o == null) {
            return null;
        }
        if (o instanceof Integer || o instanceof Long) {
            return ((Number) o).intValue();
        }
        throw new BadRequestException(null, where + " must be a whole number");
    }

    /**
     * A size in MB per minute: a number, or {@code unlimited}.
     *
     * @param o the value
     * @param where what it is, for the message
     * @return the number; {@code null} for {@code unlimited}
     */
    public static Double size(Object o, String where) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        if ("unlimited".equals(o)) {
            return null;
        }
        throw new BadRequestException(null, where + " must be a number or unlimited");
    }

    // ── Writing values ────────────────────────────────────────────────────────

    /**
     * A text in double quotes, as JSON writes it (YAML reads JSON's escapes).
     *
     * @param s the text
     * @return the quoted text
     */
    public static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : (s == null ? "" : s).toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.append('"').toString();
    }

    /**
     * A size: whole numbers without decimals, {@code unlimited} for none.
     *
     * @param d the size
     * @return the YAML
     */
    public static String size(Double d) {
        return d == null ? "unlimited" : number(d);
    }

    /**
     * A number without a needless {@code .0}.
     *
     * @param d the number
     * @return the YAML
     */
    public static String number(double d) {
        return new BigDecimal(Double.toString(d)).stripTrailingZeros().toPlainString();
    }

    /**
     * A value in a condition's fields.
     *
     * @param o the value
     * @return the YAML
     */
    public static String scalar(Object o) {
        if (o == null) {
            return "null";
        }
        if (o instanceof Boolean || o instanceof Integer || o instanceof Long) {
            return o.toString();
        }
        if (o instanceof Number n) {
            return number(n.doubleValue());
        }
        return q(o.toString());
    }
}
