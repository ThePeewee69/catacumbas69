package com.catacumbas69.catasonarr.formats;

import com.catacumbas69.catarr.parser.LanguageParser;
import com.catacumbas69.catarr.parser.ParserText;
import com.catacumbas69.catarr.parser.QualityParser;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.NotFoundException;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.parser.ParsedEpisodeInfo;
import com.catacumbas69.catasonarr.parser.Parser;
import com.catacumbas69.catasonarr.parser.SeriesTitleInfo;
import com.catacumbas69.catasonarr.service.MatchSuspects;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * The file name formats (orch.md decision 209): Hugo's, written with tags, general or a series', and Sonarr's built-in
 * ones. A name is read by the series' formats first, then by the general ones (unless the series turned one off), then
 * by the built-in ones (without those the series turned off): the first that reads it decides. Used for the files on
 * disk, the files that come from the downloads and the releases' titles. Every change is audited
 * ({@code nameformat.added}, {@code .updated}, {@code .deleted}, {@code .reordered}; {@code series.nameFormatsChosen}).
 */
@Service
public class NameFormats {

    /** Where each series' choices are kept: the general and built-in formats it turned off. */
    public static final String CHOICES = "catasonarr_seriesformats";

    private static final Duration FRESH = Duration.ofSeconds(30);
    private static final String ENTITY = "nameformat";
    private static final String SERIES_TAG = "series";

    private final MongoTemplate mongo;
    private final CatarrEvents events;
    private final Library library;
    private final Clock clock;
    private final Map<String, Optional<NameTemplate>> compiled = new ConcurrentHashMap<>();
    private volatile Loaded loaded;

    /**
     * A series' choices.
     *
     * @param offBuiltIn the built-in formats it does not use, by id
     * @param offGeneral the general formats it does not use, by id
     */
    public record Choices(Set<String> offBuiltIn, Set<String> offGeneral) {

        /** None turned off. */
        public static final Choices NONE = new Choices(Set.of(), Set.of());
    }

    /**
     * What read a name.
     *
     * @param info what it says, or {@code null} when nothing read it
     * @param format Hugo's format that read it, or {@code null}
     * @param builtIn the place of the built-in format that read it, or {@code null}
     * @param reading what each tag of Hugo's format read, or {@code null}
     */
    public record Read(ParsedEpisodeInfo info, NameFormat format, Integer builtIn, NameTemplate.Reading reading) {

        /**
         * Which kind of format read it.
         *
         * @return {@code series}, {@code general}, {@code builtIn}, or {@code null} when none did
         */
        public String kind() {
            if (format != null) {
                return format.seriesId() == null ? "general" : SERIES_TAG;
            }
            return builtIn == null ? null : "builtIn";
        }
    }

    private record Loaded(List<NameFormat> all, Map<Integer, Choices> choices, Instant at) {
    }

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param events the audit
     * @param library the series, to know a release's series by the title a format read
     * @param clock the time
     */
    public NameFormats(MongoTemplate mongo, CatarrEvents events, Library library, Clock clock) {
        this.mongo = mongo;
        this.events = events;
        this.library = library;
        this.clock = clock;
    }

    // --- The formats -------------------------------------------------------------------------------------------

    /**
     * The general formats, in the order they are tried.
     *
     * @return the formats
     */
    public List<NameFormat> general() {
        return sorted(loaded().all().stream().filter(f -> f.seriesId() == null).toList());
    }

    /**
     * A series' own formats, in the order they are tried.
     *
     * @param seriesId the series
     * @return the formats
     */
    public List<NameFormat> ofSeries(int seriesId) {
        return sorted(loaded().all().stream().filter(f -> f.seriesId() != null && f.seriesId() == seriesId)
                .toList());
    }

    /**
     * A series' choices.
     *
     * @param seriesId the series
     * @return the general and built-in formats it turned off
     */
    public Choices choices(int seriesId) {
        return loaded().choices().getOrDefault(seriesId, Choices.NONE);
    }

