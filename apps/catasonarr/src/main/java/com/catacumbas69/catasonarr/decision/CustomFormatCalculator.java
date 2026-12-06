package com.catacumbas69.catasonarr.decision;

import com.catacumbas69.catasonarr.model.CustomFormat;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Language;
import com.catacumbas69.catasonarr.model.Languages;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.model.Specification;
import com.catacumbas69.catasonarr.parser.NetRegex;
import com.catacumbas69.catasonarr.parser.Parser;
import com.catacumbas69.catasonarr.parser.ParserText;
import com.catacumbas69.catasonarr.quality.QualityModel;
import com.catacumbas69.catasonarr.quality.QualitySource;
import com.catacumbas69.catasonarr.service.CatasonarrEvents;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * Which custom formats a release or a file has, translated from Sonarr's {@code CustomFormatCalculationService} and
 * its specifications (GPL-3.0, orch.md decision 122): release title, release group, language, source, resolution,
 * size, release type and indexer flags. A format applies when, for each kind of condition it has, every required
 * one matches and at least one matches.
 *
 * <p>The formats are read from MongoDB once and kept (orch.md decision 142): again after a change to a format, and
 * at most every minute in case one was changed another way. The formats of a name (the history's and the
 * blocklist's records, {@link #forTitle}) are kept too, the last {@value #KEPT_TITLES}, and each file's with its
 * series ({@link #forFile}), the last {@value #KEPT_FILES}; both are thrown away when a format or a series changes
 * (decisions 142 and 145).
 */
@Service
public class CustomFormatCalculator {

    /**
     * What a format is checked against (Sonarr's {@code CustomFormatInput}).
     *
     * @param releaseTitle the release's or file's name
     * @param fileName the file's name, or {@code null}
     * @param releaseGroup the group
     * @param quality the quality
     * @param languages the languages
     * @param size bytes
     * @param indexerFlags Sonarr's flags
     * @param releaseType Sonarr's release type number
     * @param series the series, for its original language
     */
    public record Input(String releaseTitle, String fileName, String releaseGroup, QualityModel quality,
                        List<Language> languages, long size, int indexerFlags, int releaseType, Series series) {
    }

    /**
     * One condition of a format, checked (orch.md decision 152).
     *
     * @param name its name
     * @param implementation its kind
     * @param required whether it must hold
     * @param negate whether it is negated
     * @param satisfied whether it holds for the file (after negation)
     */
    public record ConditionCheck(String name, String implementation, boolean required, boolean negate,
                                 boolean satisfied) {
    }

    /**
     * A format checked against a file, condition by condition (orch.md decision 152).
     *
     * @param format the format
     * @param matched whether the file has it
     * @param conditions its conditions
     */
    public record FormatCheck(CustomFormat format, boolean matched, List<ConditionCheck> conditions) {
    }

    private static final Map<String, NetRegex> REGEXES = new ConcurrentHashMap<>();

    /** How many names' formats are kept. */
    static final int KEPT_TITLES = 10_000;

    /** How long the formats read are trusted without a change being told. */
    private static final long KEEP_NANOS = Duration.ofMinutes(1).toNanos();

    /** How many files' formats are kept. */
    static final int KEPT_FILES = 20_000;

    /**
     * What a file's formats depend on: its names, quality and size, and its series; small, so the files themselves
     * are not held (decision 145).
     */
    private record FileKey(int id, String relativePath, String sceneName, int quality, int version, int real,
                           long size, int seriesId) {
    }

    /** What a name's formats depend on. */
    private record TitleKey(String title, int quality, int version, int real, List<Integer> languages, long size,
                            int seriesId) {
    }

    private final MongoTemplate mongo;
    private final Map<TitleKey, List<CustomFormat>> titles = kept(KEPT_TITLES);
    /** Each file's formats, with its series (the Wanted's cutoff reads every file's, decision 145). */
    private final Map<FileKey, List<CustomFormat>> fileFormats = kept(KEPT_FILES);
    private volatile List<CustomFormat> kept;
    private volatile long keptAt;

    /**
     * Creates the calculator.
     *
     * @param mongo MongoDB, where the formats are
     */
    public CustomFormatCalculator(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    /**
     * A release's formats.
     *
     * @param remote the release with its series
     * @return the formats, by name
     */
    public List<CustomFormat> forRelease(RemoteEpisode remote) {
        return formats(new Input(remote.parsed.releaseTitle, null, remote.parsed.releaseGroup, remote.parsed.quality,
                remote.languages, remote.release == null ? 0 : remote.release.size(),
                remote.release == null ? 0 : remote.release.indexerFlags(), remote.parsed.releaseType().value(),
                remote.series));
    }

    /**
     * A file's formats, from its scene name, original name or path.
     *
     * @param file the file
     * @param series its series
     * @return the formats, by name
     */
    public List<CustomFormat> forFile(EpisodeFile file, Series series) {
        QualityModel q = file.quality();
        FileKey key = new FileKey(file.id(), file.relativePath(), file.sceneName(), q == null || q.quality == null ? -1
                : q.quality.id(), q == null || q.revision == null ? 0 : q.revision.version,
                q == null || q.revision == null ? 0 : q.revision.real, file.size(), series == null ? 0 : series.id());
        List<CustomFormat> known = fileFormats.get(key);
        if (known != null) {
            return known;
        }
        List<CustomFormat> found = List.copyOf(fileFormatsOf(file, series));
        fileFormats.put(key, found);
        return found;
    }

    private List<CustomFormat> fileFormatsOf(EpisodeFile file, Series series) {
        return formats(inputOf(file, series));
    }

    /**
     * What a file's formats are checked against: its release's name (else its original or its own file name), its
     * file name, group, quality, languages, size, flags and type.
     *
     * @param file the file
     * @param series its series
     * @return the input
     */
    public static Input inputOf(EpisodeFile file, Series series) {
        String title = !ParserText.isBlank(file.sceneName()) ? file.sceneName()
                : !ParserText.isBlank(file.originalFilePath()) ? ParserText.fileName(file.originalFilePath())
                : ParserText.fileName(file.relativePath());
        return new Input(title, ParserText.fileName(file.relativePath()), file.releaseGroup(), file.quality(),
                file.languages(), file.size(), file.indexerFlags(), file.releaseType(), series);
    }

    /**
     * The formats of something grabbed or blocked before, from its name and quality.
     *
     * @param sourceTitle its name
     * @param quality its quality
     * @param languages its languages
     * @param size bytes, or 0
     * @param series the series
     * @return the formats, by name
     */
    public List<CustomFormat> forTitle(String sourceTitle, QualityModel quality, List<Language> languages, long size,
                                       Series series) {
        TitleKey key = new TitleKey(sourceTitle, quality == null || quality.quality == null ? -1
                : quality.quality.id(), quality == null || quality.revision == null ? 0 : quality.revision.version,
                quality == null || quality.revision == null ? 0 : quality.revision.real,
                languages == null ? List.of() : languages.stream().map(Language::id).toList(), size,
                series == null ? 0 : series.id());
        List<CustomFormat> known = titles.get(key);
        if (known != null) {
            return known;
        }
        String group = Parser.parseReleaseGroup(sourceTitle == null ? "" : sourceTitle);
        List<CustomFormat> found = List.copyOf(formats(new Input(sourceTitle, null, group, quality, languages, size, 0,
                0, series)));
        titles.put(key, found);
        return found;
    }

    /**
     * Forgets what was kept when a format or a series changes (decision 142).
     *
     * @param changed what changed
     */
    @EventListener
    public void changed(CatasonarrEvents.Changed changed) {
        if ("customformat".equals(changed.entity())) {
            kept = null;
            forget();
        } else if ("series".equals(changed.entity())) {
            forget();
        }
    }

    private void forget() {
        titles.clear();
        fileFormats.clear();
    }

    /** A map that keeps the last {@code most} entries used. */
    private static <K> Map<K, List<CustomFormat>> kept(int most) {
        return Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<K, List<CustomFormat>> eldest) {
                return size() > most;
            }
        });
    }

    /** The formats, as kept; read again after a change, or when a minute has passed. */
    private List<CustomFormat> all() {
        List<CustomFormat> now = kept;
        long at = System.nanoTime();
        if (now == null || at - keptAt > KEEP_NANOS) {
            List<CustomFormat> read = List.copyOf(mongo.findAll(CustomFormat.class));
            if (now != null && !now.equals(read)) {
                forget(); // changed another way: the names' and files' formats may be wrong now
            }
            kept = read;
            keptAt = at;
            now = read;
        }
        return now;
    }

    /**
     * The formats of an input.
     *
     * @param input what to check
     * @return the formats that apply, by name
     */
    public List<CustomFormat> formats(Input input) {
        List<CustomFormat> matches = new ArrayList<>();
        for (CustomFormat format : all()) {
            if (check(format, input).matched()) {
                matches.add(format);
            }
        }
        matches.sort(Comparator.comparing(CustomFormat::name));
        return matches;
    }

    /**
     * Every format checked against a file, condition by condition: what its score is made of (orch.md decision 152).
     * Not kept: asked for one file at a time.
     *
     * @param file the file
     * @param series its series
     * @return every format, by name
     */
    public List<FormatCheck> explain(EpisodeFile file, Series series) {
        Input input = inputOf(file, series);
        return all().stream().map(f -> check(f, input))
                .sorted(Comparator.comparing(c -> c.format().name())).toList();
    }

    /**
     * Sonarr's rule: for each kind of condition, none of the required ones fails and at least one holds.
     */
    private static FormatCheck check(CustomFormat format, Input input) {
        Map<String, List<Boolean[]>> byType = new LinkedHashMap<>();
        List<ConditionCheck> conditions = new ArrayList<>();
        for (Specification spec : format.specifications()) {
            boolean match = satisfied(spec, input);
            byType.computeIfAbsent(spec.implementation(), k -> new ArrayList<>())
                    .add(new Boolean[] {spec.required(), match});
            conditions.add(new ConditionCheck(spec.name(), spec.implementation(), spec.required(), spec.negate(),
                    match));
        }
        boolean all = byType.values().stream().allMatch(group ->
                group.stream().noneMatch(m -> m[0] && !m[1]) && group.stream().anyMatch(m -> m[1]));
        return new FormatCheck(format, all, conditions);
    }

    private static boolean satisfied(Specification spec, Input input) {
        Map<String, Object> v = spec.values() == null ? Map.of() : spec.values();
        if ("LanguageSpecification".equals(spec.implementation())) {
            return language(spec, v, input);
        }
        boolean match = switch (spec.implementation()) {
            case "ReleaseTitleSpecification" -> matches(v, input.releaseTitle()) || matches(v, input.fileName());
            case "ReleaseGroupSpecification" -> matches(v, input.releaseGroup());
            case "SourceSpecification" -> input.quality() != null
                    && QualitySource.of(input.quality().quality).ordinal() == number(v.get("value"));
            case "ResolutionSpecification" -> input.quality() != null
                    && input.quality().quality.resolution() == number(v.get("value"));
            case "SizeSpecification" -> input.size() > decimal(v.get("min")) * 1024 * 1024 * 1024
                    && input.size() <= decimal(v.get("max")) * 1024 * 1024 * 1024;
            case "ReleaseTypeSpecification" -> input.releaseType() == number(v.get("value"));
            case "IndexerFlagSpecification" -> (input.indexerFlags() & number(v.get("value"))) == number(v.get("value"))
                    && number(v.get("value")) != 0;
            default -> false;
        };
        return spec.negate() != match;
    }

    /** Sonarr's {@code LanguageSpecification}, whose negation reads differently with {@code exceptLanguage}. */
    private static boolean language(Specification spec, Map<String, Object> v, Input input) {
        int id = number(v.get("value"));
        Language compared = id == Languages.ORIGINAL.id() && input.series() != null
                && input.series().originalLanguage() != null && input.series().originalLanguage().id() != 0
                ? input.series().originalLanguage() : Languages.byId(id);
        boolean except = Boolean.TRUE.equals(v.get("exceptLanguage"));
        List<Language> languages = input.languages();
        if (languages == null) {
            return false;
        }
        boolean result = except ? languages.stream().anyMatch(l -> l.id() != compared.id())
                : languages.stream().anyMatch(l -> l.id() == compared.id());
        return spec.negate() != result;
    }

    private static boolean matches(Map<String, Object> v, String text) {
        Object value = v.get("value");
        if (text == null || value == null || value.toString().isBlank()) {
            return false;
        }
        return REGEXES.computeIfAbsent(value.toString(), p -> NetRegex.compile(p, NetRegex.IGNORE_CASE)).isMatch(text);
    }

    private static int number(Object o) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return o == null ? 0 : Integer.parseInt(o.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static double decimal(Object o) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return o == null ? 0 : Double.parseDouble(o.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
