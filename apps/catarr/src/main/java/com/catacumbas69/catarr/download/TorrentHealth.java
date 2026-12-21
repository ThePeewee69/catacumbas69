package com.catacumbas69.catarr.download;

import java.time.Instant;
import java.util.List;

/**
 * Why a torrent is where it is, as its client tells it (orch.md decision 197): each file and how much of it is there,
 * who it can download from, and what its trackers answer.
 *
 * @param files each file, with how much of it is downloaded
 * @param seeds seeds connected
 * @param seedsInSwarm seeds the trackers know of, or -1 when the client does not say
 * @param peers peers connected
 * @param peersInSwarm peers the trackers know of, or -1 when the client does not say
 * @param downloadSpeed bytes per second now
 * @param lastActivity when data last came or went, or {@code null} when never
 * @param lastSeenComplete when someone last had all of it, or {@code null} when never or unknown
 * @param trackers each tracker and what it answers
 */
public record TorrentHealth(List<FileProgress> files, int seeds, int seedsInSwarm, int peers, int peersInSwarm,
                            long downloadSpeed, Instant lastActivity, Instant lastSeenComplete,
                            List<Tracker> trackers) {

    /**
     * A file of the torrent.
     *
     * @param name its path inside the torrent
     * @param size its size, in bytes
     * @param progress how much of it is downloaded, 0 to 1
     * @param wanted whether it is downloaded at all (not skipped)
     */
    public record FileProgress(String name, long size, double progress, boolean wanted) {
    }

    /**
     * A tracker of the torrent.
     *
     * @param url its address
     * @param status {@code working}, {@code updating}, {@code notContacted}, {@code notWorking} or {@code disabled}
     * @param message what it answered last, e.g. {@code unregistered torrent}; may be empty
     * @param seeds seeds it knows of, or -1
     * @param peers peers it knows of, or -1
     */
    public record Tracker(String url, String status, String message, int seeds, int peers) {
    }
}
