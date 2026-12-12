package com.catacumbas69.catasonarr.service;

import static com.catacumbas69.catarr.service.YamlText.q;

import com.catacumbas69.catarr.config.CatarrProperties;
import com.catacumbas69.catarr.model.CustomFormat;
import com.catacumbas69.catarr.model.DelayProfile;
import com.catacumbas69.catarr.model.FormatItem;
import com.catacumbas69.catarr.model.ProfileLimits;
import com.catacumbas69.catarr.model.QualityDefinition;
import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.model.Specification;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.ProfileService;
import com.catacumbas69.catarr.service.QualityService;
import com.catacumbas69.catarr.service.RecyclarrMarks;
import com.catacumbas69.catarr.service.YamlText;
import com.catacumbas69.catarr.tasks.TaskTracker;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * catasonarr.yml (orch.md decision 152): what Recyclarr does not cover. Each profile's cap on each episode and which
 * profile is the default, the delay profiles, the sizes of the qualities the TRaSH Guides do not size, and the custom
 * formats the guides do not have, with their scores. Exported and imported from Settings and the API, and applied at
 * start from the file in {@code catarr.profiles.file} (a ConfigMap on meloes) when it changed since it was last
 * applied.
 */
@Service
public class CatasonarrFile {

    private static final Logger LOG = LoggerFactory.getLogger(CatasonarrFile.class);
    private static final String CONFIG = "catasonarr_config";
    private static final String APPLIED = "profilesFile";
    private static final String FILE_ACTOR = "catasonarr.yml";

    private final QualityService quality;
    private final ProfileService profiles;
    private final TagService tags;
    private final RecyclarrMarks marks;
    private final TaskTracker tracker;
    private final CatarrEvents events;
    private final MongoTemplate mongo;
    private final Clock clock;
    private final String file;
    private volatile boolean waiting;

    /**
     * Creates the service.
     *
     * @param quality quality profiles, sizes and custom formats
     * @param profiles delay profiles
     * @param tags tags
     * @param marks what is Recyclarr's
     * @param events events
     * @param mongo MongoDB, for what was applied at start
     * @param clock the time
     * @param properties the file read at start
     * @param tracker the runs System → Tasks shows
     */
    public CatasonarrFile(QualityService quality, ProfileService profiles, TagService tags, RecyclarrMarks marks,
                          CatarrEvents events, MongoTemplate mongo, Clock clock,
                          CatarrProperties properties, TaskTracker tracker) {
        this.tracker = tracker;
        this.quality = quality;
        this.profiles = profiles;
        this.tags = tags;
        this.marks = marks;
        this.events = events;
        this.mongo = mongo;
        this.clock = clock;
        this.file = properties.profiles() == null ? null : properties.profiles().file();
    }

    // ── Export ────────────────────────────────────────────────────────────────