    /**
     * Adds a format, last of its list. Audited ({@code nameformat.added}).
     *
     * @param series the series it is for, or {@code null} for every series
     * @param template the format
     * @param note what it is for, or {@code null}
     * @param actor who
     * @return the format
     * @throws BadRequestException when the format is not right, with why
     */
    public NameFormat add(Series series, String template, String note, String actor) {
        NameTemplate t = compileOrRefuse(template);
        Integer seriesId = series == null ? null : series.id();
        int order = (series == null ? general() : ofSeries(series.id())).stream().mapToInt(NameFormat::place)
                .max().orElse(-1) + 1;
        NameFormat f = new NameFormat(UUID.randomUUID().toString(), seriesId, t.template(), blank(note), true, order,
                clock.instant());
        mongo.insert(f);
        forgetLoaded();
        events.action(ENTITY, "added", subject(f), actor, values(f));
        return f;
    }

    /**
     * Changes a format: what it is, its note, whether it is used. Audited ({@code nameformat.updated}, before and
     * after).
     *
     * @param id the format
     * @param template the format, or {@code null} to keep it
     * @param note what it is for, or {@code null} to keep it ({@code ""} takes it away)
     * @param enabled whether it is used, or {@code null} to keep it
     * @param actor who
     * @return the format
     * @throws NotFoundException when there is none with that id
     * @throws BadRequestException when the format is not right, with why
     */
    public NameFormat update(String id, String template, String note, Boolean enabled, String actor) {
        NameFormat before = get(id);
        String newTemplate = template == null ? before.template() : compileOrRefuse(template).template();
        String newNote = note == null ? before.note() : blank(note);
        Boolean on = enabled == null ? before.enabled() : enabled;
        NameFormat after = new NameFormat(before.id(), before.seriesId(), newTemplate, newNote, on, before.order(),
                clock.instant());
        mongo.save(after);
        forgetLoaded();
        events.change(ENTITY, "updated", subject(after), actor, values(before), values(after));
        return after;
    }

    /**
     * Deletes a format. Audited ({@code nameformat.deleted}).
     *
     * @param id the format
     * @param actor who
     * @throws NotFoundException when there is none with that id
     */
    public void delete(String id, String actor) {
        NameFormat f = get(id);
        mongo.remove(Query.query(Criteria.where("_id").is(id)), NameFormat.COLLECTION);
        forgetLoaded();
        events.action(ENTITY, "deleted", subject(f), actor, values(f));
    }

    /**
     * Puts a list's formats in a new order: the first is tried first. Audited ({@code nameformat.reordered}).
     *
     * @param series the series whose formats, or {@code null} for the general ones
     * @param ids the formats' ids, in the new order; those of the list left out keep their place after them
     * @param actor who
     * @return the list in its new order
     */
    public List<NameFormat> reorder(Series series, List<String> ids, String actor) {
        List<NameFormat> list = series == null ? general() : ofSeries(series.id());
        List<NameFormat> ordered = new ArrayList<>();
        ids.forEach(id -> list.stream().filter(f -> f.id().equals(id)).findFirst().ifPresent(ordered::add));
        list.stream().filter(f -> !ordered.contains(f)).forEach(ordered::add);
        List<NameFormat> saved = new ArrayList<>();
        for (int i = 0; i < ordered.size(); i++) {
            NameFormat f = ordered.get(i);
            NameFormat moved = new NameFormat(f.id(), f.seriesId(), f.template(), f.note(), f.enabled(), i,
                    f.place() == i ? f.updatedAt() : clock.instant());
            if (f.place() != i) {
                mongo.save(moved);
            }
            saved.add(moved);
        }
        forgetLoaded();
        Map<String, Object> details = new LinkedHashMap<>();
        if (series != null) {
            details.put("seriesId", series.id());
        }
        details.put("order", String.join(" | ", saved.stream().map(NameFormat::template).toList()));
        events.action(ENTITY, "reordered", series == null ? "General formats" : series.title() + " (" + series.id()
                + ")", actor, details);
        return saved;
    }

