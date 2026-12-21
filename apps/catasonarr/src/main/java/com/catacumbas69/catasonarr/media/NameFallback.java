package com.catacumbas69.catasonarr.media;

import com.catacumbas69.catarr.imdb.ImdbIds;
import com.catacumbas69.catarr.parser.ParserText;
import com.catacumbas69.catasonarr.decision.Library;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.Series;
import com.catacumbas69.catasonarr.parser.ParsedEpisodeInfo;
import com.catacumbas69.catasonarr.parser.Parser;
import com.catacumbas69.catasonarr.service.MatchSuspects;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The episode of a file in a series' folder whose name the parser (Sonarr's) does not read (orch.md decision 205):
 * first the season and episode written together after the series' name, in a season folder ({@code Season #1/Allo
 * Allo - 101 - The Fallen Madonna.avi} is S01E01); then the episode's title in the name ({@code The Gateau from the
 * Chateau}), specials included. Only when one episode is meant.
 */
public final class NameFallback {

    /** A title this short is too common to be told in a name. */
    private static final int SHORTEST_TITLE = 5;

    private NameFallback() {
    }

    /**
     * What the fallback found.
     *
     * @param episodes the episode
     * @param info its name read as SxxEyy, for the quality and the rest
     * @param how {@code number} or {@code title}
     */
    public record Match(List<Episode> episodes, ParsedEpisodeInfo info, String how) {
    }

    /**
     * The episode a file's name means, when the parser could not tell.
     *
     * @param library the library
     * @param series the series
     * @param video the file
     * @return the episode, when one is meant
     */
    public static Optional<Match> match(Library library, Series series, Path video) {
        String name = ParserText.nameWithoutExtension(video.getFileName().toString());
        Path parent = video.getParent();
        Integer season = parent == null || parent.getFileName() == null ? null
                : MatchSuspects.seasonNumber(parent.getFileName().toString());
        Optional<Episode> byNumber = season == null || season <= 0 ? Optional.empty()
                : numberInName(name, season).flatMap(n -> library.episode(series.id(), season, n));
        if (byNumber.isPresent()) {
            return Optional.of(match(byNumber.get(), name, "number"));
        }
        return byTitle(library.episodes(series.id()), name, season).map(e -> match(e, name, "title"));
    }

    /**
     * The episode written with its season after the series' name: {@code - 101 -} in season 1 is episode 1.
     *
     * @param name the file's name, without extension
     * @param season the folder's season
     * @return the episode's number
     */
    static Optional<Integer> numberInName(String name, int season) {
        Matcher m = Pattern.compile("(?:^|[\\s._-])" + season + "(\\d{2})(?=[\\s._-]|$)").matcher(name);
        return m.find() ? Optional.of(Integer.parseInt(m.group(1))) : Optional.empty();
    }

    /**
     * The episode whose title the name holds, the folder's season's first; the longest title wins, and two of the
     * same length mean none.
     *
     * @param episodes the series' episodes
     * @param name the file's name, without extension
     * @param season the folder's season, or {@code null}
     * @return the episode
     */
    static Optional<Episode> byTitle(List<Episode> episodes, String name, Integer season) {
        String text = " " + ImdbIds.searchText(name) + " ";
        List<Episode> found = episodes.stream().filter(e -> e.title() != null)
                .filter(e -> ImdbIds.searchText(e.title()).length() >= SHORTEST_TITLE)
                .filter(e -> text.contains(" " + ImdbIds.searchText(e.title()) + " "))
                .toList();
        List<Episode> inSeason = season == null ? List.of()
                : found.stream().filter(e -> e.seasonNumber() == season).toList();
        List<Episode> pool = inSeason.isEmpty() ? found : inSeason;
        Comparator<Episode> longest = Comparator.comparingInt(e -> ImdbIds.searchText(e.title()).length());
        Optional<Episode> best = pool.stream().max(longest);
        return best.filter(b -> pool.stream().filter(e -> longest.compare(e, b) == 0).count() == 1);
    }

    private static Match match(Episode e, String name, String how) {
        String title = String.format(Locale.ROOT, "S%02dE%02d %s", e.seasonNumber(), e.episodeNumber(), name);
        return new Match(List.of(e), Parser.parseTitle(title), how);
    }
}