    /**
     * Writes catasonarr.yml for the profiles that are Recyclarr's (decision 152): their cap and default, their own
     * custom formats, every delay profile and the sizes the guides do not have.
     *
     * @param actor who asked
     * @return the YAML
     */
    public String export(String actor) {
        Set<Integer> ids = marks.marked().profiles();
        Set<String> names = quality.profiles().stream().filter(p -> ids.contains(p.id()))
                .map(p -> p.name().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        String yaml = write(names, Set.of());
        events.action("profiles", "exported", FILE_ACTOR, actor, Map.of("profiles", quality.profiles().size()));
        return yaml;
    }

    /**
     * Writes catasonarr.yml for some profiles only, as the repository's file has them (orch.md decision 152): every
     * delay profile and every size the guides do not have, the own custom formats with a score in those profiles and
     * those named.
     *
     * @param names the profiles' names, lower case; {@code null} for every profile
     * @param formatNames own custom formats to write even without a score in those profiles, lower case
     * @return the YAML
     */
    public String write(Set<String> names, Set<String> formatNames) {
        return write(names, formatNames, null, null, null);
    }

    /**
     * Writes catasonarr.yml as the repository's file has it: only its parts, sizes and delay profiles.
     *
     * @param names the profiles' names, lower case; {@code null} for every profile
     * @param formatNames own custom formats to write even without a score in those profiles, lower case
     * @param sections the parts to write ({@code quality_profiles}, {@code quality_definitions},
     *        {@code delay_profiles}); {@code null} for all; custom formats are always written
     * @param sizes the qualities whose sizes to write, by name; {@code null} for all
     * @param delays the delay profiles to write, by their tags as {@code "tags [a, b]"}; {@code null} for all
     * @return the YAML
     */
    public String write(Set<String> names, Set<String> formatNames, Set<String> sections, Set<String> sizes,
                        Set<String> delays) {
        List<QualityProfile> chosen = quality.profiles().stream()
                .filter(p -> names == null || names.contains(p.name().toLowerCase(Locale.ROOT)))
                .toList();
        int defaultId = quality.defaultProfileId();
        Map<Integer, String> tagLabels = new HashMap<>();
        tags.all().forEach(t -> tagLabels.put(t.id(), t.label()));
        StringBuilder y = new StringBuilder();
        y.append("# What Recyclarr does not cover, for Catasonarr (orch.md decision 152). Written by Catasonarr.\n");
        y.append("# Profiles are named as in recyclarr.yml; a profile not listed here is left as it is.\n");
        y.append("catasonarr:\n");
        if (sections == null || sections.contains("quality_profiles")) {
            profiles(y, chosen, defaultId);
        }
        if (sections == null || sections.contains("quality_definitions")) {
            sizes(y, sizes);
        }
        if (sections == null || sections.contains("delay_profiles")) {
            delays(y, delays, tagLabels);
        }
        List<CustomFormat> own = quality.formats().stream().filter(f -> f.trashId() == null)
                .filter(f -> names == null || formatNames.contains(f.name().toLowerCase(Locale.ROOT))
                        || chosen.stream().anyMatch(p -> score(p, f.id()) != 0))
                .toList();
        y.append("  # The custom formats the TRaSH Guides do not have; theirs are in recyclarr.yml\n");
        y.append("  custom_formats:").append(own.isEmpty() ? " []\n" : "\n");
        for (CustomFormat f : own) {
            format(y, f, chosen);
        }
        return y.toString();
    }

    private void profiles(StringBuilder y, List<QualityProfile> chosen, int defaultId) {
        y.append("  quality_profiles:").append(chosen.isEmpty() ? " []\n" : "\n");
        for (QualityProfile p : chosen) {
            y.append("    - name: ").append(q(p.name())).append('\n');
            y.append("      default: ").append(p.id() == defaultId).append('\n');
            ProfileLimits l = quality.limits(p.id());
            y.append("      max_episode_size_mb: ").append(l.capped() ? l.maxEpisodeSizeMb() : 0).append('\n');
            y.append("      max_episode_size_up_to_minutes: ")
                    .append(l.upToMinutes() == null ? 0 : l.upToMinutes()).append('\n');
        }
    }

    private void sizes(StringBuilder y, Set<String> only) {
        y.append("  # The sizes (MB per minute) of the qualities the TRaSH Guides do not size; the others are in")
                .append(" recyclarr.yml\n  quality_definitions:\n");
        for (QualityDefinition d : quality.definitions()) {
            String name = RecyclarrFile.name(d.quality());
            if (RecyclarrFile.GUIDE_QUALITIES.contains(name) || only != null && !only.contains(name)) {
                continue;
            }
            y.append("    - name: ").append(q(name)).append('\n');
            y.append("      min: ").append(YamlText.number(d.minSize() == null ? 0 : d.minSize())).append('\n');
            y.append("      preferred: ").append(YamlText.size(d.preferredSize())).append('\n');
            y.append("      max: ").append(YamlText.size(d.maxSize())).append('\n');
        }
    }

    private void delays(StringBuilder y, Set<String> only, Map<Integer, String> tagLabels) {
        y.append("  # Tags by label; the delay profile with no tags is the default one\n  delay_profiles:\n");
        for (DelayProfile d : profiles.delayProfiles()) {
            List<String> labels = d.tags() == null ? List.of() : d.tags().stream()
                    .map(t -> tagLabels.getOrDefault(t, "" + t)).sorted().toList();
            if (only != null && !only.contains("tags " + labels)) {
                continue;
            }
            y.append("    - tags: [").append(labels.stream().map(YamlText::q).collect(Collectors.joining(", ")))
                    .append("]\n");
            y.append("      delay_minutes: ").append(d.torrentDelay()).append('\n');
            y.append("      bypass_if_highest_quality: ").append(d.bypassIfHighestQuality()).append('\n');
            y.append("      bypass_if_above_custom_format_score: ").append(d.bypassIfAboveCustomFormatScore())
                    .append('\n');
            y.append("      minimum_custom_format_score: ").append(d.minimumCustomFormatScore()).append('\n');
        }
    }

    private static int score(QualityProfile p, int format) {
        return p.formatItems() == null ? 0 : p.formatItems().stream().filter(i -> i.format() == format)
                .mapToInt(FormatItem::score).findFirst().orElse(0);
    }

    private static void format(StringBuilder y, CustomFormat f, List<QualityProfile> all) {
        y.append("    - name: ").append(q(f.name())).append('\n');
        y.append("      include_when_renaming: ").append(f.includeCustomFormatWhenRenaming()).append('\n');
        y.append("      specifications:\n");
        for (Specification s : f.specifications()) {
            y.append("        - name: ").append(q(s.name())).append('\n');
            y.append("          implementation: ").append(q(s.implementation())).append('\n');
            y.append("          negate: ").append(s.negate()).append('\n');
            y.append("          required: ").append(s.required()).append('\n');
            y.append("          fields:");
            if (s.values() == null || s.values().isEmpty()) {
                y.append(" {}\n");
                continue;
            }
            y.append('\n');
            s.values().forEach((k, v) -> y.append("            ").append(k).append(": ")
                    .append(YamlText.scalar(v)).append('\n'));
        }
        List<String> scores = new ArrayList<>();
        for (QualityProfile p : all) {
            int score = score(p, f.id());
            if (score != 0) {
                scores.add("        - profile: " + q(p.name()) + "\n          score: " + score + "\n");
            }
        }
        y.append("      scores:").append(scores.isEmpty() ? " []\n" : "\n");
        scores.forEach(y::append);
    }

    // ── Import ────────────────────────────────────────────────────────────────

    /**
     * What an import did.
     *
     * @param changes what changed, one line each
     * @param warnings what was left out, one line each
     * @param missingProfiles the profiles named that do not exist (yet)
     */
    public record Result(List<String> changes, List<String> warnings, List<String> missingProfiles) {
    }

    /**
     * Reads catasonarr.yml and applies it.
     *
     * @param text the YAML
     * @param actor who did it
     * @return what changed and what was left out
     */
    public Result importText(String text, String actor) {
        Map<String, Object> root = YamlText.load(text);
        List<String> changes = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String key : root.keySet()) {
            if (!"catasonarr".equals(key)) {
                warnings.add("'" + key + "' is not read: only catasonarr is");
            }
        }
        Map<String, Object> top = YamlText.map(root.get("catasonarr"), "catasonarr");
        for (String key : top.keySet()) {
            if (!Set.of("quality_profiles", "quality_definitions", "delay_profiles", "custom_formats").contains(key)) {
                warnings.add("'" + key + "' is not supported and was left out");
            }
        }
        sizes(YamlText.list(top.get("quality_definitions"), "quality_definitions"), actor, changes, warnings);
        formats(YamlText.list(top.get("custom_formats"), "custom_formats"), actor, changes, warnings, missing);
        profiles(YamlText.list(top.get("quality_profiles"), "quality_profiles"), actor, changes, warnings, missing);
        delays(YamlText.list(top.get("delay_profiles"), "delay_profiles"), actor, changes);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("changes", changes);
        details.put("warnings", warnings);
        details.put("missingProfiles", missing);
        events.action("profiles", "imported", FILE_ACTOR, actor, details);
        return new Result(changes, warnings, missing.stream().distinct().toList());
    }

