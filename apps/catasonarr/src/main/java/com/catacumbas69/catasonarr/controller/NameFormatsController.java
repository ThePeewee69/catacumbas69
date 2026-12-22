package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catasonarr.decision.ReleaseMatcher;
import com.catacumbas69.catasonarr.formats.BuiltInFormats;
import com.catacumbas69.catasonarr.formats.NameFormat;
import com.catacumbas69.catasonarr.formats.NameFormats;
import com.catacumbas69.catasonarr.formats.NameTags;
import com.catacumbas69.catasonarr.formats.NameTemplate;
import com.catacumbas69.catasonarr.media.ManualFiles;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.parser.ParsedEpisodeInfo;
import com.catacumbas69.catasonarr.service.SeriesService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * File name formats (orch.md decision 209): the general ones (Settings → Media → File name formats) and a series'
 * (its Edit…), the tags they are written with, Sonarr's built-in ones, a series' choices of those it does not use, the
 * test of a name and the preview of a format on a series' files no episode has. Every change is audited.
 */
@Tag(name = "File name formats (Catasonarr's own)")
@RestController
public class NameFormatsController {

    private static final String SERIES_FORMATS = "/api/v1/series/{id}/nameformats";

    private final NameFormats formats;
    private final SeriesService series;
    private final ReleaseMatcher matcher;
    private final ManualFiles manual;

    /**
     * A format to add or change.
     *
     * @param template the format, with its tags
     * @param note what it is for, or {@code null}
     * @param enabled whether it is used (changes only)
     */
    public record FormatRequest(String template, String note, Boolean enabled) {
    }

    /**
     * A name to test.
     *
     * @param name a file's name or path, or a release's title
     * @param template a format not saved to test it with, or {@code null} for every format, as Catasonarr reads
     * @param seriesId the series, for its formats and its episodes, or {@code null}
     */
    public record TestRequest(String name, String template, Integer seriesId) {
    }

    /**
     * A series' choices.
     *
     * @param offBuiltIn the built-in formats it does not use, by id
     * @param offGeneral the general formats it does not use, by id
     */
    public record ChoicesRequest(Set<String> offBuiltIn, Set<String> offGeneral) {
    }

    /**
     * Creates the controller.
     *
     * @param formats the formats
     * @param series the series
     * @param matcher a name's episodes
     * @param manual a series' files no episode has, for the preview
     */
    public NameFormatsController(NameFormats formats, SeriesService series, ReleaseMatcher matcher,
                                 ManualFiles manual) {
        this.formats = formats;
        this.series = series;
        this.matcher = matcher;
        this.manual = manual;
    }

