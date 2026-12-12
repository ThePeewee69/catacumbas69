package com.catacumbas69.catasonarr.service;

import static com.catacumbas69.catarr.service.YamlText.q;

import com.catacumbas69.catarr.model.CustomFormat;
import com.catacumbas69.catarr.model.FormatItem;
import com.catacumbas69.catarr.model.ProfileItem;
import com.catacumbas69.catarr.model.QualityDefinition;
import com.catacumbas69.catarr.model.QualityProfile;
import com.catacumbas69.catarr.quality.Qualities;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catarr.service.QualityService;
import com.catacumbas69.catarr.service.RecyclarrMarks;
import com.catacumbas69.catarr.service.TrashGuides;
import com.catacumbas69.catarr.service.YamlText;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * recyclarr.yml (orch.md decision 152): Catasonarr's quality profiles, quality sizes and the custom formats the TRaSH
 * Guides have, written as Recyclarr's configuration, and read back. Recyclarr syncs the same file into Catasonarr
 * through {@code /recyclarr}; reading it here does what Recyclarr would do, for the parts Catasonarr supports.
 */
@Service
public class RecyclarrFile {

    /** The qualities the TRaSH Guides size for series; the others' sizes go to catasonarr.yml. */
    static final List<String> GUIDE_QUALITIES = List.of("HDTV-720p", "HDTV-1080p", "WEBRip-720p", "WEBDL-720p",
            "Bluray-720p", "WEBRip-1080p", "WEBDL-1080p", "Bluray-1080p", "Bluray-1080p Remux", "HDTV-2160p",
            "WEBRip-2160p", "WEBDL-2160p", "Bluray-2160p", "Bluray-2160p Remux");

    private static final int FIRST_GROUP_ID = 1000;

    /**
     * What an import did.
     *
     * @param changes what changed, one line each
     * @param warnings what was left out, one line each
     */
    public record Result(List<String> changes, List<String> warnings) {
    }

    private final QualityService quality;
    private final TrashGuides trash;
    private final CatarrEvents events;
    private final RecyclarrMarks marks;

    /**
     * Creates the service.
     *
     * @param quality profiles, sizes and custom formats
     * @param trash the TRaSH Guides
     * @param events events
     * @param marks what is Recyclarr's
     */
    public RecyclarrFile(QualityService quality, TrashGuides trash, CatarrEvents events, RecyclarrMarks marks) {
        this.quality = quality;
        this.trash = trash;
        this.events = events;
        this.marks = marks;
    }

    // ── Export ────────────────────────────────────────────────────────────────

    /**
     * Writes recyclarr.yml with what is Recyclarr's (decision 152): the profiles marked, their custom formats with a
     * {@code trash_id}, and the formats marked. Custom formats with no {@code trash_id} are first matched by name
     * with the guides; those the guides do not have go to catasonarr.yml.
     *
     * @param actor who asked
     * @return the YAML
     */
    public String export(String actor) {
        if (quality.formats().stream().anyMatch(f -> f.trashId() == null)) {
            try {
                trash.match(actor);
            } catch (BadRequestException e) {
                // GitHub could not be reached: export what has an id already
            }
        }
        Set<String> profiles = markedProfiles();
        String yaml = write(profiles, markedTrashIds());
        events.action("profiles", "exported", "recyclarr.yml", actor, Map.of("profiles", profiles.size()));
        return yaml;
    }

