package com.catacumbas69.catasonarr.service;

import com.catacumbas69.catacommons.consumers.ConnectionProbe;
import com.catacumbas69.catacommons.consumers.ConnectionProbes;
import com.catacumbas69.catacommons.consumers.ProbeResult;
import com.catacumbas69.catarr.download.DownloadClientService;
import com.catacumbas69.catarr.indexers.IndexerService;
import com.catacumbas69.catarr.jackett.JackettService;
import com.catacumbas69.catarr.model.DownloadClient;
import com.catacumbas69.catarr.model.Indexer;
import com.catacumbas69.catarr.model.JackettSettings;
import com.catacumbas69.catarr.tautulli.TautulliService;
import com.catacumbas69.catasonarr.media.PlexNotifier;
import com.catacumbas69.catasonarr.model.Settings;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The services outside the platform Catasonarr talks to, as connections for the Connections tab of Catapulsar
 * (orch.md decision 191), each tested as its Test button does, without keeping the result: every download client
 * that is on ({@code download-client:<name>}), every indexer with RSS or a search on ({@code indexer:<name>}),
 * Jackett when it is on, Plex when it is on and has an address, Tautulli when its key is set
 * (decision 217). Read again at every check, so a client or an indexer
 * added or removed shows at the next one. Each down is shown, recorded and alerted on, and pauses nothing.
 */
@Component
public class ExternalConnections implements ConnectionProbes {

    private final DownloadClientService clients;
    private final IndexerService indexers;
    private final JackettService jackett;
    private final SettingsService settings;
    private final PlexNotifier plex;
    private final TautulliService tautulli;

    /**
     * Creates the connections.
     *
     * @param clients the download clients
     * @param indexers the indexers
     * @param jackett Jackett's settings and test
     * @param settings Catasonarr's settings, for Plex's address
     * @param plex Plex's test
     * @param tautulli Tautulli's check
     */
    public ExternalConnections(DownloadClientService clients, IndexerService indexers, JackettService jackett,
                               SettingsService settings, PlexNotifier plex, TautulliService tautulli) {
        this.clients = clients;
        this.indexers = indexers;
        this.jackett = jackett;
        this.settings = settings;
        this.plex = plex;
        this.tautulli = tautulli;
    }

    @Override
    public List<ConnectionProbe> probes() {
        List<ConnectionProbe> probes = new ArrayList<>();
        for (DownloadClient client : clients.all()) {
            if (client.enable()) {
                probes.add(timed("download-client:" + client.name(), () -> clients.test(client)));
            }
        }
        for (Indexer indexer : indexers.all()) {
            if (indexer.enableRss() || indexer.enableAutomaticSearch() || indexer.enableInteractiveSearch()) {
                probes.add(timed("indexer:" + indexer.name(), () -> indexers.test(indexer)));
            }
        }
        JackettSettings j = jackett.settings();
        if (j != null && j.enabled() && j.url() != null && !j.url().isBlank()) {
            probes.add(timed("jackett", () -> jackett.test(j.url(), j.apiKey())));
        }
        Settings s = settings.get();
        if (s.plexEnabled() && !s.plexUrl().isBlank()) {
            probes.add(timed("plex", () -> plex.test(s.plexUrl())));
        }
        if (tautulli.configured()) {
            probes.add(timed("tautulli", tautulli::probe));
        }
        return probes;
    }

    private static ConnectionProbe timed(String name, Runnable call) {
        return new ConnectionProbe() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public ProbeResult probe() {
                long start = System.nanoTime();
                try {
                    call.run();
                    return ProbeResult.up((System.nanoTime() - start) / 1_000_000);
                } catch (RuntimeException e) {
                    return ProbeResult.down((System.nanoTime() - start) / 1_000_000, e.getMessage());
                }
            }

            @Override
            public boolean external() {
                return true;
            }
        };
    }
}