    private void profiles(List<Object> entries, String actor, List<String> changes, List<String> warnings,
                          List<String> missing) {
        String chosenDefault = null;
        for (Object o : entries) {
            Map<String, Object> entry = YamlText.map(o, "a quality profile");
            String name = YamlText.text(entry.get("name"));
            Optional<QualityProfile> p = name == null ? Optional.empty() : quality.profileNamed(name);
            if (p.isEmpty()) {
                missing.add(String.valueOf(name));
                continue;
            }
            for (String key : entry.keySet()) {
                if (!Set.of("name", "default", "max_episode_size_mb", "max_episode_size_up_to_minutes")
                        .contains(key)) {
                    warnings.add("Profile " + name + ": '" + key + "' is not supported and was left out");
                }
            }
            Integer max = YamlText.integer(entry.get("max_episode_size_mb"), name + " max_episode_size_mb");
            Integer upTo = YamlText.integer(entry.get("max_episode_size_up_to_minutes"),
                    name + " max_episode_size_up_to_minutes");
            ProfileLimits before = quality.limits(p.get().id());
            ProfileLimits after = quality.setLimits(p.get().id(), max, upTo, actor);
            if (!after.equals(before)) {
                changes.add("Cap on each episode of " + name + ": " + (after.capped() ? after.maxEpisodeSizeMb()
                        + " MB" + (after.upToMinutes() == null ? "" : " up to " + after.upToMinutes() + " min")
                        : "none"));
            }
            if (Boolean.TRUE.equals(YamlText.bool(entry.get("default"), name + " default"))) {
                if (chosenDefault != null) {
                    warnings.add("Only one profile can be the default: " + chosenDefault + " is kept");
                    continue;
                }
                chosenDefault = name;
                if (quality.defaultProfileId() != p.get().id()) {
                    quality.setDefaultProfile(p.get().id(), actor);
                    changes.add("Default profile: " + name);
                }
            }
        }
    }