    /**
     * Sets the general and built-in formats a series does not use. Audited ({@code series.nameFormatsChosen}, before
     * and after).
     *
     * @param series the series
     * @param offBuiltIn the built-in formats it does not use, by id
     * @param offGeneral the general formats it does not use, by id
     * @param actor who
     * @return its choices
     */
    public Choices choose(Series series, Set<String> offBuiltIn, Set<String> offGeneral, String actor) {
        Choices before = choices(series.id());
        Set<String> builtIn = new TreeSet<>(offBuiltIn == null ? Set.of() : offBuiltIn);
        builtIn.removeIf(id -> BuiltInFormats.byId(id).isEmpty());
        Set<String> general = new TreeSet<>(offGeneral == null ? Set.of() : offGeneral);
        Set<String> generalIds = new HashSet<>(general().stream().map(NameFormat::id).toList());
        general.retainAll(generalIds);
        mongo.save(new Document("_id", series.id()).append("offBuiltIn", new ArrayList<>(builtIn))
                .append("offGeneral", new ArrayList<>(general)), CHOICES);
        forgetLoaded();
        Choices after = new Choices(Set.copyOf(builtIn), Set.copyOf(general));
        events.change(SERIES_TAG, "nameFormatsChosen", series.title() + " (" + series.id() + ")", actor,
                choiceValues(before), choiceValues(after));
        return after;
    }

    /**
     * Forgets a series deleted: its formats and its choices.
     *
     * @param seriesId the series
     */
    public void forget(int seriesId) {
        mongo.remove(Query.query(Criteria.where("seriesId").is(seriesId)), NameFormat.COLLECTION);
        mongo.remove(Query.query(Criteria.where("_id").is(seriesId)), CHOICES);
        forgetLoaded();
    }

    // --- Reading names -----------------------------------------------------------------------------------------

    /**
     * Reads a file's path for a series: its formats, the general ones, the built-in ones.
     *
     * @param path the file's path (its folder gives the season when the format has no {@code {season}})
     * @param series the series, or {@code null}
     * @return what it says, or {@code null}
     */
    public ParsedEpisodeInfo parseFile(String path, Series series) {
        return readFile(path, series).info();
    }

    /**
     * Reads a release's or a download's title, for its series when known.
     *
     * @param title the title
     * @param series the series, or {@code null} when not known (then only formats with {@code {series}} are tried)
     * @return what it says, or {@code null}
     */
    public ParsedEpisodeInfo parseRelease(String title, Series series) {
        return readRelease(title, series).info();
    }

    /**
     * Reads a file's path, saying which format read it.
     *
     * @param path the file's path
     * @param series the series, or {@code null}
     * @return what read it and what it says
     */
    public Read readFile(String path, Series series) {
        return read(path, series, true);
    }

    /**
     * Reads a release's title, saying which format read it.
     *
     * @param title the title
     * @param series the series, or {@code null}
     * @return what read it and what it says
     */
    public Read readRelease(String title, Series series) {
        return read(title, series, false);
    }

    /**
     * Reads a name with one format only, not saved: the test of a format and its preview.
     *
     * @param template the format
     * @param name a file's path or name, or a release's title
     * @param series the series, or {@code null}
     * @return what it read, if it read the name
     */
    public Optional<Read> readWith(NameTemplate template, String name, Series series) {
        NameFormat unsaved = new NameFormat(null, series == null ? null : series.id(), template.template(), null,
                true, 0, null);
        String title = series == null ? null : series.title();
        return tryFormat(unsaved, template, name, title, folderSeason(name));
    }

    /**
     * A format made into its expression, refused with why when it is not right.
     *
     * @param template the format
     * @return the format, ready to read names
     * @throws BadRequestException when it is not right
     */
    public static NameTemplate compileOrRefuse(String template) {
        try {
            return NameTemplate.compile(template);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("template", e.getMessage());
        }
    }

    private Read read(String text, Series series, boolean file) {
        if (text == null) {
            return new Read(null, null, null, null);
        }
        Integer folderSeason = file ? folderSeason(text) : null;
        Loaded l = loaded();
        Choices choices = series == null ? Choices.NONE : l.choices().getOrDefault(series.id(), Choices.NONE);
        Optional<Read> mine = series != null ? mine(l, series, choices, text, folderSeason, file)
                : anySeries(l, text, folderSeason);
        if (mine.isPresent()) {
            return mine.get();
        }
        Set<Integer> skipped = new HashSet<>();
        choices.offBuiltIn().forEach(id -> BuiltInFormats.byId(id).ifPresent(b -> skipped.add(b.place())));
        int[] used = {-1};
        ParsedEpisodeInfo info = file ? Parser.parsePath(text, skipped, used) : Parser.parseTitle(text, skipped, used);
        return new Read(info, null, info == null || used[0] < 0 ? null : used[0], null);
    }

