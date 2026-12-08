package com.catacumbas69.catasonarr.download;

import com.catacumbas69.catasonarr.model.KnownTorrent;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

/** The torrents Catasonarr knows are in its clients, in {@code catasonarr_torrents} (orch.md decision 156). */
@Component
public class TorrentLedger {

    private final MongoTemplate mongo;

    /**
     * Creates the ledger.
     *
     * @param mongo MongoDB
     */
    public TorrentLedger(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    /**
     * A torrent, if known.
     *
     * @param clientId its client
     * @param hash its hash
     * @return the torrent
     */
    public Optional<KnownTorrent> find(int clientId, String hash) {
        return Optional.ofNullable(mongo.findById(KnownTorrent.id(clientId, hash), KnownTorrent.class));
    }

    /**
     * The torrents known in a client.
     *
     * @param clientId the client
     * @return the torrents
     */
    public List<KnownTorrent> ofClient(int clientId) {
        return mongo.find(Query.query(Criteria.where("clientId").is(clientId)), KnownTorrent.class);
    }

    /**
     * Keeps a torrent, or its new state.
     *
     * @param torrent the torrent
     */
    public void save(KnownTorrent torrent) {
        mongo.save(torrent);
    }

    /**
     * Forgets a torrent.
     *
     * @param clientId its client
     * @param hash its hash
     */
    public void delete(int clientId, String hash) {
        mongo.remove(Query.query(Criteria.where("_id").is(KnownTorrent.id(clientId, hash))), KnownTorrent.class);
    }
}
