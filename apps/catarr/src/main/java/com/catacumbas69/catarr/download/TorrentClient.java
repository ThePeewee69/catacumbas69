package com.catacumbas69.catarr.download;

import com.catacumbas69.catarr.model.DownloadClient;
import com.catacumbas69.catarr.model.TorrentFile;
import java.util.List;

/** One kind of torrent client: qBittorrent or Transmission (orch.md decision 122). */
public interface TorrentClient {

    /**
     * The implementation it serves, as Sonarr names it.
     *
     * @return e.g. {@code QBittorrent}
     */
    String implementation();

    /**
     * Adds a torrent in Catasonarr's category.
     *
     * @param client the client
     * @param add what to add
     */
    void add(DownloadClient client, AddRequest add);

    /**
     * The torrents of Catasonarr's category.
     *
     * @param client the client
     * @return its downloads
     */
    List<ClientItem> items(DownloadClient client);

    /**
     * The files inside a torrent (orch.md decision 156); none while a magnet link still waits for its metadata, or
     * when the client no longer has it.
     *
     * @param client the client
     * @param hash the torrent's hash
     * @return the files, with their paths inside the torrent
     */
    List<TorrentFile> files(DownloadClient client, String hash);

    /**
     * Why a torrent is where it is (orch.md decision 197): its files and their progress, who it can download from,
     * what its trackers answer.
     *
     * @param client the client
     * @param hash the torrent's hash
     * @return its health
     * @throws ClientException when the client cannot tell
     */
    default TorrentHealth health(DownloadClient client, String hash) {
        throw new ClientException(implementation() + " does not tell a torrent's files, peers and trackers");
    }

    /**
     * Starts a torrent at once, whatever its queue and limits say (orch.md decision 197): qBittorrent's
     * <i>Force resume</i>, Transmission's <i>Start now</i>.
     *
     * @param client the client
     * @param hash the torrent's hash
     * @throws ClientException when the client cannot
     */
    default void forceResume(DownloadClient client, String hash) {
        throw new ClientException(implementation() + " cannot force a torrent to start");
    }

    /**
     * Removes a torrent.
     *
     * @param client the client
     * @param hash the torrent's hash
     * @param deleteData also delete its files
     */
    void remove(DownloadClient client, String hash, boolean deleteData);

    /**
     * Checks that the client answers and has Catasonarr's category.
     *
     * @param client the client
     */
    void test(DownloadClient client);

    /**
     * A torrent to add.
     *
     * @param hash its hash, upper case
     * @param magnet its magnet link, or {@code null} with a .torrent file
     * @param torrent its .torrent file, or {@code null} with a magnet link
     * @param name the release's name
     * @param recent whether its episodes aired in the last 14 days (Sonarr's recent priority)
     * @param seedRatio the indexer's seed ratio, or {@code null}
     * @param seedTimeMinutes the indexer's seed time, or {@code null}
     */
    record AddRequest(String hash, String magnet, byte[] torrent, String name, boolean recent, Double seedRatio,
                      Integer seedTimeMinutes) {
    }

    /** A client that could not do what was asked. */
    class ClientException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        /**
         * A failure.
         *
         * @param message what went wrong
         */
        public ClientException(String message) {
            super(message);
        }
    }
}
