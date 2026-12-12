package com.catacumbas69.catarr.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A torrent Catasonarr knows is in a download client's {@code catasonarr} category (orch.md decision 156), so each
 * is told once as {@code torrent.added}, {@code torrent.completed} and {@code torrent.removed}, also across restarts
 * and when someone adds or deletes it in the client by hand. Kept until the torrent leaves its client.
 *
 * @param id {@code <clientId>:<HASH>}
 * @param clientId the download client
 * @param hash the torrent's hash, upper case
 * @param name the torrent's name
 * @param source {@code catasonarr} (grabbed), {@code outside} (added in the client by hand) or {@code before}
 *               (already there when Catasonarr began to keep this)
 * @param trackingId the flow its events belong to (rule EVT-9)
 * @param added when it was added, or first seen
 * @param completed when it was seen complete, or {@code null}
 * @param files the files inside, once known; empty before
 * @param metadata what its events repeat: the release, indexer, quality, series and episodes
 */
@Document("#{@catarrCollections.prefix}torrents")
public record KnownTorrent(@Id String id, Integer clientId, String hash, String name, String source,
                           String trackingId, Instant added, Instant completed, List<TorrentFile> files,
                           Map<String, Object> metadata) {

    /**
     * The document's id.
     *
     * @param clientId the client
     * @param hash the torrent's hash
     * @return {@code <clientId>:<HASH>}
     */
    public static String id(int clientId, String hash) {
        return clientId + ":" + hash.toUpperCase(java.util.Locale.ROOT);
    }

    /**
     * The same, with its files.
     *
     * @param list the files
     * @return a copy
     */
    public KnownTorrent withFiles(List<TorrentFile> list) {
        return new KnownTorrent(id, clientId, hash, name, source, trackingId, added, completed, list, metadata);
    }

    /**
     * The same, seen complete.
     *
     * @param when when
     * @return a copy
     */
    public KnownTorrent completedAt(Instant when) {
        return new KnownTorrent(id, clientId, hash, name, source, trackingId, added, when, files, metadata);
    }
}
