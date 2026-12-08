package com.catacumbas69.catasonarr.model;

/**
 * One file inside a torrent, as its client or its .torrent file lists it (orch.md decision 156).
 *
 * @param path its path inside the torrent, e.g. {@code Show.S01E01/Show.S01E01.mkv}
 * @param size bytes
 */
public record TorrentFile(String path, long size) {
}