    private void sizes(List<Object> entries, String actor, List<String> changes, List<String> warnings) {
        Map<Integer, QualityDefinition> byQuality = new HashMap<>();
        quality.definitions().forEach(d -> byQuality.put(d.quality(), d));
        List<QualityDefinition> changed = new ArrayList<>();
        for (Object o : entries) {
            Map<String, Object> entry = YamlText.map(o, "a quality size");
            String name = YamlText.text(entry.get("name"));
            QualityDefinition d = name == null ? null
                    : RecyclarrFile.qualityId(name).map(byQuality::get).orElse(null);
            if (d == null) {
                warnings.add("Unknown quality in quality_definitions: " + name);
                continue;
            }
            Double min = entry.containsKey("min") ? YamlText.size(entry.get("min"), name + " min") : d.minSize();
            Double max = entry.containsKey("max") ? YamlText.size(entry.get("max"), name + " max") : d.maxSize();
            Double preferred = entry.containsKey("preferred")
                    ? YamlText.size(entry.get("preferred"), name + " preferred") : d.preferredSize();
            QualityDefinition after = new QualityDefinition(d.id(), d.quality(), d.title(), min, max, preferred);
            if (!after.equals(d)) {
                changed.add(after);
                changes.add("Sizes of " + name + ": " + YamlText.size(min) + " / " + YamlText.size(preferred) + " / "
                        + YamlText.size(max) + " MB/min");
            }
        }
        if (!changed.isEmpty()) {
            quality.updateDefinitions(changed, actor);
        }
    }

