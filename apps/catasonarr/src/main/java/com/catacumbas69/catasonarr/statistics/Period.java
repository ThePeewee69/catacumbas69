package com.catacumbas69.catasonarr.statistics;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;

/**
 * The time a chart is about, cut into days, weeks or months of the reader's time zone (orch.md decision 217).
 *
 * @param from its first instant
 * @param to its end, not included
 * @param bucket {@code day}, {@code week} (from Monday) or {@code month}
 * @param zone whose days
 */
public record Period(Instant from, Instant to, String bucket, ZoneId zone) {

    /** Cut into days. */
    public static final String DAY = "day";
    /** Cut into weeks. */
    public static final String WEEK = "week";
    /** Cut into months. */
    public static final String MONTH = "month";

    /** The most days shown as days, and as weeks. */
    private static final int DAYS = 62;
    private static final int WEEKS = 400;
    /** How far back everything goes: a file's date can be nonsense. */
    private static final int YEARS = 20;

    /**
     * One of the periods the pages offer.
     *
     * @param name {@code 30d}, {@code 12m} or {@code all}
     * @param weekly whether twelve months are cut into weeks rather than months
     * @param oldest what {@code all} starts at, or {@code null} when there is nothing
     * @param now the time
     * @param zone whose days
     * @return the period, up to now
     */
    public static Period named(String name, boolean weekly, Instant oldest, Instant now, ZoneId zone) {
        LocalDate today = LocalDate.ofInstant(now, zone);
        LocalDate first = switch (name == null ? "" : name) {
            case "30d" -> today.minusDays(29);
            case "all" -> oldest == null ? today : later(LocalDate.ofInstant(oldest, zone), today.minusYears(YEARS));
            default -> weekly ? today.minusWeeks(51) : today.minusMonths(11).withDayOfMonth(1);
        };
        String bucket = "30d".equals(name) ? DAY : weekly && !"all".equals(name) ? WEEK : MONTH;
        return new Period(start(first, bucket).atStartOfDay(zone).toInstant(), now, bucket, zone);
    }

    /**
     * Any two instants, cut by how far apart they are.
     *
     * @param from the first
     * @param to the end, not included
     * @param zone whose days
     * @return the period
     */
    public static Period between(Instant from, Instant to, ZoneId zone) {
        long days = ChronoUnit.DAYS.between(from, to);
        return new Period(from, to, days <= DAYS ? DAY : days <= WEEKS ? WEEK : MONTH, zone);
    }

    /**
     * The days its parts start on, oldest first, none left out.
     *
     * @return the days, e.g. each first of the month
     */
    public List<LocalDate> buckets() {
        List<LocalDate> all = new ArrayList<>();
        LocalDate last = bucketOf(to.minusMillis(1));
        for (LocalDate d = bucketOf(from); !d.isAfter(last); d = next(d)) {
            all.add(d);
        }
        return all;
    }

    /**
     * The part an instant is in.
     *
     * @param instant the instant
     * @return the day the part starts on
     */
    public LocalDate bucketOf(Instant instant) {
        return start(LocalDate.ofInstant(instant, zone), bucket);
    }

    /**
     * When a part ends.
     *
     * @param start the day it starts on
     * @return the first instant of the next one, or the period's end when that is sooner
     */
    public Instant endOf(LocalDate start) {
        Instant end = next(start).atStartOfDay(zone).toInstant();
        return end.isAfter(to) ? to : end;
    }

    /**
     * Whether an instant is in it.
     *
     * @param instant the instant, or {@code null}
     * @return whether it is
     */
    public boolean holds(Instant instant) {
        return instant != null && !instant.isBefore(from) && instant.isBefore(to);
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private LocalDate next(LocalDate start) {
        return switch (bucket) {
            case DAY -> start.plusDays(1);
            case WEEK -> start.plusWeeks(1);
            default -> start.plusMonths(1);
        };
    }

    private static LocalDate start(LocalDate day, String bucket) {
        return switch (bucket) {
            case DAY -> day;
            case WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            default -> day.withDayOfMonth(1);
        };
    }
}
