package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.config.CatarrProperties;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.YamlText;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * The repository's recyclarr.yml and catasonarr.yml, as mounted from their ConfigMap, against what Catasonarr has now
 * (orch.md decision 152). After each change in Settings the page asks for them: a file whose content differs is shown
 * written again, with what differs, for the user to commit; otherwise Recyclarr's next sync, or the next start, would
 * undo the change. The files are compared as YAML, so comments and quotes do not count.
 */
@Service
public class RepoFiles {

    private static final Logger LOG = LoggerFactory.getLogger(RepoFiles.class);

    /**
     * One of the files.
     *
     * @param name {@code recyclarr.yml} or {@code catasonarr.yml}
     * @param path where it is mounted; {@code null} when it is not
     * @param changed whether what Catasonarr has differs from it
     * @param differences what differs, one line each: {@code where: in the file → now}
     * @param text the file written again from what Catasonarr has, for the profiles it names; {@code null} when it
     *        did not change
     * @param notYet those of the differences that are a profile in the file Catasonarr does not have yet (Recyclarr's
     *        next sync or an import brings it): the text leaves it out, but it is not one to remove (decision 153)
     */
    public record FileState(String name, String path, boolean changed, List<String> differences, String text,
                            List<String> notYet) {
    }

    /** A profile in the file that Catasonarr does not have: {@code quality_profiles[Séries 1080p]: … → (none)}. */
    private static final Pattern NOT_YET = Pattern.compile("^quality_profiles\\[[^\\]]+\\]: .+ → \\(none\\)$");

    private final RecyclarrFile recyclarr;
    private final CatasonarrFile catasonarr;
    private final CatarrEvents events;
    private final String recyclarrPath;
    private final String catasonarrPath;

    /**
     * Creates the service.
     *
     * @param recyclarr recyclarr.yml
     * @param catasonarr catasonarr.yml
     * @param events events
     * @param properties where the files are mounted
     */
    public RepoFiles(RecyclarrFile recyclarr, CatasonarrFile catasonarr, CatarrEvents events,
                     CatarrProperties properties) {
        this.recyclarr = recyclarr;
        this.catasonarr = catasonarr;
        this.events = events;
        CatarrProperties.Profiles files = properties.profiles();
        this.recyclarrPath = files == null ? null : files.recyclarrFile();
        this.catasonarrPath = files == null ? null : files.file();
    }

