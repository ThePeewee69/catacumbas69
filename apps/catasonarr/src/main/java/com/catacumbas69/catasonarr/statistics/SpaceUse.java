package com.catacumbas69.catasonarr.statistics;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.function.Function;

/**
 * What the episode files take on the disk (orch.md decision 217): plain sums, over the files as they are now.
 */
public final class SpaceUse {

    private SpaceUse() {
    }

    /**
     * An episode file, as far as its space goes.
     *
     * @param seriesId its series
     * @param size bytes
     * @param quality its quality's name, or {@code null}
     * @param codec its video codec as ffprobe says it, or {@code null}
     * @param added when it was imported or found, or {@code null}
     */
    public record FileUse(int seriesId, long size, String quality, String codec, Instant added) {
    }

    /**
     * What a series, a quality or a codec takes.
     *
     * @param key the series' id, the quality or the codec
     * @param bytes its files' sizes
     * @param files how many files
     */
    public record Use(String key, long bytes, int files) {
    }

    /**
     * The library's size at the end of a day, a week or a month.
     *
     * @param start the day it starts on
     * @param bytes the size
     * @param recorded whether it was kept that day; otherwise it is what is still here of what had arrived by then
     */
    public record Point(LocalDate start, long bytes, boolean recorded) {
    }

    /**
     * Adds up the files, the largest first.
     *
     * @param files the files
     * @param key what they are added up by
     * @return the sums
     */
    public static List<Use> by(List<FileUse> files, Function<FileUse, String> key) {
        Map<String, long[]> sums = new HashMap<>();
        for (FileUse f : files) {
            long[] sum = sums.computeIfAbsent(key.apply(f), k -> new long[2]);
            sum[0] += f.size();
            sum[1]++;
        }
        return sums.entrySet().stream().map(e -> new Use(e.getKey(), e.getValue()[0], (int) e.getValue()[1]))
                .sorted(Comparator.comparingLong(Use::bytes).reversed().thenComparing(Use::key)).toList();
    }

    /**
     * A video codec as people name it.
     *
     * @param codec as ffprobe says it, or {@code null}
     * @return e.g. {@code HEVC (x265)}
     */
    public static String codecName(String codec) {
        if (codec == null || codec.isBlank()) {
            return "Not read";
        }
        return switch (codec.toLowerCase(Locale.ROOT)) {
            case "hevc", "h265", "x265" -> "HEVC (x265)";
            case "h264", "avc", "x264" -> "H.264 (x264)";
            case "av1" -> "AV1";
            case "mpeg4", "xvid", "divx", "msmpeg4v3", "msmpeg4v2" -> "MPEG-4 (Xvid, DivX)";
            case "mpeg2video", "mpeg2" -> "MPEG-2";
            case "vc1" -> "VC-1";
            default -> codec.toUpperCase(Locale.ROOT);
        };
    }

    /**
     * How the library grew: what was kept day by day where it was, before that the files still here.
     *
     * @param files the files now
     * @param recorded the size kept each day
     * @param period what to show
     * @return a point for each part of the period; the last is the size now
     */
    public static List<Point> growth(List<FileUse> files, NavigableMap<LocalDate, Long> recorded, Period period) {
        List<Point> points = new ArrayList<>();
        List<LocalDate> buckets = period.buckets();
        long now = files.stream().mapToLong(FileUse::size).sum();
        for (LocalDate start : buckets) {
            Instant end = period.endOf(start);
            if (start.equals(buckets.getLast())) {
                points.add(new Point(start, now, true));
                continue;
            }
            Map.Entry<LocalDate, Long> kept = recorded.lowerEntry(LocalDate.ofInstant(end, period.zone()));
            if (kept != null && !kept.getKey().isBefore(start)) {
                points.add(new Point(start, kept.getValue(), true));
            } else {
                points.add(new Point(start, files.stream().filter(f -> f.added() == null || f.added().isBefore(end))
                        .mapToLong(FileUse::size).sum(), false));
            }
        }
        return points;
    }
}