    /**
     * A series' name: its formats, then the general ones it did not turn off. A release's title is read only by those
     * that read the series' title, and a series' format only when it is that series': a release of another series
     * found by a search is never taken for this one.
     */
    private Optional<Read> mine(Loaded l, Series series, Choices choices, String text, Integer folderSeason,
                                boolean file) {
        for (NameFormat f : sorted(l.all().stream().filter(x -> x.seriesId() != null && x.seriesId() == series.id())
                .toList())) {
            Optional<Read> r = file ? tryFormat(f, text, series.title(), folderSeason)
                    : tryRelease(f, text, series, folderSeason);
            if (r.isPresent()) {
                return r;
            }
        }
        for (NameFormat f : sorted(l.all().stream().filter(x -> x.seriesId() == null).toList())) {
            if (choices.offGeneral().contains(f.id())) {
                continue;
            }
            Optional<Read> r = file ? tryFormat(f, text, series.title(), folderSeason)
                    : tryRelease(f, text, null, folderSeason);
            if (r.isPresent()) {
                return r;
            }
        }
        return Optional.empty();
    }

    /** A release's title: only a format that reads the series' title; a series' format only for that series. */
    private Optional<Read> tryRelease(NameFormat f, String text, Series series, Integer folderSeason) {
        Optional<NameTemplate> t = template(f);
        if (t.isEmpty() || !t.get().tags().contains(SERIES_TAG)) {
            return Optional.empty();
        }
        Optional<Read> r = tryFormat(f, t.get(), text, null, folderSeason);
        if (r.isEmpty() || series == null) {
            return r;
        }
        String read = r.get().reading().series();
        boolean same = Parser.cleanSeriesTitle(read).equals(Parser.cleanSeriesTitle(series.title()))
                || library.byTitle(read).map(s -> s.id() == series.id()).orElse(false);
        if (!same) {
            return Optional.empty();
        }
        r.get().info().seriesTitle = series.title();
        r.get().info().seriesTitleInfo.title = series.title();
        return r;
    }

    /** A title whose series is not known: only the formats that read the series' title can say whose it is. */
    private Optional<Read> anySeries(Loaded l, String text, Integer folderSeason) {
        for (NameFormat f : sorted(l.all().stream().filter(x -> x.seriesId() == null).toList())) {
            Optional<Read> r = tryRelease(f, text, null, folderSeason);
            if (r.isPresent()) {
                return r;
            }
        }
        for (NameFormat f : sorted(l.all().stream().filter(x -> x.seriesId() != null).toList())) {
            Optional<Series> owner = library.series(f.seriesId());
            Optional<Read> r = owner.isEmpty() ? Optional.empty() : tryRelease(f, text, owner.get(), folderSeason);
            if (r.isPresent()) {
                return r;
            }
        }
        return Optional.empty();
    }

    private Optional<Read> tryFormat(NameFormat f, String text, String seriesTitle, Integer folderSeason) {
        Optional<NameTemplate> t = template(f);
        return t.isEmpty() ? Optional.empty() : tryFormat(f, t.get(), text, seriesTitle, folderSeason);
    }