    private void formats(List<Object> entries, String actor, List<String> changes, List<String> warnings,
                         List<String> missing) {
        for (Object o : entries) {
            Map<String, Object> entry = YamlText.map(o, "a custom format");
            String name = YamlText.text(entry.get("name"));
            if (name == null || name.isBlank()) {
                warnings.add("A custom format without a name was left out");
                continue;
            }
            List<Specification> specs = new ArrayList<>();
            for (Object s : YamlText.list(entry.get("specifications"), name + " specifications")) {
                Map<String, Object> spec = YamlText.map(s, name + ": a condition");
                specs.add(new Specification(YamlText.text(spec.get("implementation")),
                        YamlText.text(spec.get("name")),
                        Boolean.TRUE.equals(YamlText.bool(spec.get("negate"), name + " negate")),
                        Boolean.TRUE.equals(YamlText.bool(spec.get("required"), name + " required")),
                        new LinkedHashMap<>(YamlText.map(spec.get("fields"), name + " fields"))));
            }
            boolean renaming = Boolean.TRUE.equals(YamlText.bool(entry.get("include_when_renaming"),
                    name + " include_when_renaming"));
            Optional<CustomFormat> kept = quality.formatNamed(name);
            CustomFormat saved;
            if (kept.isEmpty()) {
                saved = quality.addFormat(new CustomFormat(0, name, renaming, specs), actor);
                changes.add("Custom format " + name + " added");
            } else {
                CustomFormat wanted = new CustomFormat(kept.get().id(), kept.get().name(), renaming, specs,
                        kept.get().trashId());
                saved = kept.get();
                if (!wanted.equals(kept.get())) {
                    saved = quality.updateFormat(kept.get().id(), wanted, actor);
                    changes.add("Custom format " + name + " updated");
                }
            }
            for (Object s : YamlText.list(entry.get("scores"), name + " scores")) {
                Map<String, Object> score = YamlText.map(s, name + ": a score");
                String profile = YamlText.text(score.get("profile"));
                Integer points = YamlText.integer(score.get("score"), name + " score");
                Optional<QualityProfile> p = profile == null ? Optional.empty() : quality.profileNamed(profile);
                if (p.isEmpty()) {
                    missing.add(String.valueOf(profile));
                    continue;
                }
                QualityProfile after = quality.setScores(p.get().id(),
                        Map.of(saved.id(), points == null ? 0 : points), actor);
                if (!after.equals(p.get())) {
                    changes.add("Score of " + name + " in " + p.get().name() + ": " + points);
                }
            }
        }
    }

    private void delays(List<Object> entries, String actor, List<String> changes) {
        List<DelayProfile> kept = profiles.delayProfiles();
        for (Object o : entries) {
            Map<String, Object> entry = YamlText.map(o, "a delay profile");
            Set<Integer> wantedTags = new TreeSet<>();
            for (Object label : YamlText.list(entry.get("tags"), "delay profile tags")) {
                wantedTags.add(tags.add(label.toString(), actor).id());
            }
            Optional<DelayProfile> same = kept.stream().filter(d -> wantedTags.isEmpty() ? d.id() == 1
                    : new TreeSet<>(d.tags() == null ? Set.of() : d.tags()).equals(wantedTags)).findFirst();
            Integer delay = YamlText.integer(entry.get("delay_minutes"), "delay_minutes");
            Boolean highest = YamlText.bool(entry.get("bypass_if_highest_quality"), "bypass_if_highest_quality");
            Boolean above = YamlText.bool(entry.get("bypass_if_above_custom_format_score"),
                    "bypass_if_above_custom_format_score");
            Integer minimum = YamlText.integer(entry.get("minimum_custom_format_score"),
                    "minimum_custom_format_score");
            DelayProfile base = same.orElse(ProfileService.DEFAULT_DELAY);
            DelayProfile wanted = new DelayProfile(same.map(DelayProfile::id).orElse(0), false, true, "torrent", 0,
                    delay != null ? delay : base.torrentDelay(), base.order(),
                    highest != null ? highest : base.bypassIfHighestQuality(),
                    above != null ? above : base.bypassIfAboveCustomFormatScore(),
                    minimum != null ? minimum : base.minimumCustomFormatScore(),
                    wantedTags.isEmpty() ? Set.of() : new LinkedHashSet<>(wantedTags));
            if (same.isPresent() && sameDelay(same.get(), wanted)) {
                continue;
            }
            DelayProfile saved = profiles.saveDelayProfile(wanted.id(), wanted, actor);
            changes.add((same.isPresent() ? "Delay profile " : "New delay profile ") + saved.id() + ": "
                    + saved.torrentDelay() + " min");
        }
    }