    /**
     * Compares both files with what Catasonarr has.
     *
     * @param actor who changed something, for the event when a file differs
     * @return both files
     */
    public List<FileState> changes(String actor) {
        List<FileState> states = new ArrayList<>();
        states.add(recyclarrState());
        states.add(catasonarrState());
        for (FileState s : states) {
            if (s.changed()) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("path", s.path());
                details.put("differences", s.differences());
                details.put("notYet", s.notYet());
                events.action("profiles", "repoFileDiffers", s.name(), actor, details);
            }
        }
        return states;
    }

    private FileState recyclarrState() {
        Map<String, Object> kept = read(recyclarrPath);
        if (kept == null) {
            return new FileState("recyclarr.yml", null, false, List.of(), null, List.of());
        }
        Set<String> profiles = new LinkedHashSet<>();
        Set<String> trashIds = new LinkedHashSet<>();
        Map<String, Object> instances = YamlText.map(kept.get("sonarr"), "sonarr");
        if (!instances.isEmpty()) {
            Map<String, Object> instance = YamlText.map(instances.values().iterator().next(), "the instance");
            for (Object p : YamlText.list(instance.get("quality_profiles"), "quality_profiles")) {
                String name = YamlText.text(YamlText.map(p, "a profile").get("name"));
                if (name != null) {
                    profiles.add(name.toLowerCase(Locale.ROOT));
                }
            }
            for (Object f : YamlText.list(instance.get("custom_formats"), "custom_formats")) {
                YamlText.list(YamlText.map(f, "a custom format").get("trash_ids"), "trash_ids")
                        .forEach(id -> trashIds.add(id.toString().toLowerCase(Locale.ROOT)));
            }
        }
        boolean sizes = instances.isEmpty()
                || YamlText.map(instances.values().iterator().next(), "the instance").containsKey("quality_definition");
        String text = recyclarr.write(profiles, trashIds, sizes);
        return state("recyclarr.yml", recyclarrPath, kept, YamlText.load(text), text);
    }

    private FileState catasonarrState() {
        Map<String, Object> kept = read(catasonarrPath);
        if (kept == null) {
            return new FileState("catasonarr.yml", null, false, List.of(), null, List.of());
        }
        Map<String, Object> top = YamlText.map(kept.get("catasonarr"), "catasonarr");
        Set<String> profiles = names(top.get("quality_profiles"));
        Set<String> formats = names(top.get("custom_formats"));
        Set<String> sections = new LinkedHashSet<>(top.keySet());
        Set<String> sizes = YamlText.list(top.get("quality_definitions"), "quality_definitions").stream()
                .map(RepoFiles::entryKey).collect(Collectors.toSet());
        Set<String> delays = YamlText.list(top.get("delay_profiles"), "delay_profiles").stream()
                .map(RepoFiles::entryKey).collect(Collectors.toSet());
        String text = catasonarr.write(profiles, formats, sections, sizes, delays);
        return state("catasonarr.yml", catasonarrPath, kept, YamlText.load(text), text);
    }

    private static String entryKey(Object entry) {
        if (!(entry instanceof Map<?, ?> m)) {
            return String.valueOf(entry);
        }
        return m.containsKey("name") ? String.valueOf(m.get("name")) : "tags " + m.get("tags");
    }

    private static Set<String> names(Object list) {
        return YamlText.list(list, "a list").stream()
                .map(o -> YamlText.text(YamlText.map(o, "an entry").get("name")))
                .filter(Objects::nonNull).map(n -> n.toLowerCase(Locale.ROOT))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static FileState state(String name, String path, Map<String, Object> kept, Map<String, Object> now,
                                   String text) {
        List<String> found = new ArrayList<>();
        diff(kept, now, "", found);
        // Without the top of the file: sonarr.<instance>. and catasonarr.
        List<String> differences = found.stream()
                .map(d -> d.replaceFirst("^sonarr\\.[^.\\[]+\\.", "").replaceFirst("^catasonarr\\.", "")).toList();
        List<String> notYet = differences.stream().filter(d -> NOT_YET.matcher(d).matches()).toList();
        return differences.isEmpty() ? new FileState(name, path, false, List.of(), null, List.of())
                : new FileState(name, path, true, differences, text, notYet);
    }

    private static Map<String, Object> read(String path) {
        if (!StringUtils.hasText(path)) {
            return null;
        }
        try {
            Path file = Path.of(path);
            return Files.isRegularFile(file) ? YamlText.load(Files.readString(file, StandardCharsets.UTF_8)) : null;
        } catch (IOException | BadRequestException e) {
            LOG.warn("{} could not be read: {}", path, e.getMessage());
            return null;
        }
    }

    /**
     * What differs between two YAML values: maps by key, lists of named entries by name, other lists by place.
     *
     * @param before the file's value
     * @param after Catasonarr's value
     * @param path where they are
     * @param out the differences found
     */
    static void diff(Object before, Object after, String path, List<String> out) {
        if (Objects.equals(normal(before), normal(after))) {
            return;
        }
        if (before instanceof Map<?, ?> a && after instanceof Map<?, ?> b) {
            Set<Object> keys = new LinkedHashSet<>(a.keySet());
            keys.addAll(b.keySet());
            for (Object k : keys) {
                diff(a.get(k), b.get(k), path.isEmpty() ? k.toString() : path + "." + k, out);
            }
            return;
        }
        if (before instanceof List<?> a && after instanceof List<?> b) {
            Map<String, Object> byKeyA = keyed(a);
            Map<String, Object> byKeyB = keyed(b);
            if (byKeyA != null && byKeyB != null) {
                Set<String> keys = new LinkedHashSet<>(byKeyA.keySet());
                keys.addAll(byKeyB.keySet());
                for (String k : keys) {
                    diff(byKeyA.get(k), byKeyB.get(k), path + "[" + k + "]", out);
                }
                // The order counts too: a profile's qualities are best first
                List<String> orderA = byKeyA.keySet().stream().filter(byKeyB::containsKey).toList();
                List<String> orderB = byKeyB.keySet().stream().filter(byKeyA::containsKey).toList();
                if (!orderA.equals(orderB)) {
                    out.add(path + " order: " + String.join(", ", orderA) + " → " + String.join(", ", orderB));
                }
                return;
            }
            if (path.endsWith("].qualities") && a.stream().allMatch(String.class::isInstance)
                    && b.stream().allMatch(String.class::isInstance)) {
                // A group's qualities are equal: their order does not count
                if (!new HashSet<>(a).equals(new HashSet<>(b))) {
                    out.add(path + ": " + a + " → " + b);
                }
                return;
            }
            if (a.size() == b.size()) {
                for (int i = 0; i < a.size(); i++) {
                    diff(a.get(i), b.get(i), path + "[" + i + "]", out);
                }
                return;
            }
        }
        out.add(path + ": " + show(before) + " → " + show(after));
    }

    /** A list whose entries all have a name (or trash_ids, or tags) as a map by it; {@code null} otherwise. */
    private static Map<String, Object> keyed(List<?> list) {
        Map<String, Object> byKey = new LinkedHashMap<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) {
                return null;
            }
            Object key = m.containsKey("name") ? m.get("name") : m.containsKey("trash_ids") ? m.get("trash_ids")
                    : m.containsKey("tags") ? "tags " + m.get("tags") : null;
            if (key == null || byKey.put(key.toString(), o) != null) {
                return null;
            }
        }
        return byKey;
    }

    /** Numbers compared by value (45 and 45.0 are the same). */
    private static Object normal(Object o) {
        if (o instanceof Number n) {
            return new BigDecimal(n.toString()).stripTrailingZeros();
        }
        if (o instanceof Map<?, ?> m) {
            Map<Object, Object> copy = new LinkedHashMap<>();
            m.forEach((k, v) -> copy.put(k, normal(v)));
            return copy;
        }
        if (o instanceof List<?> l) {
            return l.stream().map(RepoFiles::normal).toList();
        }
        return o;
    }

    private static String show(Object o) {
        if (o == null) {
            return "(none)";
        }
        if (o instanceof Map<?, ?> m) {
            Object name = m.get("name");
            return name != null ? name.toString() : "{…}";
        }
        if (o instanceof List<?> l) {
            return l.size() + (l.size() == 1 ? " entry" : " entries");
        }
        return o instanceof Number n ? YamlText.number(n.doubleValue()) : o.toString();
    }
}
