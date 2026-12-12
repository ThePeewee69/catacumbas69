package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catarr.model.CalendarFeed;
import com.catacumbas69.catarr.service.CatarrEvents;
import com.catacumbas69.catasonarr.controller.SonarrResources;
import com.catacumbas69.catasonarr.dto.EpisodeResource;
import com.catacumbas69.catasonarr.dto.SeriesResource;
import com.catacumbas69.catasonarr.model.Episode;
import com.catacumbas69.catasonarr.model.EpisodeFile;
import com.catacumbas69.catasonarr.model.Series;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * The calendar (orch.md decision 130): the episodes airing between two moments, as Sonarr's {@code /api/v3/calendar}
 * gives them (Homarr and the page read it), and the same as an iCal feed for calendar apps, behind its own token.
 */
@Service
public class CalendarService {

    private static final DateTimeFormatter ICS_TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final MongoTemplate mongo;
    private final EpisodeFileService files;
    private final CatarrEvents events;

    /**
     * Creates the service.
     *
     * @param mongo MongoDB
     * @param files the episodes' files, for {@code hasFile}
     * @param events events
     */
    public CalendarService(MongoTemplate mongo, EpisodeFileService files, CatarrEvents events) {
        this.mongo = mongo;
        this.files = files;
        this.events = events;
    }

    /**
     * An episode of the calendar with its series.
     *
     * @param episode the episode
     * @param series its series
     */
    public record Entry(Episode episode, Series series) {
    }

    /**
     * The episodes airing in a span, by air time; only monitored ones of monitored series unless asked.
     *
     * @param start from (included)
     * @param end to (excluded)
     * @param unmonitored also the unmonitored ones
     * @return the episodes with their series
     */
    public List<Entry> entries(Instant start, Instant end, boolean unmonitored) {
        Criteria c = Criteria.where("airDateUtc").gte(start).lt(end);
        if (!unmonitored) {
            c = c.and("monitored").is(true);
        }
        List<Episode> found = mongo.find(Query.query(c).with(Sort.by("airDateUtc")), Episode.class);
        List<Integer> seriesIds = found.stream().map(Episode::seriesId).distinct().toList();
        Map<Integer, Series> series = mongo.find(Query.query(Criteria.where("id").in(seriesIds)), Series.class)
                .stream().collect(Collectors.toMap(Series::id, Function.identity()));
        return found.stream().filter(e -> series.containsKey(e.seriesId()))
                .filter(e -> unmonitored || series.get(e.seriesId()).monitored())
                .map(e -> new Entry(e, series.get(e.seriesId()))).toList();
    }

    /**
     * The episodes airing in a span as Sonarr's API gives them.
     *
     * @param start from (included)
     * @param end to (excluded)
     * @param unmonitored also the unmonitored ones
     * @param includeSeries with each episode's series
     * @return the episodes
     */
    public List<EpisodeResource> episodes(Instant start, Instant end, boolean unmonitored, boolean includeSeries) {
        List<Entry> entries = entries(start, end, unmonitored);
        Map<Integer, EpisodeFile> fileByEpisode = files.byEpisode(entries.stream().map(x -> x.series().id())
                .distinct().toList());
        Map<Integer, SeriesResource> seriesById = new HashMap<>();
        return entries.stream().map(x -> {
            EpisodeFile file = fileByEpisode.get(x.episode().id());
            SeriesResource s = includeSeries ? seriesById.computeIfAbsent(x.series().id(),
                    id -> SonarrResources.series(x.series(), null)) : null;
            return SonarrResources.episode(x.episode(), s, file == null ? 0 : file.id());
        }).toList();
    }

    /**
     * The feed's token, made the first time.
     *
     * @return the token
     */
    public synchronized String feedToken() {
        CalendarFeed feed = mongo.findById(CalendarFeed.ID, CalendarFeed.class);
        if (feed != null && feed.token() != null && !feed.token().isBlank()) {
            return feed.token();
        }
        return save(newToken());
    }

    /**
     * A new token for the feed: the old address stops working.
     *
     * @param actor who renewed it
     * @return the new token
     */
    public synchronized String renewFeedToken(String actor) {
        String token = save(newToken());
        events.action("calendar", "feedRenewed", "Calendar feed", actor, Map.of());
        return token;
    }

    /**
     * Whether a token is the feed's, compared in constant time.
     *
     * @param token what was sent
     * @return whether it opens the feed
     */
    public boolean opens(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(feedToken().getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The episodes airing in a span as an iCal calendar (RFC 5545), one event per episode, at its air time and for
     * its runtime.
     *
     * @param start from (included)
     * @param end to (excluded)
     * @param unmonitored also the unmonitored ones
     * @param now when it is made
     * @return the calendar
     */
    public String ics(Instant start, Instant end, boolean unmonitored, Instant now) {
        StringBuilder out = new StringBuilder();
        line(out, "BEGIN:VCALENDAR");
        line(out, "VERSION:2.0");
        line(out, "PRODID:-//catacumbas69//Catasonarr//EN");
        line(out, "CALSCALE:GREGORIAN");
        line(out, "X-WR-CALNAME:Catasonarr");
        for (Entry x : entries(start, end, unmonitored)) {
            Episode e = x.episode();
            int minutes = e.runtime() > 0 ? e.runtime() : x.series().runtime() > 0 ? x.series().runtime() : 30;
            String code = String.format("S%02dE%02d", e.seasonNumber(), e.episodeNumber());
            line(out, "BEGIN:VEVENT");
            line(out, "UID:catasonarr_episode_" + e.id());
            line(out, "DTSTAMP:" + ICS_TIME.format(now));
            line(out, "DTSTART:" + ICS_TIME.format(e.airDateUtc()));
            line(out, "DTEND:" + ICS_TIME.format(e.airDateUtc().plusSeconds(minutes * 60L)));
            line(out, "SUMMARY:" + text(x.series().title() + " - " + code
                    + (e.title() == null || e.title().isBlank() ? "" : " - " + e.title())));
            if (x.series().network() != null && !x.series().network().isBlank()) {
                line(out, "LOCATION:" + text(x.series().network()));
            }
            if (e.overview() != null && !e.overview().isBlank()) {
                line(out, "DESCRIPTION:" + text(e.overview()));
            }
            line(out, "CATEGORIES:" + text(x.series().title()));
            line(out, "END:VEVENT");
        }
        line(out, "END:VCALENDAR");
        return out.toString();
    }

    private String save(String token) {
        mongo.save(new CalendarFeed(CalendarFeed.ID, token));
        return token;
    }

    private static String newToken() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** RFC 5545's escaping of a text value. */
    static String text(String s) {
        return s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\\n")
                .replace("\n", "\\n");
    }

    /** A content line, folded at 75 octets as RFC 5545 asks, ended with CRLF. */
    static void line(StringBuilder out, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= 75) {
            out.append(content).append("\r\n");
            return;
        }
        int used = 0;
        StringBuilder part = new StringBuilder();
        int limit = 75;
        int i = 0;
        while (i < content.length()) {
            int cp = content.codePointAt(i);
            int size = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            if (used + size > limit) {
                out.append(part).append("\r\n ");
                part.setLength(0);
                used = 0;
                limit = 74;
            }
            part.appendCodePoint(cp);
            used += size;
            i += Character.charCount(cp);
        }
        out.append(part).append("\r\n");
    }
}