    /**
     * The names of the profiles marked as Recyclarr's, lower case.
     *
     * @return the names
     */
    Set<String> markedProfiles() {
        Set<Integer> ids = marks.marked().profiles();
        return quality.profiles().stream().filter(p -> ids.contains(p.id()))
                .map(p -> p.name().toLowerCase(Locale.ROOT)).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private Set<String> markedTrashIds() {
        Set<Integer> ids = marks.marked().formats();
        return quality.formats().stream().filter(f -> ids.contains(f.id()) && f.trashId() != null)
                .map(f -> f.trashId().toLowerCase(Locale.ROOT))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Writes recyclarr.yml for some profiles only, as the repository's file has them (orch.md decision 152): their
     * custom formats with a {@code trash_id} and a score in them, the formats named, and every size the guides have.
     *
     * @param profiles the profiles' names, lower case; {@code null} for every profile
     * @param trashIds {@code trash_id}s to write even without a score in those profiles, lower case
     * @return the YAML
     */
    public String write(Set<String> profiles, Set<String> trashIds) {
        return write(profiles, trashIds, true);
    }

    /**
     * Writes recyclarr.yml for some profiles only, with or without the sizes.
     *
     * @param profiles the profiles' names, lower case; {@code null} for every profile
     * @param trashIds {@code trash_id}s to write even without a score in those profiles, lower case
     * @param sizes whether to write {@code quality_definition}
     * @return the YAML
     */
    public String write(Set<String> profiles, Set<String> trashIds, boolean sizes) {
        List<QualityProfile> chosen = quality.profiles().stream()
                .filter(p -> profiles == null || profiles.contains(p.name().toLowerCase(Locale.ROOT))).toList();
        List<CustomFormat> formats = quality.formats();
        List<String> own = formats.stream().filter(f -> f.trashId() == null)
                .filter(f -> chosen.stream().anyMatch(p -> score(p, f.id()) != 0)).map(CustomFormat::name).toList();
        StringBuilder y = new StringBuilder();
        y.append("# Catasonarr's quality profiles, sizes and custom formats, for Recyclarr (orch.md decision 152).\n");
        y.append("# Written by Catasonarr. What Recyclarr does not cover (the cap on each episode, the default")
                .append(" profile,\n# delay profiles, other sizes and custom formats the TRaSH Guides do not have) is")
                .append(" in catasonarr.yml.\n");
        y.append("sonarr:\n  catasonarr:\n");
        y.append("    base_url: !env_var CATASONARR_URL\n");
        y.append("    api_key: !env_var CATASONARR_API_KEY\n");
        y.append("    delete_old_custom_formats: false\n");
        if (sizes) {
            y.append("    quality_definition:\n      type: series\n      qualities:\n");
        }
        for (QualityDefinition d : sizes ? quality.definitions() : List.<QualityDefinition>of()) {
            String name = name(d.quality());
            if (!GUIDE_QUALITIES.contains(name)) {
                continue;
            }
            y.append("        - name: ").append(q(name)).append('\n');
            y.append("          min: ").append(YamlText.number(d.minSize() == null ? 0 : d.minSize())).append('\n');
            y.append("          preferred: ").append(YamlText.size(d.preferredSize())).append('\n');
            y.append("          max: ").append(YamlText.size(d.maxSize())).append('\n');
        }
        List<CustomFormat> guided = formats.stream().filter(f -> f.trashId() != null)
                .filter(f -> profiles == null || trashIds.contains(f.trashId().toLowerCase(Locale.ROOT))
                        || chosen.stream().anyMatch(p -> score(p, f.id()) != 0))
                .toList();
        if (!guided.isEmpty()) {
            y.append("    custom_formats:\n");
        }
        for (CustomFormat f : guided) {
            y.append("      - trash_ids:\n          - ").append(q(f.trashId())).append("  # ")
                    .append(f.name().replace('\n', ' ')).append('\n');
            List<String> assigned = new ArrayList<>();
            for (QualityProfile p : chosen) {
                int score = score(p, f.id());
                if (score != 0) {
                    assigned.add("          - name: " + q(p.name()) + "\n            score: " + score + "\n");
                }
            }
            if (!assigned.isEmpty()) {
                y.append("        assign_scores_to:\n");
                assigned.forEach(y::append);
            }
        }
        y.append("    quality_profiles:").append(chosen.isEmpty() ? " []\n" : "\n");
        for (QualityProfile p : chosen) {
            profile(y, p, own);
        }
        return y.toString();
    }

    private static void profile(StringBuilder y, QualityProfile p, List<String> own) {
        y.append("      - name: ").append(q(p.name())).append('\n');
        y.append("        reset_unmatched_scores:\n          enabled: true\n");
        if (!own.isEmpty()) {
            y.append("          except:\n");
            own.forEach(n -> y.append("            - ").append(q(n)).append('\n'));
        }
        y.append("        upgrade:\n");
        y.append("          allowed: ").append(p.upgradeAllowed()).append('\n');
        y.append("          until_quality: ").append(q(itemName(p, p.cutoff()))).append('\n');
        y.append("          until_score: ").append(p.cutoffFormatScore()).append('\n');
        y.append("        min_format_score: ").append(p.minFormatScore()).append('\n');
        y.append("        min_upgrade_format_score: ").append(p.minUpgradeFormatScore()).append('\n');
        y.append("        quality_sort: top\n");
        y.append("        qualities:\n");
        List<ProfileItem> top = new ArrayList<>(p.items());
        Collections.reverse(top);
        for (ProfileItem item : top) {
            boolean group = item.quality() == null;
            y.append("          - name: ").append(q(group ? item.name() : name(item.quality()))).append('\n');
            if (!item.allowed()) {
                y.append("            enabled: false\n");
            }
            if (group) {
                y.append("            qualities:\n");
                List<ProfileItem> members = new ArrayList<>(item.items());
                Collections.reverse(members);
                members.forEach(m -> y.append("              - ").append(q(name(m.quality()))).append('\n'));
            }
        }
    }

    private static int score(QualityProfile p, int format) {
        return p.formatItems() == null ? 0 : p.formatItems().stream().filter(f -> f.format() == format)
                .mapToInt(FormatItem::score).findFirst().orElse(0);
    }

    /** A quality's name in Sonarr, as Recyclarr writes it. */
    static String name(Integer quality) {
        return quality == null ? "" : Qualities.byId(quality).map(d -> d.quality().name()).orElse("Unknown");
    }

    /** The name of a profile's quality or group by its id (a group's id is 1000 or more). */
    private static String itemName(QualityProfile p, int id) {
        for (ProfileItem item : p.items()) {
            if (item.quality() == null && item.id() != null && item.id() == id) {
                return item.name();
            }
            if (item.quality() != null && item.quality() == id) {
                return name(id);
            }
        }
        return name(id);
    }

    /**
     * A quality's id from its name, case ignored.
     *
     * @param name the name
     * @return the id, if Sonarr has such a quality
     */
    static Optional<Integer> qualityId(String name) {
        return Qualities.DEFAULTS.stream().filter(d -> d.quality().name().equalsIgnoreCase(name))
                .map(d -> d.quality().id()).findFirst();
    }

    // ── Import ────────────────────────────────────────────────────────────────

    /**
     * Reads recyclarr.yml and does what Recyclarr's sync would do: sizes, the guides' custom formats and their
     * scores, quality profiles. Only the first instance under {@code sonarr} is read.
     *
     * @param text the YAML
     * @param actor who did it
     * @return what changed and what was left out
     */
    public Result importText(String text, String actor) {
        Map<String, Object> root = YamlText.load(text);
        List<String> changes = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (String key : root.keySet()) {
            if (!"sonarr".equals(key)) {
                warnings.add("'" + key + "' is not read: only sonarr is");
            }
        }
        Map<String, Object> instances = YamlText.map(root.get("sonarr"), "sonarr");
        if (instances.isEmpty()) {
            throw new BadRequestException(null, "The file has no sonarr instance");
        }
        String instanceName = instances.keySet().iterator().next();
        if (instances.size() > 1) {
            warnings.add("Only the first instance is read: " + instanceName);
        }
        Map<String, Object> instance = YamlText.map(instances.get(instanceName), "sonarr." + instanceName);
        for (String key : instance.keySet()) {
            if (!Set.of("base_url", "api_key", "delete_old_custom_formats", "quality_definition", "custom_formats",
                    "quality_profiles").contains(key)) {
                warnings.add("'" + key + "' is not supported and was left out");
            }
        }
        sizes(YamlText.map(instance.get("quality_definition"), "quality_definition"), actor, changes, warnings);
        Map<String, Map<Integer, Integer>> scores = new LinkedHashMap<>();
        Set<Integer> managed = new HashSet<>();
        formats(YamlText.list(instance.get("custom_formats"), "custom_formats"), scores, managed, actor, changes,
                warnings);
        List<Object> profiles = YamlText.list(instance.get("quality_profiles"), "quality_profiles");
        for (Object entry : profiles) {
            profile(YamlText.map(entry, "a quality profile"), scores, managed, actor, changes, warnings);
        }
        for (Map.Entry<String, Map<Integer, Integer>> e : scores.entrySet()) {
            if (e.getValue().isEmpty()) {
                continue;
            }
            Optional<QualityProfile> p = quality.profileNamed(e.getKey());
            if (p.isEmpty()) {
                warnings.add("Scores for an unknown profile were left out: " + e.getKey());
                continue;
            }
            QualityProfile after = quality.setScores(p.get().id(), e.getValue(), actor);
            if (!Objects.equals(after.formatItems(), p.get().formatItems())) {
                changes.add("Scores of " + p.get().name() + " changed");
            }
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("changes", changes);
        details.put("warnings", warnings);
        events.action("profiles", "imported", "recyclarr.yml", actor, details);
        return new Result(changes, warnings);
    }

    private void sizes(Map<String, Object> definition, String actor, List<String> changes, List<String> warnings) {
        if (definition.isEmpty()) {
            return;
        }
        String type = YamlText.text(definition.get("type"));
        if (type != null && !"series".equalsIgnoreCase(type)) {
            warnings.add("quality_definition type '" + type + "' is not read: only series is");
            return;
        }
        if (definition.containsKey("preferred_ratio")) {
            warnings.add("preferred_ratio is not supported: give each quality's preferred size");
        }
        List<QualityDefinition> changed = new ArrayList<>();
        Map<Integer, QualityDefinition> byQuality = new HashMap<>();
        quality.definitions().forEach(d -> byQuality.put(d.quality(), d));
        for (Object o : YamlText.list(definition.get("qualities"), "quality_definition.qualities")) {
            Map<String, Object> entry = YamlText.map(o, "a quality size");
            String name = YamlText.text(entry.get("name"));
            Optional<Integer> id = name == null ? Optional.empty() : qualityId(name);
            QualityDefinition d = id.map(byQuality::get).orElse(null);
            if (d == null) {
                warnings.add("Unknown quality in quality_definition: " + name);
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

    private void formats(List<Object> entries, Map<String, Map<Integer, Integer>> scores, Set<Integer> managed,
                         String actor, List<String> changes, List<String> warnings) {
        for (Object o : entries) {
            Map<String, Object> entry = YamlText.map(o, "a custom_formats entry");
            List<Object> assign = YamlText.list(entry.get("assign_scores_to"), "assign_scores_to");
            for (Object id : YamlText.list(entry.get("trash_ids"), "trash_ids")) {
                Optional<TrashGuides.TrashFormat> guide = trash.byId(id.toString(), actor);
                if (guide.isEmpty()) {
                    warnings.add("The TRaSH Guides have no custom format " + id);
                    continue;
                }
                CustomFormat format = save(guide.get(), actor, changes);
                managed.add(format.id());
                marks.format(format.id(), format.name(), true, actor);
                for (Object a : assign) {
                    Map<String, Object> target = YamlText.map(a, "an assign_scores_to entry");
                    String profile = YamlText.text(target.get("name"));
                    if (profile == null) {
                        warnings.add("An assign_scores_to entry has no name");
                        continue;
                    }
                    Integer score = YamlText.integer(target.get("score"), profile + " score");
                    scores.computeIfAbsent(profile.toLowerCase(Locale.ROOT), k -> new LinkedHashMap<>())
                            .put(format.id(), score != null ? score : guide.get().score(null));
                }
            }
        }
    }

    /** Adds the guide's format, or updates the one with its {@code trash_id} or name (as Recyclarr adopts it). */
    private CustomFormat save(TrashGuides.TrashFormat guide, String actor, List<String> changes) {
        Optional<CustomFormat> kept = quality.formats().stream()
                .filter(f -> guide.trashId().equalsIgnoreCase(f.trashId() == null ? "" : f.trashId())).findFirst()
                .or(() -> quality.formatNamed(guide.name()));
        if (kept.isEmpty()) {
            changes.add("Custom format " + guide.name() + " added");
            return quality.addFormat(guide.toFormat(0), actor);
        }
        CustomFormat wanted = guide.toFormat(kept.get().id());
        if (wanted.equals(kept.get())) {
            return kept.get();
        }
        changes.add("Custom format " + guide.name() + " updated");
        return quality.updateFormat(kept.get().id(), wanted, actor);
    }

    private void profile(Map<String, Object> entry, Map<String, Map<Integer, Integer>> scores, Set<Integer> managed,
                         String actor, List<String> changes, List<String> warnings) {
        String name = YamlText.text(entry.get("name"));
        if (entry.containsKey("trash_id")) {
            warnings.add("Profile " + (name == null ? entry.get("trash_id") : name)
                    + ": TRaSH Guides profiles by trash_id are not supported; list its qualities instead");
            return;
        }
        if (name == null || name.isBlank()) {
            warnings.add("A quality profile without a name was left out");
            return;
        }
        for (String key : entry.keySet()) {
            if (!Set.of("name", "reset_unmatched_scores", "upgrade", "min_format_score", "min_upgrade_format_score",
                    "quality_sort", "qualities").contains(key)) {
                warnings.add("Profile " + name + ": '" + key + "' is not supported and was left out");
            }
        }
        Optional<QualityProfile> kept = quality.profileNamed(name);
        List<Object> qualities = YamlText.list(entry.get("qualities"), name + " qualities");
        if (kept.isEmpty() && qualities.isEmpty()) {
            warnings.add("Profile " + name + " is new, so it needs its qualities");
            return;
        }
        List<ProfileItem> items = qualities.isEmpty() ? kept.get().items()
                : items(qualities, YamlText.text(entry.get("quality_sort")), kept.orElse(null), name);
        Map<String, Object> upgrade = YamlText.map(entry.get("upgrade"), name + " upgrade");
        boolean allowed = upgrade.containsKey("allowed")
                ? Boolean.TRUE.equals(YamlText.bool(upgrade.get("allowed"), name + " upgrade.allowed"))
                : kept.map(QualityProfile::upgradeAllowed).orElse(false);
        int cutoff = cutoff(items, YamlText.text(upgrade.get("until_quality")), kept.orElse(null), name);
        int untilScore = value(upgrade.get("until_score"), name + " until_score",
                kept.map(QualityProfile::cutoffFormatScore).orElse(0));
        int minScore = value(entry.get("min_format_score"), name + " min_format_score",
                kept.map(QualityProfile::minFormatScore).orElse(0));
        int minUpgrade = value(entry.get("min_upgrade_format_score"), name + " min_upgrade_format_score",
                kept.map(QualityProfile::minUpgradeFormatScore).orElse(1));
        QualityProfile wanted = new QualityProfile(kept.map(QualityProfile::id).orElse(0), kept.isPresent()
                ? kept.get().name() : name, allowed, cutoff, items, minScore, untilScore, minUpgrade,
                kept.map(QualityProfile::formatItems).orElse(List.of()));
        QualityProfile saved;
        if (kept.isEmpty()) {
            saved = quality.addProfile(wanted, actor);
            changes.add("Quality profile " + name + " added");
        } else if (!wanted.equals(kept.get())) {
            saved = quality.updateProfile(kept.get().id(), wanted, actor);
            changes.add("Quality profile " + name + " updated");
        } else {
            saved = kept.get();
        }
        marks.profile(saved.id(), saved.name(), true, actor);
        Map<String, Object> reset = YamlText.map(entry.get("reset_unmatched_scores"),
                name + " reset_unmatched_scores");
        if (Boolean.TRUE.equals(YamlText.bool(reset.get("enabled"), name + " reset_unmatched_scores.enabled"))) {
            Set<String> except = new HashSet<>();
            YamlText.list(reset.get("except"), "except").forEach(x -> except.add(x.toString()));
            List<Pattern> patterns = new ArrayList<>();
            for (Object x : YamlText.list(reset.get("except_patterns"), "except_patterns")) {
                try {
                    patterns.add(Pattern.compile(x.toString(), Pattern.CASE_INSENSITIVE));
                } catch (PatternSyntaxException e) {
                    warnings.add("Profile " + name + ": except_patterns " + x + " is not a valid expression");
                }
            }
            Map<Integer, Integer> profileScores = scores.computeIfAbsent(name.toLowerCase(Locale.ROOT),
                    k -> new LinkedHashMap<>());
            for (CustomFormat f : quality.formats()) {
                boolean spared = except.contains(f.name())
                        || patterns.stream().anyMatch(x -> x.matcher(f.name()).find());
                if (!profileScores.containsKey(f.id()) && !spared && score(saved, f.id()) != 0) {
                    profileScores.put(f.id(), 0);
                }
            }
        }
    }

    private static int value(Object o, String where, int otherwise) {
        Integer n = YamlText.integer(o, where);
        return n == null ? otherwise : n;
    }

    /**
     * A profile's qualities from Recyclarr's list, best first: the ones listed, then (quality_sort top) the others,
     * not allowed, or the other way round (bottom). Groups keep their id when one of that name exists.
     */
    private static List<ProfileItem> items(List<Object> listed, String sort, QualityProfile kept, String profile) {
        Map<String, Integer> groupIds = new HashMap<>();
        int next = FIRST_GROUP_ID;
        if (kept != null) {
            for (ProfileItem i : kept.items()) {
                if (i.quality() == null && i.id() != null) {
                    groupIds.put(i.name().toLowerCase(Locale.ROOT), i.id());
                    next = Math.max(next, i.id() + 1);
                }
            }
        }
        List<ProfileItem> top = new ArrayList<>();
        Set<Integer> used = new HashSet<>();
        for (Object o : listed) {
            Map<String, Object> entry = o instanceof String s ? Map.<String, Object>of("name", s)
                    : YamlText.map(o, "a quality");
            String name = YamlText.text(entry.get("name"));
            boolean enabled = !Boolean.FALSE.equals(YamlText.bool(entry.get("enabled"), name + " enabled"));
            List<Object> members = YamlText.list(entry.get("qualities"), name + " qualities");
            if (members.isEmpty()) {
                int id = known(name, profile);
                if (!used.add(id)) {
                    throw new BadRequestException(null, "Profile " + profile + ": " + name + " is listed twice");
                }
                top.add(new ProfileItem(null, null, id, List.of(), enabled));
                continue;
            }
            List<ProfileItem> group = new ArrayList<>();
            for (Object m : members) {
                int id = known(m.toString(), profile);
                if (!used.add(id)) {
                    throw new BadRequestException(null, "Profile " + profile + ": " + m + " is listed twice");
                }
                group.add(new ProfileItem(null, null, id, List.of(), enabled));
            }
            Collections.reverse(group);
            Integer groupId = groupIds.get(name.toLowerCase(Locale.ROOT));
            if (groupId == null) {
                groupId = next++;
                groupIds.put(name.toLowerCase(Locale.ROOT), groupId);
            }
            top.add(new ProfileItem(groupId, name, null, group, enabled));
        }
        List<ProfileItem> others = new ArrayList<>();
        List<Qualities.Default> best = new ArrayList<>(Qualities.DEFAULTS);
        Collections.reverse(best);
        best.stream().filter(d -> !used.contains(d.quality().id()))
                .forEach(d -> others.add(new ProfileItem(null, null, d.quality().id(), List.of(), false)));
        List<ProfileItem> all = new ArrayList<>();
        if ("bottom".equalsIgnoreCase(sort)) {
            all.addAll(others);
            all.addAll(top);
        } else {
            all.addAll(top);
            all.addAll(others);
        }
        Collections.reverse(all);
        return all;
    }

    private static int known(String name, String profile) {
        return qualityId(name).orElseThrow(() -> new BadRequestException(null, "Profile " + profile
                + ": unknown quality " + name));
    }

    /** The cutoff: the quality or group named, else the kept one if still there, else the best allowed. */
    private static int cutoff(List<ProfileItem> items, String until, QualityProfile kept, String profile) {
        if (until != null) {
            for (ProfileItem i : items) {
                if (i.quality() == null && i.name() != null && i.name().equalsIgnoreCase(until)) {
                    return i.id();
                }
                if (i.quality() != null && name(i.quality()).equalsIgnoreCase(until)) {
                    return i.quality();
                }
            }
            throw new BadRequestException(null, "Profile " + profile + ": until_quality " + until
                    + " is not one of its qualities or groups");
        }
        if (kept != null) {
            for (ProfileItem i : items) {
                if ((i.quality() == null ? i.id() : i.quality()) == kept.cutoff()) {
                    return kept.cutoff();
                }
            }
        }
        for (int n = items.size() - 1; n >= 0; n--) {
            ProfileItem i = items.get(n);
            if (i.allowed()) {
                return i.quality() == null ? i.id() : i.quality();
            }
        }
        return 0;
    }
}
