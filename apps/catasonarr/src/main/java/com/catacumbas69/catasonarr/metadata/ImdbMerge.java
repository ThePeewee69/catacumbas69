package com.catacumbas69.catasonarr.metadata;

import com.catacumbas69.catarr.imdb.ImdbIds;
import com.catacumbas69.catarr.imdb.OmdbEpisode;
import com.catacumbas69.catarr.model.ImdbTitle;
import com.catacumbas69.catasonarr.model.ImdbOverlay.EpisodeNote;
import com.catacumbas69.catasonarr.model.Ratings;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Joins IMDb to what TVmaze says of a series (orch.md decision 200): IMDb wins where it says something. The series
 * takes IMDb's rating, year, runtime, genres and, when IMDb says it ended, its end. An episode takes IMDb's title
 * (never a placeholder such as "Episode #3.1" or "TBA"), runtime and day of airing (OMDb's; the time of day and the
 * zone stay TVmaze's). The numbering stays TVmaze's, which is TheTVDB's in most series, as the indexers search by
 * it: IMDb joins a season only when it has as many episodes or more, under the same numbers, and adds the ones
 * TVmaze lacks; a season it numbers otherwise is left to TVmaze and named. Numbered as IMDb (a choice per series),
 * the episodes are taken in order, the k-th of TVmaze's being the k-th of IMDb's. The specials (season 0) are
 * TVmaze's. An episode only IMDb has gets a TVmaze id of its own: minus its IMDb number.
 */
public final class ImdbMerge {

    private static final Pattern PLACEHOLDER = Pattern.compile(
            "(?i)^\\s*(episode\\s*#?\\s*\\d+(\\.\\d+)?|ep(isode)?\\.?\\s*\\d+|tba|tbd|untitled)\\s*$");

    private ImdbMerge() {
    }

    /**
     * What the join gives.
     *
     * @param info the series, joined
     * @param differingSeasons the seasons IMDb numbers otherwise
     * @param seriesFields the series' values from IMDb
     * @param episodes the episodes IMDb knows, as numbered now
     * @param activeSeasons the seasons airing now (OMDb asked daily for them)
     */
    public record Merged(SeriesInfo info, List<Integer> differingSeasons, List<String> seriesFields,
                         List<EpisodeNote> episodes, List<Integer> activeSeasons) {
    }

    /**
     * Joins.
     *
     * @param tv what TVmaze (and TMDB) say
     * @param series IMDb's series, or {@code null}
     * @param imdbEpisodes IMDb's episodes of it
     * @param omdb OMDb's seasons asked, by season
     * @param imdbNumbering whether to number as IMDb
     * @return the series joined
     */
    public static Merged merge(SeriesInfo tv, ImdbTitle series, List<ImdbTitle> imdbEpisodes,
                               Map<Integer, List<OmdbEpisode>> omdb, boolean imdbNumbering) {
        List<String> seriesFields = new ArrayList<>();
        Ratings ratings = tv.ratings();
        int year = tv.year();
        int runtime = tv.runtime();
        List<String> genres = tv.genres();
        String status = tv.status();
        if (series != null) {
            if (series.rating() != null) {
                ratings = new Ratings(series.votes() == null ? 0 : series.votes(), series.rating());
                seriesFields.add("rating");
            }
            if (series.startYear() != null && series.startYear() != year) {
                year = series.startYear();
                seriesFields.add("year");
            }
            if (series.runtime() != null && series.runtime() > 0 && series.runtime() != runtime) {
                runtime = series.runtime();
                seriesFields.add("runtime");
            }
            if (series.genres() != null && !series.genres().isEmpty() && !series.genres().equals(genres)) {
                genres = series.genres();
                seriesFields.add("genres");
            }
            if (series.endYear() != null && !"ended".equals(status)) {
                status = "ended";
                seriesFields.add("status");
            }
        }
        Join join = new Join(tv.episodes(), imdbEpisodes, omdb);
        List<EpisodeInfo> episodes = imdbNumbering ? join.inImdbOrder() : join.byNumber();
        SeriesInfo info = new SeriesInfo(tv.tvdbId(), tv.tvMazeId(), tv.tmdbId(), tv.tvRageId(), tv.imdbId(),
                tv.title(), status, tv.overview(), tv.network(), tv.airTime(), runtime, year, tv.firstAired(),
                tv.lastAired(), genres, ratings, tv.originalLanguage(), tv.images(), tv.alternateTitles(), episodes,
                tv.titles());
        return new Merged(info, join.differing(), seriesFields, join.notes(), join.active(episodes));
    }

    /**
     * The episodes numbered as IMDb, without joining anything else: for the preview (orch.md decision 203).
     *
     * @param tv the episodes as they are
     * @param imdbEpisodes IMDb's episodes of the series
     * @return the episodes in IMDb's seasons and numbers, each keeping its TVmaze id; IMDb's own ones below 0
     */
    public static List<EpisodeInfo> inImdbOrder(List<EpisodeInfo> tv, List<ImdbTitle> imdbEpisodes) {
        return new Join(tv, imdbEpisodes, Map.of()).inImdbOrder();
    }

    /**
     * Whether a title is only a placeholder.
     *
     * @param title a title
     * @return {@code true} for none, "Episode #3.1", "TBA" and the like
     */
    public static boolean placeholder(String title) {
        return title == null || title.isBlank() || PLACEHOLDER.matcher(title).matches();
    }

    /** One join of the episodes. */
    private static final class Join {

        private final List<EpisodeInfo> specials = new ArrayList<>();
        private final TreeMap<Integer, List<EpisodeInfo>> tvSeasons = new TreeMap<>();
        private final TreeMap<Integer, List<ImdbTitle>> imdbSeasons = new TreeMap<>();
        private final Map<String, OmdbEpisode> omdbById = new HashMap<>();
        private final Map<String, OmdbEpisode> omdbByNumber = new HashMap<>();
        private final Duration timeOfDay;
        private final List<Integer> differing = new ArrayList<>();
        private final List<EpisodeNote> notes = new ArrayList<>();

        Join(List<EpisodeInfo> tv, List<ImdbTitle> imdb, Map<Integer, List<OmdbEpisode>> omdb) {
            for (EpisodeInfo e : tv == null ? List.<EpisodeInfo>of() : tv) {
                if (e.seasonNumber() <= 0) {
                    specials.add(e);
                } else {
                    tvSeasons.computeIfAbsent(e.seasonNumber(), n -> new ArrayList<>()).add(e);
                }
            }
            tvSeasons.values().forEach(l -> l.sort(Comparator.comparingInt(EpisodeInfo::episodeNumber)));
            for (ImdbTitle e : imdb == null ? List.<ImdbTitle>of() : imdb) {
                if (e.season() != null && e.season() > 0 && e.episode() != null && e.episode() > 0) {
                    imdbSeasons.computeIfAbsent(e.season(), n -> new ArrayList<>()).add(e);
                }
            }
            imdbSeasons.values().forEach(l -> l.sort(Comparator.comparingInt(ImdbTitle::episode)));
            omdb.forEach((season, list) -> list.forEach(o -> {
                if (o.imdbId() != null) {
                    omdbById.put(o.imdbId(), o);
                }
                omdbByNumber.put(season + "x" + o.episode(), o);
            }));
            timeOfDay = timeOfDay(tv == null ? List.of() : tv);
        }

        /** TVmaze's numbering; IMDb joins the seasons that agree. */
        List<EpisodeInfo> byNumber() {
            List<EpisodeInfo> out = new ArrayList<>(specials);
            int lastTvSeason = tvSeasons.isEmpty() ? 0 : tvSeasons.lastKey();
            TreeSet<Integer> seasons = new TreeSet<>(tvSeasons.keySet());
            seasons.addAll(imdbSeasons.keySet());
            for (int s : seasons) {
                List<EpisodeInfo> t = tvSeasons.getOrDefault(s, List.of());
                List<ImdbTitle> i = imdbSeasons.getOrDefault(s, List.of());
                Map<Integer, ImdbTitle> byNumber = i.stream()
                        .collect(Collectors.toMap(ImdbTitle::episode, e -> e, (a, b) -> a));
                boolean agrees = i.size() >= t.size() && t.stream().allMatch(e -> byNumber.containsKey(
                        e.episodeNumber()));
                if (i.isEmpty() || !agrees || (t.isEmpty() && s <= lastTvSeason)) {
                    out.addAll(t);
                    if (!i.isEmpty()) {
                        differing.add(s);
                    }
                    continue;
                }
                for (EpisodeInfo e : t) {
                    out.add(join(e, byNumber.remove(e.episodeNumber()), s, e.episodeNumber()));
                }
                byNumber.values().stream().sorted(Comparator.comparingInt(ImdbTitle::episode))
                        .forEach(e -> out.add(added(e, s, e.episode())));
            }
            return out;
        }

        /** IMDb's numbering: the k-th episode of TVmaze's (seasons 1 on) is IMDb's k-th. */
        List<EpisodeInfo> inImdbOrder() {
            List<EpisodeInfo> t = tvSeasons.values().stream().flatMap(List::stream).toList();
            List<ImdbTitle> i = imdbSeasons.values().stream().flatMap(List::stream).toList();
            byNumber(); // only for the seasons numbered otherwise, which the page names
            notes.clear();
            if (i.isEmpty()) {
                List<EpisodeInfo> out = new ArrayList<>(specials);
                out.addAll(t);
                return out;
            }
            List<EpisodeInfo> out = new ArrayList<>(specials);
            for (int k = 0; k < Math.max(t.size(), i.size()); k++) {
                if (k < t.size() && k < i.size()) {
                    out.add(join(t.get(k), i.get(k), i.get(k).season(), i.get(k).episode()));
                } else if (k < i.size()) {
                    out.add(added(i.get(k), i.get(k).season(), i.get(k).episode()));
                } else {
                    ImdbTitle last = i.getLast();
                    EpisodeInfo e = t.get(k);
                    out.add(renumbered(e, last.season(), last.episode() + k - i.size() + 1));
                }
            }
            return out;
        }

        List<Integer> differing() {
            return List.copyOf(new TreeSet<>(differing));
        }

        List<EpisodeNote> notes() {
            return List.copyOf(notes);
        }

        /** The seasons with an episode aired in the last 30 days, or to come, or without a day. */
        List<Integer> active(List<EpisodeInfo> episodes) {
            LocalDate since = LocalDate.now(ZoneOffset.UTC).minusDays(30);
            return episodes.stream().filter(e -> e.seasonNumber() > 0)
                    .filter(e -> e.airDate() == null || !day(e.airDate()).isBefore(since))
                    .map(EpisodeInfo::seasonNumber).distinct().sorted().toList();
        }

        private EpisodeInfo join(EpisodeInfo t, ImdbTitle i, int season, int number) {
            List<String> fields = new ArrayList<>();
            OmdbEpisode o = omdb(i, season, number);
            String title = t.title();
            String imdbTitle = !placeholder(i.title()) ? i.title() : o != null && !placeholder(o.title())
                    ? o.title() : null;
            if (imdbTitle != null && !imdbTitle.equals(title)) {
                title = imdbTitle;
                fields.add("title");
            }
            String airDate = t.airDate();
            Instant airDateUtc = t.airDateUtc();
            LocalDate released = o == null ? null : o.released();
            LocalDate tvDay = airDate == null ? null : day(airDate);
            if (released != null && !released.equals(tvDay)) {
                airDateUtc = airDateUtc != null && tvDay != null && tvDay != LocalDate.MIN
                        ? airDateUtc.plus(ChronoUnit.DAYS.between(tvDay, released), ChronoUnit.DAYS)
                        : released.atStartOfDay(ZoneOffset.UTC).toInstant().plus(timeOfDay);
                airDate = released.toString();
                fields.add("airDate");
            }
            int runtime = t.runtime();
            if (i.runtime() != null && i.runtime() > 0 && i.runtime() != runtime) {
                runtime = i.runtime();
                fields.add("runtime");
            }
            if (season != t.seasonNumber() || number != t.episodeNumber()) {
                fields.add("number");
            }
            note(i, o, season, number, fields);
            return new EpisodeInfo(t.tvMazeId(), season, number, t.absoluteEpisodeNumber(), title, t.overview(),
                    airDate, airDateUtc, runtime, t.images());
        }

        private EpisodeInfo added(ImdbTitle i, int season, int number) {
            OmdbEpisode o = omdb(i, season, number);
            String title = !placeholder(i.title()) ? i.title() : o != null && !placeholder(o.title())
                    ? o.title() : null;
            LocalDate released = o == null ? null : o.released();
            note(i, o, season, number, List.of("added"));
            return new EpisodeInfo(-ImdbIds.number(i.id()), season, number, null, title, null,
                    released == null ? null : released.toString(),
                    released == null ? null : released.atStartOfDay(ZoneOffset.UTC).toInstant().plus(timeOfDay),
                    i.runtime() == null ? 0 : i.runtime(), List.of());
        }

        private static EpisodeInfo renumbered(EpisodeInfo e, int season, int number) {
            return new EpisodeInfo(e.tvMazeId(), season, number, e.absoluteEpisodeNumber(), e.title(), e.overview(),
                    e.airDate(), e.airDateUtc(), e.runtime(), e.images());
        }

        private OmdbEpisode omdb(ImdbTitle i, int season, int number) {
            OmdbEpisode o = omdbById.get(i.id());
            return o != null ? o : omdbByNumber.get(Objects.requireNonNullElse(i.season(), season) + "x"
                    + Objects.requireNonNullElse(i.episode(), number));
        }

        private void note(ImdbTitle i, OmdbEpisode o, int season, int number, List<String> fields) {
            Double rating = i.rating() != null ? i.rating() : o == null ? null : o.rating();
            notes.add(new EpisodeNote(season, number, i.id(), rating, i.votes(), List.copyOf(fields)));
        }

        /** The time of day (UTC) TVmaze's newest episode airs, for the episodes only IMDb has. */
        private static Duration timeOfDay(List<EpisodeInfo> tv) {
            return tv.stream().filter(e -> e.airDate() != null && e.airDateUtc() != null)
                    .max(Comparator.comparing(EpisodeInfo::airDateUtc))
                    .map(e -> Duration.between(day(e.airDate()).atStartOfDay(ZoneOffset.UTC).toInstant(),
                            e.airDateUtc()))
                    .orElse(Duration.ZERO);
        }

        private static LocalDate day(String date) {
            try {
                return LocalDate.parse(date);
            } catch (DateTimeParseException e) {
                return LocalDate.MIN;
            }
        }
    }
}
