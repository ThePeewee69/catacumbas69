package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catasonarr.dto.EpisodeResource;
import com.catacumbas69.catasonarr.service.CalendarService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The calendar (orch.md decision 130): Sonarr's {@code /api/v3/calendar}, the iCal feed at Sonarr's
 * {@code /feed/v3/calendar/…ics} behind the feed's own token, and Catasonarr's own {@code /api/v1/calendar/feed} for
 * the page (Dex session) to show and renew the feed's address.
 */
@Tag(name = "Calendar (Sonarr API v3)")
@RestController
public class CalendarController {

    /** The feed's path, without its token. */
    public static final String FEED = "/feed/v3/calendar/Catasonarr.ics";

    private final CalendarService calendar;
    private final Clock clock;

    /**
     * Creates the controller.
     *
     * @param calendar the calendar
     * @param clock the time
     */
    public CalendarController(CalendarService calendar, Clock clock) {
        this.calendar = calendar;
        this.clock = clock;
    }

    /**
     * The episodes airing between two moments, as Sonarr's calendar.
     *
     * @param start from, a date or a moment (default: today, UTC)
     * @param end to, excluded (default: two days after the start)
     * @param unmonitored also the unmonitored episodes and series
     * @param includeSeries with each episode's series
     * @return the episodes, by air time
     */
    @Operation(summary = "Episodes airing between two moments, as Sonarr's calendar")
    @GetMapping("/api/v3/calendar")
    public List<EpisodeResource> episodes(@RequestParam(required = false) String start,
                                          @RequestParam(required = false) String end,
                                          @RequestParam(defaultValue = "false") boolean unmonitored,
                                          @RequestParam(defaultValue = "false") boolean includeSeries) {
        Instant from = start == null ? clock.instant().truncatedTo(ChronoUnit.DAYS) : moment(start, "start");
        Instant to = end == null ? from.plus(Duration.ofDays(2)) : moment(end, "end");
        if (!to.isAfter(from)) {
            throw new BadRequestException("end", "end must be after start");
        }
        if (Duration.between(from, to).toDays() > 400) {
            throw new BadRequestException("end", "At most 400 days at a time");
        }
        return calendar.episodes(from, to, unmonitored, includeSeries);
    }

    /**
     * The iCal feed, for a calendar app: from some days ago to some days ahead.
     *
     * @param token the feed's token
     * @param pastDays days back (Sonarr: 7)
     * @param futureDays days ahead (Sonarr: 28)
     * @param unmonitored also the unmonitored episodes and series
     * @return the calendar, or {@code 401} without the right token
     */
    @Operation(summary = "The calendar as an iCal feed (its own token)")
    @GetMapping(FEED)
    public ResponseEntity<String> feed(@RequestParam(required = false) String token,
                                       @RequestParam(defaultValue = "7") int pastDays,
                                       @RequestParam(defaultValue = "28") int futureDays,
                                       @RequestParam(defaultValue = "false") boolean unmonitored) {
        if (!calendar.opens(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Instant now = clock.instant();
        Instant today = now.truncatedTo(ChronoUnit.DAYS);
        String ics = calendar.ics(today.minus(Duration.ofDays(Math.clamp(pastDays, 0, 90))),
                today.plus(Duration.ofDays(Math.clamp(futureDays, 1, 400))), unmonitored, now);
        return ResponseEntity.ok().contentType(new MediaType("text", "calendar", StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore()).body(ics);
    }

    /**
     * The feed's address for the page, with its token (made the first time).
     *
     * @return {@code path}, e.g. {@code /feed/v3/calendar/Catasonarr.ics?token=…}
     */
    @Operation(summary = "The calendar feed's address (Catasonarr's own)")
    @GetMapping("/api/v1/calendar/feed")
    public ResponseEntity<Map<String, String>> feedAddress() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("path", FEED + "?token=" + calendar.feedToken()));
    }

    /**
     * A new token for the feed: the address subscribed before stops working.
     *
     * @param principal who
     * @param request the request
     * @return the new {@code path}
     */
    @Operation(summary = "Renew the calendar feed's address (Catasonarr's own)")
    @PostMapping("/api/v1/calendar/feed/renew")
    public ResponseEntity<Map<String, String>> renew(Principal principal, HttpServletRequest request) {
        String token = calendar.renewFeedToken(RequestActor.of(principal, request));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("path", FEED + "?token=" + token));
    }

    /** A date ({@code 2026-12-01}, the start of that day in UTC) or a moment, as Sonarr's clients send it. */
    static Instant moment(String text, String name) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(text).toInstant();
            } catch (DateTimeParseException e2) {
                try {
                    return LocalDate.parse(text.length() > 10 ? text.substring(0, 10) : text)
                            .atStartOfDay().toInstant(ZoneOffset.UTC);
                } catch (DateTimeParseException e3) {
                    throw new BadRequestException(name, "Not a date: " + text);
                }
            }
        }
    }
}