    private static boolean sameDelay(DelayProfile a, DelayProfile b) {
        return a.torrentDelay() == b.torrentDelay() && a.bypassIfHighestQuality() == b.bypassIfHighestQuality()
                && a.bypassIfAboveCustomFormatScore() == b.bypassIfAboveCustomFormatScore()
                && a.minimumCustomFormatScore() == b.minimumCustomFormatScore();
    }

    // ── The file read at start ───────────────────────────────────────────────

    /** At start: applies the file when it changed since it was last applied whole. */
    @EventListener(ApplicationReadyEvent.class)
    public void started() {
        applyFile("start");
    }

    /**
     * When a profile is added (Recyclarr creates the profiles the file names), the file is applied again if it named
     * profiles that did not exist then.
     *
     * @param changed the change
     */
    @EventListener
    public void changed(CatarrEvents.Changed changed) {
        if (waiting && "qualityprofile".equals(changed.entity()) && "added".equals(changed.action())) {
            applyFile("profile added");
        }
    }

    /**
     * Applies the file, if there is one and it changed.
     *
     * @param why why now, for the log
     * @return what was done, or {@code null} when nothing was
     */
    synchronized Result applyFile(String why) {
        if (!StringUtils.hasText(file)) {
            return null;
        }
        Path path = Path.of(file);
        String text;
        try {
            if (!Files.isRegularFile(path)) {
                LOG.info("No {} at {}: nothing to apply", FILE_ACTOR, path);
                return null;
            }
            text = Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.warn("{} could not be read: {}", path, e.getMessage());
            return null;
        }
        String hash = sha256(text);
        Document applied = mongo.findById(APPLIED, Document.class, CONFIG);
        if (applied != null && hash.equals(applied.getString("sha256")) && !waiting) {
            return null;
        }
        try {
            Result[] done = new Result[1];
            // A run in System → Tasks (orch.md decision 153)
            tracker.run("catasonarr-yml", "Apply catasonarr.yml", "internal", "start".equals(why) ? "start" : "event",
                    FILE_ACTOR, () -> {
                        done[0] = importText(text, FILE_ACTOR);
                        return done[0].changes().size() + " changes" + (done[0].missingProfiles().isEmpty() ? ""
                                : "; waiting for " + String.join(", ", done[0].missingProfiles()));
                    });
            Result result = done[0];
            waiting = !result.missingProfiles().isEmpty();
            if (waiting) {
                LOG.info("{} ({}): profiles not there yet, applied again when they are: {}", FILE_ACTOR, why,
                        result.missingProfiles());
            } else {
                mongo.save(new Document("_id", APPLIED).append("sha256", hash)
                        .append("appliedAt", Date.from(clock.instant())), CONFIG);
                LOG.info("{} applied ({}): {} changes", FILE_ACTOR, why, result.changes().size());
            }
            return result;
        } catch (BadRequestException e) {
            waiting = false;
            LOG.warn("{} not applied: {}", FILE_ACTOR, e.getMessage());
            events.action("profiles", "importFailed", FILE_ACTOR, FILE_ACTOR, Map.of("error", e.getMessage()));
            return null;
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Whether the file read at start named profiles that do not exist yet.
     *
     * @return {@code true} while it waits for them
     */
    public boolean waiting() {
        return waiting;
    }
}