    /**
     * The general formats, the tags and the built-in formats.
     *
     * @return {@code general}, {@code tags} and {@code builtIn}
     */
    @Operation(summary = "The general file name formats, the tags and Sonarr's built-in formats")
    @GetMapping("/api/v1/nameformats")
    public Map<String, Object> general() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("general", formats.general().stream().map(NameFormatsController::json).toList());
        out.put("tags", NameTags.ALL);
        out.put("builtIn", BuiltInFormats.all().stream().map(b -> builtIn(b, false)).toList());
        return out;
    }

    /**
     * Adds a general format, last of the list. Audited.
     *
     * @param body {@code template} and {@code note}
     * @param principal who
     * @param request the request
     * @return the format
     */
    @Operation(summary = "Add a general file name format")
    @PostMapping("/api/v1/nameformats")
    public Map<String, Object> addGeneral(@RequestBody FormatRequest body, Principal principal,
                                          HttpServletRequest request) {
        return json(formats.add(null, body.template(), body.note(), RequestActor.of(principal, request)));
    }

    /**
     * Changes a format, general or a series': what it is, its note, whether it is used. Audited.
     *
     * @param formatId the format
     * @param body {@code template}, {@code note}, {@code enabled}: those given change
     * @param principal who
     * @param request the request
     * @return the format
     */
    @Operation(summary = "Change a file name format")
    @PutMapping("/api/v1/nameformats/{formatId}")
    public Map<String, Object> update(@PathVariable String formatId, @RequestBody FormatRequest body,
                                      Principal principal, HttpServletRequest request) {
        return json(formats.update(formatId, body.template(), body.note(), body.enabled(),
                RequestActor.of(principal, request)));
    }

    /**
     * Deletes a format, general or a series'. Audited.
     *
     * @param formatId the format
     * @param principal who
     * @param request the request
     * @return no content
     */
    @Operation(summary = "Delete a file name format")
    @DeleteMapping("/api/v1/nameformats/{formatId}")
    public ResponseEntity<Void> delete(@PathVariable String formatId, Principal principal,
                                       HttpServletRequest request) {
        formats.delete(formatId, RequestActor.of(principal, request));
        return ResponseEntity.noContent().build();
    }

    /**
     * Puts the general formats in a new order. Audited.
     *
     * @param body {@code ids}: the formats, in the new order
     * @param principal who
     * @param request the request
     * @return the general formats, in their new order
     */
    @Operation(summary = "Order the general file name formats")
    @PutMapping("/api/v1/nameformats/order")
    public List<Map<String, Object>> orderGeneral(@RequestBody Map<String, List<String>> body, Principal principal,
                                                  HttpServletRequest request) {
        return formats.reorder(null, body.getOrDefault("ids", List.of()), RequestActor.of(principal, request))
                .stream().map(NameFormatsController::json).toList();
    }

    /**
     * Tests a name: with a format not saved, or as Catasonarr reads it (the series' formats, the general ones, the
     * built-in ones); what each tag read, which format read it and, with a series, its episodes.
     *
     * @param body {@code name}, {@code template}, {@code seriesId}
     * @return {@code matched}, {@code kind}, {@code format}, {@code builtIn}, {@code tags}, {@code read},
     *         {@code episodes}, {@code expression}
     */
    @Operation(summary = "Test a name with a file name format, or with every format")
    @PostMapping("/api/v1/nameformats/test")
    public Map<String, Object> test(@RequestBody TestRequest body) {
        if (body.name() == null || body.name().isBlank()) {
            throw new BadRequestException("name", "Write a name to test");
        }
        Series s = body.seriesId() == null ? null : series.get(body.seriesId());
        String name = body.name().strip();
        Map<String, Object> out = new LinkedHashMap<>();
        NameFormats.Read read;
        if (body.template() != null && !body.template().isBlank()) {
            NameTemplate t = NameFormats.compileOrRefuse(body.template());
            out.put("expression", t.expression());
            read = formats.readWith(t, name, s).orElse(null);
        } else {
            read = formats.readFile(name, s);
        }
        ParsedEpisodeInfo info = read == null ? null : read.info();
        out.put("matched", info != null);
        out.put("kind", read == null ? null : read.kind());
        out.put("format", read == null || read.format() == null || read.format().id() == null ? null
                : json(read.format()));
        out.put("builtIn", read == null || read.builtIn() == null ? null
                : builtIn(BuiltInFormats.all().get(read.builtIn()), false));
        out.put("tags", read == null || read.reading() == null ? Map.of() : read.reading().values());
        out.put("read", info == null ? null : said(info));
        out.put("episodes", info == null || s == null || info.fullSeason ? List.of()
                : matcher.episodesFor(info, s).stream().map(NameFormatsController::episode).toList());
        return out;
    }

    /**
     * A series' formats, the general ones and the built-in ones, with those it does not use.
     *
     * @param id the series
     * @return {@code own}, {@code general} (each with {@code off}), {@code builtIn} (each with {@code off})
     */
    @Operation(summary = "A series' file name formats, and the general and built-in ones it uses")
    @GetMapping(SERIES_FORMATS)
    public Map<String, Object> ofSeries(@PathVariable int id) {
        Series s = series.get(id);
        NameFormats.Choices c = formats.choices(s.id());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("own", formats.ofSeries(s.id()).stream().map(NameFormatsController::json).toList());
        out.put("general", formats.general().stream().map(f -> {
            Map<String, Object> m = json(f);
            m.put("off", c.offGeneral().contains(f.id()));
            return m;
        }).toList());
        out.put("builtIn", BuiltInFormats.all().stream().map(b -> builtIn(b, c.offBuiltIn().contains(b.id())))
                .toList());
        return out;
    }

    /**
     * Adds a format of a series, last of its list. Audited.
     *
     * @param id the series
     * @param body {@code template} and {@code note}
     * @param principal who
     * @param request the request
     * @return the format
     */
    @Operation(summary = "Add a file name format to a series")
    @PostMapping(SERIES_FORMATS)
    public Map<String, Object> addToSeries(@PathVariable int id, @RequestBody FormatRequest body,
                                           Principal principal, HttpServletRequest request) {
        return json(formats.add(series.get(id), body.template(), body.note(), RequestActor.of(principal, request)));
    }

    /**
     * Puts a series' formats in a new order. Audited.
     *
     * @param id the series
     * @param body {@code ids}: its formats, in the new order
     * @param principal who
     * @param request the request
     * @return its formats, in their new order
     */
    @Operation(summary = "Order a series' file name formats")
    @PutMapping(SERIES_FORMATS + "/order")
    public List<Map<String, Object>> orderSeries(@PathVariable int id, @RequestBody Map<String, List<String>> body,
                                                 Principal principal, HttpServletRequest request) {
        return formats.reorder(series.get(id), body.getOrDefault("ids", List.of()),
                RequestActor.of(principal, request)).stream().map(NameFormatsController::json).toList();
    }

    /**
     * Sets the general and built-in formats a series does not use. Audited.
     *
     * @param id the series
     * @param body {@code offBuiltIn} and {@code offGeneral}, by id
     * @param principal who
     * @param request the request
     * @return the series' formats, as {@link #ofSeries(int)}
     */
    @Operation(summary = "Set the general and built-in file name formats a series does not use")
    @PutMapping(SERIES_FORMATS + "/choices")
    public Map<String, Object> choose(@PathVariable int id, @RequestBody ChoicesRequest body, Principal principal,
                                      HttpServletRequest request) {
        formats.choose(series.get(id), body.offBuiltIn(), body.offGeneral(), RequestActor.of(principal, request));
        return ofSeries(id);
    }

    /**
     * What a format not saved would read in a series' files no episode has: each file, what it read, its episodes,
     * and how many would then have one.
     *
     * @param id the series
     * @param body {@code template}
     * @return {@code files} (each {@code file}, {@code now}, {@code read}, {@code episodes}, {@code fits}),
     *         {@code total}, {@code fits} and {@code fitNow}
     */
    @Operation(summary = "Preview a file name format on a series' files no episode has")
    @PostMapping(SERIES_FORMATS + "/preview")
    public Map<String, Object> preview(@PathVariable int id, @RequestBody FormatRequest body) {
        Series s = series.get(id);
        NameTemplate t = NameFormats.compileOrRefuse(body.template());
        List<Map<String, Object>> rows = new ArrayList<>();
        int fits = 0;
        int fitNow = 0;
        Object listed = manual.list(s).get("files");
        List<?> files = listed instanceof List<?> l ? l : List.of();
        for (Object o : files) {
            if (!(o instanceof Map<?, ?> f)) {
                continue;
            }
            String file = String.valueOf(f.get("file"));
            String now = f.get("episodes") == null ? "" : String.valueOf(f.get("episodes"));
            Optional<NameFormats.Read> read = formats.readWith(t, file, s);
            List<Episode> episodes = read.map(NameFormats.Read::info).filter(i -> !i.fullSeason)
                    .map(i -> matcher.episodesFor(i, s)).orElse(List.of());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("file", file);
            row.put("now", now);
            row.put("read", read.map(r -> said(r.info())).orElse(null));
            row.put("tags", read.map(r -> r.reading().values()).orElse(Map.of()));
            row.put("episodes", episodes.stream().map(NameFormatsController::episode).toList());
            row.put("fits", !episodes.isEmpty());
            fits += episodes.isEmpty() ? 0 : 1;
            fitNow += now.isEmpty() ? 0 : 1;
            rows.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("files", rows);
        out.put("total", rows.size());
        out.put("fits", fits);
        out.put("fitNow", fitNow);
        return out;
    }

    private static Map<String, Object> json(NameFormat f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", f.id());
        m.put("seriesId", f.seriesId());
        m.put("template", f.template());
        m.put("note", f.note());
        m.put("enabled", f.on());
        m.put("order", f.place());
        m.put("updatedAt", f.updatedAt());
        try {
            NameTemplate.compile(f.template());
            m.put("error", null);
        } catch (IllegalArgumentException e) {
            m.put("error", e.getMessage());
        }
        return m;
    }

    private static Map<String, Object> builtIn(BuiltInFormats.Format b, boolean off) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", b.id());
        m.put("place", b.place());
        m.put("description", b.description());
        m.put("example", b.example());
        m.put("off", off);
        return m;
    }

    private static Map<String, Object> episode(Episode e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.id());
        m.put("label", String.format(Locale.ROOT, "S%02dE%02d", e.seasonNumber(), e.episodeNumber()));
        m.put("title", e.title() == null ? "" : e.title());
        return m;
    }

    /** What a name says, in short: {@code S02E07}, {@code S01E01-E03}, {@code #19}, a date, a season. */
    private static String said(ParsedEpisodeInfo p) {
        if (p.fullSeason) {
            return String.format(Locale.ROOT, "Season %d", p.seasonNumber);
        }
        if (p.isDaily()) {
            return p.airDate;
        }
        if (p.episodeNumbers.length > 0) {
            String first = String.format(Locale.ROOT, "S%02dE%02d", p.seasonNumber, p.episodeNumbers[0]);
            return p.episodeNumbers.length == 1 ? first : first + String.format(Locale.ROOT, "-E%02d",
                    p.episodeNumbers[p.episodeNumbers.length - 1]);
        }
        if (p.absoluteEpisodeNumbers.length > 0) {
            return "#" + Arrays.stream(p.absoluteEpisodeNumbers).mapToObj(String::valueOf)
                    .collect(Collectors.joining("-#")) + " in the series";
        }
        return p.special ? "a special" : "nothing";
    }
}