    private static Optional<Read> tryFormat(NameFormat f, NameTemplate t, String text, String seriesTitle,
                                            Integer folderSeason) {
        String name = Parser.removeFileExtension(ParserText.fileName(text));
        Optional<NameTemplate.Reading> reading = t.read(name);
        if (reading.isEmpty()) {
            return Optional.empty();
        }
        NameTemplate.Reading r = reading.get();
        Integer season = r.season() != null ? r.season() : folderSeason;
        if (r.episodes().length > 0 && season == null) {
            return Optional.empty(); // a number in a season, but which season?
        }
        String title = f.seriesId() != null && seriesTitle != null ? seriesTitle
                : r.series() != null ? r.series() : seriesTitle;
        ParsedEpisodeInfo p = new ParsedEpisodeInfo();
        p.releaseTitle = name;
        p.seriesTitle = title;
        p.seriesTitleInfo = new SeriesTitleInfo();
        p.seriesTitleInfo.title = title;
        p.seriesTitleInfo.titleWithoutYear = title;
        p.seasonNumber = season == null ? 0 : season;
        p.episodeNumbers = r.episodes();
        p.absoluteEpisodeNumbers = r.absolutes();
        p.airDate = r.airDate();
        p.quality = QualityParser.parseQuality(ParserText.fileName(text));
        p.languages = LanguageParser.parseLanguages(name);
        p.releaseGroup = r.group() != null ? r.group() : Parser.parseReleaseGroup(name);
        p.releaseTokens = name;
        p.nameFormat = f.id() == null ? "unsaved" : f.id();
        return Optional.of(new Read(p, f, null, r));
    }

    private static Integer folderSeason(String path) {
        String withoutName = path.substring(0, path.length() - ParserText.fileName(path).length());
        if (withoutName.isEmpty()) {
            return null;
        }
        String folder = ParserText.fileName(withoutName.replaceAll("[/\\\\]+$", ""));
        return folder.isEmpty() ? null : MatchSuspects.seasonNumber(folder);
    }

    // --- Inside ------------------------------------------------------------------------------------------------

    private NameFormat get(String id) {
        NameFormat f = mongo.findById(id, NameFormat.class);
        if (f == null) {
            throw new NotFoundException("Format " + id);
        }
        return f;
    }

    private Optional<NameTemplate> template(NameFormat f) {
        return compiled.computeIfAbsent(f.template(), text -> {
            try {
                return Optional.of(NameTemplate.compile(text));
            } catch (IllegalArgumentException e) {
                return Optional.empty(); // saved before a rule it breaks: never reads a name
            }
        });
    }

    private Loaded loaded() {
        Loaded l = loaded;
        Instant now = clock.instant();
        if (l == null || Duration.between(l.at(), now).compareTo(FRESH) > 0) {
            Map<Integer, Choices> choices = new HashMap<>();
            for (Document d : mongo.findAll(Document.class, CHOICES)) {
                if (d.get("_id") instanceof Number id) {
                    choices.put(id.intValue(), new Choices(strings(d.get("offBuiltIn")), strings(d.get("offGeneral"))));
                }
            }
            l = new Loaded(List.copyOf(mongo.findAll(NameFormat.class)), Map.copyOf(choices), now);
            loaded = l;
        }
        return l;
    }

    private void forgetLoaded() {
        loaded = null;
    }

    private static Set<String> strings(Object value) {
        Set<String> out = new HashSet<>();
        if (value instanceof List<?> list) {
            list.forEach(v -> out.add(String.valueOf(v)));
        }
        return Set.copyOf(out);
    }

    private static List<NameFormat> sorted(List<NameFormat> formats) {
        return formats.stream().sorted(Comparator.comparingInt(NameFormat::place).thenComparing(NameFormat::id))
                .toList();
    }

    private String subject(NameFormat f) {
        if (f.seriesId() == null) {
            return f.template() + " (all series)";
        }
        String title = library.series(f.seriesId()).map(Series::title).orElse("series");
        return f.template() + " (" + title + ", " + f.seriesId() + ")";
    }

    private static Map<String, Object> values(NameFormat f) {
        Map<String, Object> v = new LinkedHashMap<>();
        if (f.seriesId() != null) {
            v.put("seriesId", f.seriesId());
        }
        v.put("template", f.template());
        v.put("note", f.note() == null ? "" : f.note());
        v.put("enabled", f.on());
        return v;
    }

    private static Map<String, Object> choiceValues(Choices c) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("offBuiltIn", String.join(", ", new TreeSet<>(c.offBuiltIn())));
        v.put("offGeneral", String.join(", ", new TreeSet<>(c.offGeneral())));
        return v;
    }

    private static String blank(String note) {
        return note == null || note.isBlank() ? null : note.strip();
    }
}
