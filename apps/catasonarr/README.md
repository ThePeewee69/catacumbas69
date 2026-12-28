# Catasonarr

Catasonarr is a **TV series manager that speaks Sonarr's API v3** (orch.md decision 109): Prowlarr, qBittorrent,
Transmission, Bazarr, Overseerr, Jellyseerr and Homarr work with it as they do with Sonarr. It runs next to the
other apps on meloes, keeps its data in MongoDB (`catasonarr_*`) and publishes **everything it does** on one Pulsar
topic, `catacumbas69/catasonarr/events`, which Cataudit stores (and any other app may read).

**This module is GPL-3.0** ([`LICENSE`](LICENSE)): its release-name parser is translated from Sonarr's, which is
GPL-3.0. The rest of the repository keeps its own licence.

What it shares with Cataradarr (to come) is in the library [**catarr**](../catarr/README.md) (decision 180):
qualities and profiles, custom formats, indexers, download clients, background tasks, TRaSH Guides and Recyclarr,
Plex sign-in, login, events and the common page (`/catarr/…`). Catasonarr is the series around it: series, seasons,
episodes and TVmaze, the decision engine, downloads followed, the queue, history and blocklist, importing, renaming,
Wanted, the calendar, backups and Sonarr's API v3 on top.

Engineering rules: [`../orch.md`](../orch.md). Decisions: orch.md 109 (the app), 112 (phase 1), 114 (browse for
folders), 115 (import library), 117 to 119 (paths in any case, live pages, connections), 120 (the import from the
backup's zip), 121 (tooltips), 122 (phases 2 and 3: search, download, import), 123 (the API key in Settings), 124
(Prowlarr's app test), 125 (the look, as Seerr's: dark, side bar, posters, fanart, Inter and the round symbol), 126
(signing in to Plex from Settings → Plex), 127 (a card when Catasonarr is not answering, the version, the filter
that stays), 128 (a fast Series page: pictures kept, statistics in one pass, the list kept), 129 (loading and
error cards, with the trace id and Grafana), 130 (the calendar and its iCal feed), 131 (searches that end, indexers
that failed left out for a while), 132 (Jackett read by Catasonarr itself), 133 (a search followed while it
runs, the calendar's day card), 134 (each indexer's health: its tests kept) and 136 (only the indexers that passed
their test are asked), 137 (downloads where they are; the release table sorts and filters) and 138 (one tracking
id for each flow, from the search to the end of each episode's download), 139 (the activity's lists sort, with their
tabs, buttons and headings in place), 140 (the indexers in OK, Quarantine and Untested), 141 (*Search missing*
for a series or a season), 142 (a faster activity; Jackett and RSS in their own tabs), 143 (each episode's
*Info*), 144 (the history sorted in the browser; its quality column fixed), 145 (Wanted), 146 (a
series' names), 147 (rename, only when asked), 149 (the Wanted from what is stored), 150 (the settings in
sub-tabs; the quality profile editor), 151 (custom formats, scores and the default profile), 152 (the series
profile, recyclarr.yml and catasonarr.yml), 153 (what runs in the background: the badge and System → Tasks), 156
(the queue in batches; the torrents' events), 157 (metrics, alerts, dashboard; *Replace…*; torrent leftovers),
158 (Wanted by series; *By task*; the pages' subscription non-durable), 160 (*Rescan all*; files found on disk),
161 (automatic upgrades only for the series that say so), 163 (a monitor option applied to series already there;
the Series page's filters), 164 (the search on one row, the actions on another), 165 (the page's code by area),
171 (its own backups), 172 (how far a backup is), 173 (the Series page's order), 174 (how far a load is), 175 (the
folders' formats), 176 (Fix match; series in another's folder; System → Health, now Series → Library check, 202), 177 (files to their season
folders after a change; original names kept), 178 (the Series filters on one row), 179 (no
tooltip on the series' cards), 180 (catarr: what it shares with Cataradarr), 181 (the interactive search's filter
and its own search; titles saved for a series' searches), 183 (choosing what a release is before grabbing it), 184
(grabbing a release of an unknown series from a client, as Sonarr), 186 (the queue's filter) and 193 (Import
anyway; the queue by series).

## Status

**Phases 2 and 3: search, download and import** (decision 122), on top of phase 1's series and episodes (decision
112). Catasonarr reads its indexers (Torznab, pushed by Prowlarr) every 15 minutes and on searches, judges each
release with Sonarr's rules, sends the best to qBittorrent or Transmission in **its own category, `catasonarr`**,
follows the queue, imports finished downloads (moved and renamed as Sonarr names them, with subtitles and extras,
the torrent then removed), blocklists and searches again after a failure, rescans the series' folders, keeps
replaced files 7 days in `/data/.recycle` and tells Plex.

**Each flow has one tracking id** (orch.md EVT-9, decision 138): a search (a search command or an interactive
search) and what it leads to publish their events with the same `trackingid`, so Catapulsar's audit shows the
whole flow with one click: `command.received` or `search.started`, `search.finished`, `release.grabbed`,
`download.completed`, `download.importStarted`, `episodefile.imported`, `download.removed`, `plex.scanRequested`,
`download.imported` and, last, `episode.downloadFinished` for each episode (`imported`, `notImported`, `failed` or
`removed`). The download's events are about `<Series> S05E09`; the release's title is in their details. Each
release the RSS sync grabs starts its own flow; the grab keeps the id in its history.

**The torrents and the held-back releases have events of their own** (decision 156), in the same flows:
`torrent.added` (grabbed, or put in the `catasonarr` category in the client by hand), `torrent.completed` (all of
it downloaded) and `torrent.removed` (`reason`: `imported`, `failed`, `manual` from the queue, or `removedOutside`
when deleted in the client by hand). Each carries the torrent's name and its files (path and size), the client,
the indexer, the release, its quality, custom format score, series and episodes, and is told once, also across
restarts (the torrents are kept in `catasonarr_torrents`). A release held back is `pendingrelease.added`, in the
flow of the search that found it; it keeps that flow, which its grab goes on, and when it goes it is
`pendingrelease.removed` (`grabbed`, `removed`, `expired`, `notHeldAgain` by the RSS sync, `seriesDeleted`).

**Metrics, alerts and a dashboard** (decision 157): `/actuator/prometheus` has, besides the JVM and HTTP ones,
`catasonarr_downloadclient_available{client}`, `catasonarr_indexer_usable{indexer}`, `catasonarr_queue_items{state}`
(and `held`), `catasonarr_download_problem{download_id,release,problem}` (`importBlocked`, `failed`, `warning`, `unknownSeries`,
`stalled`, decision 197),
`catasonarr_task_failures_consecutive{task}`, `catasonarr_task_duration_seconds{task,status}`,
`catasonarr_events_total{entity,action}` and `catasonarr_files_found_recent{series}` (decision 160). Prometheus
alerts on them (`microshift/apps/monitoring/catacumbas69-alerts.yaml`): a download client that does not answer for
10 min, no indexer usable for 30 min, an import blocked for 1 h, a task failing 3 times in a row, a torrent stalled
for 6 h, files found on disk (at once, for an hour).

**Files put there by someone else** (decision 160): *Refresh all ▾ → Only rescan the folders* (was **Rescan all**, decision 204) on the Series page reads every series' folder
again, without TVmaze (a rescan also follows every refresh). A video file found there that Catasonarr did not
import is added where it is, recorded in the history as **File found on disk** (Sonarr's `seriesFolderImported`,
`data.reason` `FoundOnDisk`, with its path), told as `episodefile.added` with `source: rescan` and all that is known
of it (path, episodes, quality, size, release group, scene name, languages, custom formats and score, what ffprobe
read), and counted for an hour in `catasonarr_files_found_recent`, which raises the warning
`CatasonarrFilesFoundOnDisk`. Its flow is the one of the torrent it came from when Catasonarr saw that torrent (same
file name and size in `catasonarr_torrents`); the others of a rescan share a new flow, with `series.rescanned`.
Grafana's **catacumbas69 · Catasonarr** dashboard shows them over time.

**Deleting files leaves no torrent behind** (decision 157): an import moves the video out of its torrent, so a
torrent still in its client keeps only what was left (samples, .nfo, folders). Deleting a file (✕), a season's
files (**Delete files…** on the season, each ticked) or a series with its folder asks whether to remove those
torrents from their clients with their files: ticked, and shown only when they are still there. Each is
`torrent.removed` (`reason` `episodeFileDeleted` or `seriesDeleted`).

| Phase | What |
|---|---|
| 0 (done) | Skeleton: module, login (Dex for the page, API key for the API v3), `system/status`, deployment |
| 1 (done) | Series and episodes (TVmaze, TMDB optional), root folders, quality, tags, commands, the page, import of quality from a Sonarr backup |
| **2 and 3 (this)** | All of Sonarr's parser with its tests, Torznab indexers, RSS sync, automatic and interactive search, decisions, qBittorrent and Transmission, the queue, import and rename (ffprobe), rescan, recycle bin, Plex, history and blocklist, Activity and the settings' sections |
| 4 | Calendar and Wanted pages; Bazarr, Overseerr, Jellyseerr and Homarr checked end to end; import of Sonarr's series and files |

**How it lives next to Sonarr**: both can run at once against the same clients. Catasonarr only adds, reads and
removes the torrents of the category `catasonarr`; Sonarr keeps its own. Catasonarr reaches Prowlarr and
qBittorrent on K3s by name over http (`http://prowlarr.catacumbas69.com`, `http://qbittorrent.catacumbas69.com`).
In Prowlarr add Catasonarr as a *Sonarr* app (its address and the API key); Prowlarr reaching Catasonarr's https
Route needs *Certificate Validation: Disabled for Local Addresses* (Settings → General), or our CA. The K3s nodes
must resolve `*.catacumbas69.com` (the DNS of the DHCP, not the NAS), and the names must point to a name with a
domain (`meloes.catacumbas69.com`), as `systemd-resolved` does not follow a CNAME to a single-label name.

## API v3

What it answers, with Sonarr 4's fields (Swagger UI at `/swagger-ui.html`):

| Path | What |
|---|---|
| `GET/POST /api/v3/series`, `GET/PUT/DELETE /api/v3/series/{id}`, `GET /api/v3/series/lookup?term=` | Series. `lookup` takes words, `tvdb:<id>` or `imdb:<id>`; `DELETE ?deleteFiles=true` deletes the series' folder (only inside a root folder) |
| `GET /api/v3/episode?seriesId=`, `GET/PUT /api/v3/episode/{id}`, `PUT /api/v3/episode/monitor` | Episodes and their monitoring |
| `/api/v3/rootfolder` | Root folders, with free space and folders not yet series |
| `GET /api/v3/filesystem?path=`, `GET /api/v3/filesystem/type?path=` | The folder browser behind **Browse…** (decision 114): the pod's whole file system, as Sonarr's; system folders (`#recycle`, `@eaDir`, …) and dot names hidden |
| `/api/v3/qualityprofile`, `/api/v3/qualitydefinition`, `/api/v3/customformat` | Quality (also their `schema`) |
| `/api/v3/tag`, `/api/v3/language`, `/api/v3/languageprofile` | Tags; languages (Sonarr's list; language profiles as Sonarr 4: one, deprecated) |
| `/api/v3/indexer` (+ `schema`, `test`, `testall`, `?forceSave=true`) | Torznab indexers; Prowlarr adds and updates them. The API key shows as `********`. The schema also lists Newznab and `test` passes a Newznab one untested, for Prowlarr's app test; a Newznab indexer is never kept (decision 124) |
| `/api/v3/downloadclient` (+ `schema`, `test`, `testall`) | qBittorrent and Transmission, each with the category `catasonarr`; passwords show as `********` |
| `/api/v3/releaseprofile`, `/api/v3/delayprofile` (+ `PUT reorder/{id}?after=`), `/api/v3/remotepathmapping` | Release and delay profiles, remote path mappings |
| `GET /api/v3/release?episodeId=` or `?seriesId=&seasonNumber=`, `POST /api/v3/release` | The interactive search: every release with its decision and rejections; grab one (kept 30 min). It waits at most 45 s for the indexers (decision 131). With Sonarr v4's `shouldOverride`: the episodes (of the series searched only), quality, languages and download client chosen (decision 183). A release of an unknown series grabbed by a client (Ruddarr) is tied, as Sonarr, by the `episodeId` or `seriesId` sent, else by what was searched (decision 184) |
| `GET /api/v1/release?episodeId=` or `?seriesId=&seasonNumber=` | Catasonarr's own, for the page (decision 131): the same releases, and how each indexer answered (`ok`, `failed`, `timedOut`, `disabled`, with the message and until when) |
| `GET/PUT /api/v1/jackett`, `POST /api/v1/jackett/apikey`, `/test`, `/sync` | Catasonarr's own, for Settings → Indexers → Jackett (decision 132): the address, the API key (`********`, never shown; read from Jackett), whether its indexers are kept, the last sync; Dex session only |
| `POST /api/v1/release/search?episodeId=` or `?seriesId=&seasonNumber=`, `GET /api/v1/release/search/{id}`, `POST …/{id}/stop` | Catasonarr's own, for the page (decision 133): start an interactive search, read it while it runs (each indexer as it answers, the releases once done), stop waiting. With `&term=`, that text is searched as written (decision 181) |
| `GET /api/v1/release/terms?episodeId=` or `?seriesId=&seasonNumber=` | Catasonarr's own (decision 181): what the search's field shows at first, the series (`seriesId`, `seriesTitle`), and its titles to pick (saved, goes by, original, pt-PT, English, TVmaze, alternates) |
| `POST /api/v1/release/check` | Catasonarr's own (decision 183): the decision on a release of the last interactive search with its episodes, quality and languages chosen (body as `POST /api/v3/release` with `shouldOverride`) |
| `GET`, `POST`, `DELETE /api/v1/series/{id}/search-terms` | Catasonarr's own (decision 181): the titles saved to search a series by, first; `POST {term}` leaves out a season or episode at its end, `DELETE ?term=`; audited |
| `GET /api/v3/indexerstatus` | Each indexer's health (decisions 131 and 134): until when it is left out and why, and its last test (when, passed, why not) |
| `GET /api/v3/queue`, `/queue/details`, `/queue/status`; `DELETE /queue/{id}`, `/queue/bulk`; `POST /queue/grab/{id}`, `/queue/grab/bulk` | The queue: one item per episode of each download in `catasonarr`, and the releases held back; remove (`removeFromClient`, `blocklist`, `skipRedownload`) or grab a held-back one now; `/bulk` takes `{"ids": [...]}` (decision 156) |
| Catasonarr's own `GET /api/v1/queue/attention`; `GET /api/v1/queue/{downloadId}/health`; `POST /api/v1/queue/{downloadId}/force-resume` | Needs attention and Stalled (decision 197): how many downloads need attention and are stalled; a torrent's files and their progress, seeds and peers, trackers and their messages, last activity; force it to start (audited, `download.forceResumed`) |
| Catasonarr's own `GET /api/v1/queue/import/{downloadId}`; `POST` the same with `{"files": [{"file": "...", "episodeIds": [...]}]}` | Import anyway (decision 193): a finished download's video files with their episodes, quality and why the import rejected them; then import the files chosen whatever the rejection, with the episodes chosen when given (an existing file goes to the recycle bin): `202` at once, the import runs in the background, one at a time per download, and the queue shows how it went; audited (`download.importStarted` with `anyway`, `episodefile.imported` with `importedAnyway`) |
| `GET /api/v3/episodefile/sources?episodeFileIds=`; `DELETE /api/v3/episodefile/{id}`, `/bulk` with `removeTorrents`; `GET /api/v3/series/{id}/torrents`; `DELETE /api/v3/series/{id}` with `removeTorrents` | Catasonarr's own (decision 157): the torrent each file came from and whether it is still in its client; a series' torrents in the clients; delete them with the files or the series |
| `GET /api/v3/rename?seriesId=&seasonNumber=`; Catasonarr's own `GET /api/v1/rename?seriesIds=&seasonNumber=&titleChoice=&keepNames=` (or `all=true`) | What a rename would change: files (Sonarr's); name, folder and files (decision 147), each file with its `originalName`; with `keepNames`, only each file to its season folder (decision 177). The rename is a command: `Rename` (with `keepNames`), `RenameFiles`, `RenameSeries` |
| Catasonarr's own `GET /api/v1/rename/folders?seriesFolderFormat=&seasonFolderFormat=&specialsFolderFormat=` | What folder formats would make, unsaved (decision 175): `examples` (folder now and after), `season`, `specials`, `changes`, `clashes`, `withoutTvdb` |
| Catasonarr's own `GET /api/v1/fixmatch/candidates?term=`, `GET /api/v1/series/suspects`; Sonarr's `GET /api/v3/health`; the command `FixMatch` (`seriesId`, `tvdbId`; or `path`, `tvdbId` from Import library) | Fix match (decision 176): the series TVmaze finds, each with its `seriesId` and `path` in the library; the series that may be in another's folder, with `why`; the health checks |
| `GET /api/v3/wanted/missing`, `GET /api/v3/wanted/cutoff` (paged by MongoDB; `sortKey` = `episodes.airDateUtc`, `series.sortTitle`, `episode`, `title`, `quality`; `monitored`, `includeSeries`; Catasonarr's own `lightSeries` and `seriesIds`) | The episodes missing, and those below their cutoff with their file (decisions 145 and 149) |
| Catasonarr's own `GET /api/v3/wanted/count?monitored=&seriesIds=` | How many are missing and below the cutoff, and whether the start's backfill is still running (series done and in all), for the badges (decision 149) |
| `GET/POST /api/v3/customformat`, `GET/PUT/DELETE /customformat/{id}`, `GET /customformat/schema` | The custom formats and their conditions, with Sonarr's choices for each select (decision 151); Catasonarr's own `trashId`, the TRaSH Guides' id (decision 152) |
| Catasonarr's own `POST /api/v1/customformat/trash/match` | Gives each custom format without a `trashId` the one of the TRaSH Guides' format of the same name (decision 152) |
| `GET /api/v3/qualitydefinition`, `PUT /qualitydefinition/update` | The quality sizes, MB per minute: minimum, preferred, maximum (decision 152) |
| Catasonarr's own `GET/PUT /api/v1/qualityprofile/{id}/limits` | A profile's cap on each episode: `maxEpisodeSizeMb` for episodes up to `upToMinutes` (decision 152) |
| Catasonarr's own `GET/POST /api/v1/profiles/recyclarr.yml`, `/api/v1/profiles/catasonarr.yml` | Export (YAML) and import (YAML in the body; answers what changed and what was left out) of Recyclarr's file and Catasonarr's own (decision 152) |
| Catasonarr's own `GET /api/v1/recyclarr/managed`, `PUT /api/v1/qualityprofile/{id}/recyclarr`, `PUT /api/v1/customformat/{id}/recyclarr` (`{"managed": true}`) | The profiles and custom formats that are Recyclarr's, which the export holds; marked by themselves when Recyclarr or an import of recyclarr.yml creates or changes them (decision 152) |
| Catasonarr's own `GET /api/v1/profiles/changes` | The repository's recyclarr.yml and catasonarr.yml, as mounted, against what Catasonarr has: each that differs written again, with what differs (decision 152) and which of those are profiles Catasonarr does not have yet (`notYet`, decision 153) |
| `/recyclarr/api/v3/**` | Sonarr's API for Recyclarr, with the same key, so System → Tasks tells its syncs apart (decisions 152 and 153) |
| Catasonarr's own `GET /api/v1/series/scores?seriesId=&profileId=&qualityId=` | Each series' files: lowest and average custom format score, files by score and by quality, below the cutoff (decision 151) |
| Catasonarr's own `GET/PUT /api/v1/qualityprofile/default` | The profile new series get when none is chosen (decision 151) |
| `PUT /api/v3/series/editor` | Sonarr's series editor: `seriesIds` with `qualityProfileId`, `monitored`, `seasonFolder`, `seriesType`, `monitorNewItems` (decision 151) and Catasonarr's own `autoUpgrades` (decision 161) |
| Catasonarr's own `GET /api/v1/series/upgrades` | Every series with `qualityProfileId`, `monitored`, `monitoring` and `autoUpgrades`: Wanted → Upgrading, the Series page's *Upgrades…* and *Monitoring…* (decisions 161 and 163) |
| Catasonarr's own `POST /api/v1/series/monitoring` | `{seriesIds, monitor}`: applies a monitor option to series already there (decision 163) |
| Catasonarr's own `GET /api/v1/backups`, `POST /api/v1/backups` (`{reason}`; also with the API key, decision 170) | The backups (`available`, `backups`: name, `createdAt`, bytes, reason, by, counts; `making`: the one being made, with `percent`, `now` and each collection, decision 172; `loading`: the one being loaded, with `percent`, `phase`, `now`, `phases` and each collection's counts, decision 174) / Backup now (`201` when made; `409` without the folder) (decision 171) |
| Catasonarr's own `GET /api/v1/backups/{name}/download`, `POST /api/v1/backups/{name}/load?force=`, `POST /api/v1/backups/upload?force=` (multipart `file`, up to 512 MB) | A backup as a file, with its secrets; load one of the folder or a file: what it did per collection (`created`, `updated`, `kept`, `unchanged`, `deleted`) and the backup made first (`safety`); `400` not a backup or cut short, `409` while another loads |
| `GET/POST /api/v3/qualityprofile`, `GET/PUT/DELETE /qualityprofile/{id}`, `GET /qualityprofile/schema` | The quality profiles (cutoff, qualities and groups, custom formats' scores); delete refused while a series uses one; a change grades the files of its series again (decisions 149 and 150) |
| `GET /api/v3/history` (paged; `sortKey` = `date`, `eventType`, `sourceTitle`, `series`, `episode` or `quality`, `sortDirection`; Catasonarr's own `lightSeries=true`: the series as id and titles only, decision 142), `/history/since`, `/history/series`, `POST /history/failed/{id}` | Grabs, imports, failures, deleted files, sorted over the whole history (decision 139); mark a grab as failed |
| `GET /api/v3/blocklist` (paged), `DELETE /blocklist/{id}`, `/blocklist/bulk` | Releases never grabbed again |
| `GET /api/v3/episodefile?seriesId=`, `GET/DELETE /api/v3/episodefile/{id}`, `DELETE /episodefile/bulk` | The episodes' files with quality, custom formats and MediaInfo; delete sends to the recycle bin |
| `/api/v3/config/naming`, `/config/mediamanagement`, `/config/indexer`, `/config/downloadclient` | Sonarr's settings pages, each a view of Catasonarr's settings |
| `DELETE /api/v3/command/{id}` | Cancels a command still queued, never one that started (decision 153) |
| Catasonarr's own `GET /api/v1/tasks/now`, `/scheduled`, `/history?kind&status&task&page&pageSize`, `/names`, `/stats` | System → Tasks (decision 153): what runs and waits (with `percent` and `detail` for a run that says how far it is, decision 172); the scheduled tasks with their last and next run (Recyclarr's from its API); the runs that ended, of 7 days; the tasks seen; the figures of the dashboard |
| Catasonarr's own `POST /api/v1/tasks/scheduled/{key}/run`, `PUT /api/v1/tasks/scheduled/{key}` (`{"enabled": false}`) | Run a scheduled task now (Recyclarr's: asks Recyclarr for a sync); switch one off or on (decision 153) |
| `GET/POST /api/v3/command`, `GET /api/v3/command/{id}` | `RefreshSeries` (then a rescan), `RescanSeries`, `SeriesSearch`, `SeasonSearch`, `EpisodeSearch`, `MissingEpisodeSearch` (with Catasonarr's own `seasonNumber` for one season; only what is missing is grabbed, decision 141), `CutoffUnmetEpisodeSearch` (both with Catasonarr's own `seriesIds`, decision 158; the latter with `keepUpgrading`, decision 161), `SeriesSearch` and `SeasonSearch` with Catasonarr's own `upgrades` (without it only what is missing is grabbed, decision 161), `RssSync`, `RefreshMonitoredDownloads` |
| `GET /api/v1/apikey` | Catasonarr's own, for Settings → General's *Show* and *Copy* (decision 123): the API key, through the Dex session only (the key itself never reaches `/api/v1`); never cached, each read an event |
| `GET/PUT /api/v3/catasonarr/settings`, `POST /api/v3/catasonarr/plex/test` | Catasonarr's own: every setting (Plex included, its token never) and the Plex test |
| `GET /MediaCover/{id}/poster.jpg`, `fanart.jpg` | A series' poster and fanart kept by Catasonarr (decision 128), for the page (Dex session); kept a year by the browser |
| `GET /api/v3/calendar?start=&end=&unmonitored=&includeSeries=` | The episodes airing between two moments, as Sonarr's calendar (decision 130): only monitored ones unless `unmonitored=true` |
| `GET /feed/v3/calendar/Catasonarr.ics?token=` | The calendar as an iCal feed (decision 130), from 7 days ago to 28 ahead; no login, its own token |
| `GET /api/v1/calendar/feed`, `POST /api/v1/calendar/feed/renew` | Catasonarr's own, for the page's *iCal feed* (decision 130): the feed's address with its token, and a new token (the old address stops working); Dex session only |
| `GET /api/v1/version` | Catasonarr's own version and build time, for the side bar (decision 127), and Grafana's address, for the error card (decision 129); not Sonarr's version |
| `GET /api/v1/changes`, `GET /api/v1/changes/kinds` | catarr's, for Activity → History → *Everything* (decision 213): what Catasonarr did, from Cataudit, newest first (`kind`, `without`, `text`, `seriesId`, `who`, `trackingId`, `from`, `to`, `page` or a place, `olderThan`/`newerThan`, `size`, `count`; decision 216), and the kinds there are; `424` when Cataudit does not answer; Dex session only |
| `GET /api/v1/changes/summary` | catarr's, for the history's *Summary* (decision 218): how many changes, by kind and by day, with the search's filters and `tz`, whose days; counted by Cataudit; Dex session only |
| `GET/PUT/DELETE /api/v1/tautulli`, `POST /api/v1/tautulli/test` | catarr's, for Settings → Tautulli and the menu (decision 217): whether it is set and how its readings go; keep its address and key, once Tautulli accepts them (never in an answer: `********`); forget them; test them; each audited; Dex session only |
| `GET /api/v1/statistics/space`, `/watched`, `/viewings`, `/viewings/count`, `/unwatched`, `/downloads` | Catasonarr's own, for Statistics (decision 217): `period` (`30d`, `12m`, `all`) or `from` and `to`, `tz`, `months`; they only read; Dex session only |
| `GET /api/v1/notices`, `PUT /api/v1/notices` | catarr's, for Settings → General → Notices and a notice's *Notify* switch (decision 198): the kinds of change seen and those not told (`<entity>.<action>@<user\|apiKey\|app>`); setting them is audited (`notices.changed`); Dex session only |
| `GET /api/v1/imdb`, `POST /api/v1/imdb/check`, `PUT /api/v1/omdb`, `POST /api/v1/omdb/test` | catarr's, for Settings → General → IMDb (decision 200): where IMDb's files stand, check them now (on their own thread), OMDb's key (tested, then kept; never in an answer: `********`; audited `omdb.saved`) and today's requests; Dex session only |
| `GET /api/v1/series/{id}/files/unrecognised`, `POST /api/v1/series/{id}/files/import`, `PUT /api/v1/series/{id}/files/ignored` | Catasonarr's own, Import files… (decision 206): the folder's files no episode has, each with a guess (`episodeIds`, `how`), and those ignored; import the chosen ones where they are (`{"files": [{"file", "episodeIds"}], "rename": true}`, 202, in the background); set the files ignored (audited) |
| `GET/POST /api/v1/nameformats`, `PUT/DELETE /api/v1/nameformats/{id}`, `PUT /api/v1/nameformats/order`, `POST /api/v1/nameformats/test`, `GET/POST /api/v1/series/{id}/nameformats`, `PUT …/order`, `PUT …/choices`, `POST …/preview` | Catasonarr's own, file name formats (decision 209): the general ones with the tags and the built-in formats; add, change, delete, order (audited); test a name with a format or as Catasonarr reads it; a series' formats, the general and built-in ones it turns off, and a format's preview on its files no episode has |
| `GET /api/v1/series/{id}/imdb/preview` | Catasonarr's own (decision 203): what numbering the series as IMDb would do (or back as TVmaze), changing nothing: each episode now and then, its file and whether its name fits, the folder's files that fit no episode and whether they would |
| `GET /api/v1/series/{id}/imdb`, `PUT /api/v1/series/{id}/imdb/numbering` | Catasonarr's own (decision 200): a series' IMDb rating, the values and episodes that came from IMDb (with their ratings), the seasons IMDb numbers otherwise; numbering as IMDb or TVmaze (`{"numbering": "imdb"}`, audited `series.numberingChanged`, then refreshed) |
| `POST /api/v1/plex/auth`, `GET /api/v1/plex/auth/{id}` | Catasonarr's own, for Settings → Plex's *Authenticate with Plex.tv* (decision 126): a PIN from plex.tv and its sign-in page, then whether the sign-in ended; through the Dex session only; the token is kept in MongoDB and never in an answer |
| `POST /api/v3/catasonarr/import/sonarr` | Catasonarr's own: the import from a Sonarr backup (below) |
| `GET /api/v1/connections`, `GET /api/v1/connections/pulsar/health`, `GET /api/v1/connections/mongodb/health` | Catasonarr's own, for Settings → Connections (decision 119): Pulsar's addresses and MongoDB's connection without its password, and a health check of each; Dex session only |

**Series data**: [TVmaze](https://www.tvmaze.com/api) (CC BY-SA, credited in the page's footer), found by
TheTVDB's id as the clients send it. With a TMDB token, [TMDB](https://www.themoviedb.org) gives the pictures and
the summary in pt-PT. Every series is refreshed every 12 hours (only those TVmaze changed, or a week old).

**IMDb, the second source** (decision 200): IMDb's daily files (its non-commercial datasets, for personal use) are
checked every 6 hours (System → Tasks, *IMDb's files*), downloaded to the PVC `catasonarr-imdb` only when IMDb
changed them, and read on a thread of their own (*Read IMDb's files*) into `catasonarr_imdb_titles`: every series in
short, for searching, and the library's series in full (episodes, ratings, names in other countries). With an OMDb
key (Settings → General → IMDb), [OMDb](https://www.omdbapi.com) gives the day each episode aired, at most 900
requests a day, each answer kept (`catasonarr_omdb_cache`; a season airing is asked again daily). Each add and
refresh joins IMDb to TVmaze, and **IMDb wins where it says something**: the series' rating, year, runtime, genres
and end; each episode's title (never a placeholder such as "Episode #3.1"), runtime and day of airing (the time of
day and zone stay TVmaze's). **The numbering stays TVmaze's** (TheTVDB's in most series, as the indexers search):
each episode is paired with IMDb's by its title, then its day, then by order in its season when as many are left
(decision 205); IMDb adds the episodes past TVmaze's last (their TVmaze id is minus their IMDb number); a season where
IMDb numbers a paired episode otherwise keeps TVmaze's and the series' page names it, with *Number as IMDb…* (per series, audited, then refreshed: the episodes in IMDb's order); *Compare
numbering…* (decision 203) shows first, changing nothing, each episode now and as IMDb numbers it, its file and
whether its name fits, and the folder's files that would fit; the window itself does not scroll, only its episodes
and its files (decision 210). The refresh
also reads the series IMDb's files changed and those with a season airing. The page shows IMDb's rating (series and
episodes, linking to IMDb), marks each value that came from IMDb, and the Series list orders and filters by rating;
Add series' search also finds, by IMDb's names, the series TVmaze's and TMDB's did not.
What came from IMDb is kept per series in `catasonarr_imdbseries` (backed up with OMDb's key; IMDb's files and
OMDb's answers are not: they come again).

**Pictures** (decision 128): each series' poster (500 px) and fanart (1280 px) are kept by Catasonarr on the PVC
`catasonarr-mediacover` and served at `/MediaCover/<id>/poster.jpg` and `fanart.jpg`. *Refresh all* downloads again
only the pictures that changed; *Refresh all ▾ → Force refresh all* deletes them all and downloads them again. The list of series is
kept in memory, and the page shows the last list the browser kept while Catasonarr answers.

**Calendar** (decision 130): Month, Week and Agenda, each episode coloured by its state (downloaded green, missing
red, on air amber, upcoming purple, unmonitored grey) over its series' posters; with the pointer on a day, its posters
light up and a card beside it fans them out with the day's episodes; a click on the day (or its "+N more") keeps a
card open with all of them, without leaving the month (decision 133). *iCal feed* gives the address to subscribe to
in a calendar app (Apple Calendar, Thunderbird, Outlook), with its own token: *Renew* turns the old address off.
The feed answers only on the home network. *Search for missing (n)* (decision 199), as Sonarr's, searches for the
episodes shown that aired, have no file, are monitored and are not downloading, after asking with how many.

**Downloads** (decision 137): on a series' page an episode in the download queue shows where its download stands
(e.g. *Downloading 45%*, *Import pending*) instead of *Missing*, updated every 10 s; on the calendar it is blue. The
interactive search's table sorts by any column and shows only the approved releases unless *Only approved* is off.

**Live pages** (decision 118): Series, the calendar, a series' detail, Import library and Settings update themselves when
something changes, here, through a client (Seerr) or by Catasonarr itself, and a notice says what changed (those of
the same 2 s together). Catasonarr's events reach the pages through the system bridge `pages-catasonarr`, the topic
`catacumbas69/catasonarr/pages` (message TTL 1 h), the subscription `catasonarr-pages-<pod>-<suffix>` of each replica
(non-durable since decision 158: it goes with its pod; in Catapulsar's Consumers panel, `pages`) and the WebSocket
`/api/v1/updates`. Which changes are told is a choice (decision 198): **Settings → General → Notices** lists each
kind of change seen by who made it (people, API keys, Catasonarr), and each notice has a *Notify* switch (off: not told again; decision 201); its *See…* opens the changes it tells
(decision 213) and a click elsewhere on it closes it (decision 211); kept in
MongoDB (`catasonarr_notices`), so for every browser. Until changed, the commands sent with an API key are not told
(Seerr's *RefreshMonitoredDownloads*, every minute).

**Everything that happened** (decision 213): **Activity → History** has a choice, *Downloads and files* (Sonarr's
history) or ***Everything***: every change Catasonarr made or was asked for, newest first, read from Cataudit, which
keeps them for good. It is filtered by kind, who made it (Recyclarr among them, decision 223), text and days; ▸ opens all a change says (before and after,
a rescan's files not added with why), with links to all that came with it (the same tracking id), to only its series'
changes and to the series. The scheduled tasks and the API keys' commands are left out until asked for. The filters are
in the address; What, Who and Days are in **Filters ▾**, each one on a chip (decision 228);
⟳ reads either list again (decision 214). The pages after the first stay as of the
moment the first was read, so new changes do not shift them (decision 215); each is read from the last or first change shown, not by passing over
the ones before, and the total is counted with the first only (decision 216). A notice's *See…* opens it on the changes told, and a series' page has *All changes*.

***Summary***, beside its pages (decision 218), shows the same changes counted: the total, by day and by kind, the most
frequent first, of the last 30 days unless days are chosen; a click on a kind opens the list on it. With Tautulli set, it
also says how many episodes were watched in the same days, which opens Statistics → Watched.

**Statistics** (decision 217), in the menu only once Tautulli accepted its key in **Settings → Tautulli**:

- **Space**: the largest series, by quality, by video codec, and how the library grew (its size is kept once a day);
- **Watched**: hours over the time (a click on a column lists under it the episodes watched then, when and by whom,
  decision 221), the most watched series (a click says who and when) and by person (a click
  lists the series they watched, decision 231, and one on a series its episodes, decision 232);
- **Unwatched**: the series with files no one watched for 6, 12 or 24 months, and the space they take. It only shows;
- **Downloads**: grabbed and failed, and the indexers that give and fail the most.

Every hour (System → Tasks → *Read Tautulli*) the episodes watched to their end are read into `catasonarr_viewings`:
person, episode, when and for how long, never the address nor the device. When Tautulli stops answering, the pages say
how old the figures are. A series is found by its title in Plex, its title here or its other names; *Unwatched* lists the
titles that match none.

A file found on the disk counts from the date it has there, one imported from a download from the day it was imported
(decision 220).

**Tooltips** (decision 121): every button, button-like link, tick box and menu says what it does, half a second
after the mouse rests on it or when the keyboard reaches it. A new control gets one with `tip` in `el()` (or
`data-tip` in `index.html`).

**Import library** (the page's *Import library*, decision 115): as Sonarr's Library Import, the folders of a root
folder that are no series yet, matched in TVmaze by name and year (`The Office (2005)`) or by an id in the name
(`{tvdb-79168}`); check the matches, change the wrong ones, set monitoring and profile, and import. Nothing is
searched for when importing. **Refresh** reads the NAS again: what was imported leaves, new folders come in, and
the rows already there keep their choices.

**Jackett** (decision 132): in Settings → Indexers → Jackett, give Jackett's address (with its base path, e.g.
`http://jackett.catacumbas69.com:8080/jackett`), **Get API key from Jackett** (when Jackett has no admin password),
tick **Sync Jackett's indexers** and **Save**: each indexer configured in Jackett that searches TV becomes "<name>
(Jackett)" here, kept in step every hour, as Prowlarr's full sync. Delete Prowlarr's "Jackett all" indexer then.

**Indexers that fail** (decision 131): an indexer that fails is left out of the searches and the RSS sync for a
while that grows with each failure in a row (1 minute up to a day, as Sonarr), and at least as long as Prowlarr
disabled it ("Indexer is disabled till …"). Settings → Indexers says which are left out and why; *Test all* brings
back those that work again. Each test is kept (decision 134): its result, its time and when the indexer may be asked
(at once when it passed; when it failed, Prowlarr's "disabled till", else an hour), shown under each name; a new
indexer is tested within a minute, and one whose test failed is tested again when its time comes. Only those whose
last test passed are asked (decision 136). The list is in three tabs with their counts (decision 140): **OK** (asked),
**Quarantine** (last test failed, or left out after a failure in a search) with *Test* on each and *Test
quarantined*, and **Untested** (new ones); each indexer moves by itself to the tab its health says. The page opens on
OK. Jackett and *RSS and releases* have their own tabs next to them; the tabs and the buttons (*Add Torznab*, *Test
all*, *Test quarantined*) stay at the top while the page scrolls (decision 142).
The interactive search shows each indexer as it answers (and how long it took), waits at most 45 s, and *Stop
waiting* decides on what came (decision 133). Its field (decision 181) changes the search: left as it came, the usual
search; changed, the text is sent as written; *Titles ▾* picks one of the series' titles, and *Save for the series*
keeps it to be searched first by every search after (never to recognise a release); *Filter* keeps the releases with
every word written, in any column. Saved titles are forgotten there (×) or in *Edit* (*Search titles*). *Grab* on a release whose name does not say its
episodes (*Unknown Series*, decision 183) asks for them instead: the season and episodes of the series searched, its
quality, languages and download client; the rules are asked with what was chosen, and a rejection is confirmed.

**Activity** (decision 122; *Needs attention* and *Stalled*, decision 197: the downloads that are not fine, each with
why and which files, and the stalled torrents with their files, seeds, peers, trackers and since when they are still,
*Force resume* or *Replace…*; the number of those that need attention or are stalled beside Activity, read again
at each change of a download, decision 208): the queue (without the
downloads in Needs attention or Stalled, decision 201; Sonarr's API keeps them all; progress, state and why an
import waits; remove, blocklist, grab a held-back release now; *Filter* keeps the items with every word written, in any column, until another page is opened,
decision 186; the series' list next to it, a click on a series' name or *Only these series* (the series of the
ticked items) show only those series, also until another page is opened, and **↗** opens the series, decision 193;
a tick per item and one for all shown, then *Grab selected* or *Remove selected…* on the ticked items shown (the
toolbar's buttons are icons with a tooltip, on one line, decision 196),
which removes the torrents and their files from the client too unless unticked, decision 156; **Replace…** on a
stalled download removes its torrent, blocklists the release, ticked by default, and searches for another,
decision 157; **Import…** on a blocked download lists its files and why each was rejected, and imports the ticked ones
anyway, with the episode chosen when the import could not tell it, in the background, decision 193; a download being
imported shows a bar, its percentage and the file it is on, decision 196), the history (a page at a time, by event; mark a grab as failed) and the blocklist. Every column sorts
(a click, again to reverse; the order is kept in the browser): the queue and the blocklist in the browser, the
history too while it has up to 2000 records (read once, sorted and paged in the browser, decision 144), else by
Catasonarr over every page; the tabs, the buttons and the headings stay in place while a list scrolls
(decision 139).

**What runs in the background** (decision 153): while something runs or waits, a badge in the top bar says how many (its
ring turns while something runs); a click shows each, with *Cancel* on a queued command, and a link to **System →
Tasks**: **Now** (what runs, what waits, the next scheduled runs), **Scheduled** (each task's schedule, last run, what
it did, next run; *Run now*; on/off; Recyclarr's sync read from Recyclarr), **History** (every run that ended, 7 days,
by kind, outcome and task in **Filters ▾**, decision 228; ⟳ reads it again) and **Dashboard** (its four figures and sub-tabs fixed while the page scrolls; runs by hour
and by day, by kind, in sub-tabs: every run, only the failures, and without the scheduled tasks run every 10 minutes or
more often; and **By task**, each task's runs, failures and times, decision 158). Every run is an event `task.*`. The scheduled tasks run
one at a time, each again its time after its run ended, as `@Scheduled` ran them.

**Names** (decision 146): each series keeps four names (original, pt-PT, English, TVmaze's) and goes by one of them
(**Goes by** on its page): its title everywhere, and with a rename its folder and files. New series go by the
original (romanized when not Latin); those added before keep TVmaze's. The original shows in italics under the
title and on the card. Searches use every name; Add series also finds series by their original name (TMDB).

**Rename** (decision 147), only when asked: **Rename…** on a series (name, folder and files), on a season (its
files) and on the Series page (every series to rename, one name for all if wanted); after the naming changes the
page offers the list. A preview first: old names struck through above the new, each chosen or not. Extras
(subtitles, .nfo) follow their video; the release's name stays on the file.

**How a series is monitored** (decision 163): the Add's *Monitor* (All episodes by default; Future episodes, Missing,
Existing, Recent, Pilot, First and Last season, None) can be applied later to series already there: **Monitor…** on a
series' page, or **Monitoring…** on the Series page for many at once (every series with how it is monitored now,
filtered by name and by that, *All shown* to tick them). *Future episodes* unmonitors every aired episode, even with
a file, monitors what has not aired and the seasons to come (new seasons monitored); *Missing* is the episodes
without a file and those not aired, *Existing* those with a file and those not aired. Downloads already in the queue
are left there. The option is kept on the series (`monitoring`; until one is applied, the one it was added with;
*Not set* for those imported from Sonarr) and shown on its page; each application is a `series.updated` with how
many episodes were monitored and unmonitored. The Series page filters by it, by Monitored, by Upgrade automatically
and by quality profile, with *Show all*.

**The Series filters on one row** (decision 178): the filters are in a **Filters ▾** panel (with how many are on),
and each filter on shows in the row as a chip whose × turns it off; the search, *Filters*, the chips, Order, *Show
all* and the count keep to one row from 900 px wide (chips that do not fit fade out).
The series' cards have no tooltip (decision 179); their ⚠ keeps its own.

**The Series page's order** (decision 173): **Order** beside the filters: title, year, genre (a section per genre with
its count, each series in its first; *No genre* last), added to Catasonarr, newest episode added (the newest file's
date, `statistics.lastFileAdded`, Catasonarr's own field), next episode, size on disk, episodes missing (the share of
the counted episodes without a file) and rating; **↑/↓** turns it round, each order starting the natural way (the
newest, the biggest, the soonest; title and genre from A). Series without the value go last, equal ones by title. On
hover a card says what the order reads of it. Title A-Z at first; the choice is kept in the browser.

**Folders** (decision 175): Settings → Media management → **Folders** (out of Episode naming): the series' folder from
*Title*, *Title (Year)*, *Title (Year) {tvdb-id}* or *Custom…* (Sonarr's tokens), the season and specials folders, and
how they look with series of the library (those sharing a name first): each folder now and with the format, how many
would change, the names more than one series would get, and the series without a TheTVDB id when the format has it.
The formats name the series added from now on; after a save that would change folders, **See the folders…** opens the
rename with only those series and only their folder, to choose (nothing is renamed by itself).

**Fix match** (decision 176), as Plex's: on a series' page (and on each suspect, and per folder in Import library),
the series its folder belongs to is chosen from TVmaze, each with where it is in the library. When it is in the
library with another folder, the two **swap folders**; when it is not, it is added with this folder, the profile and
the monitoring of the one that had it, which leaves the library (its files stay on the NAS). Nothing moves on the NAS:
the files are linked again to the episodes of the series that now has their folder (by their names, keeping what was
read of them), those not linked before are added (not as *found on disk*: no history, no alert), and what fits none
stays where it is, unlinked, listed. It runs as the command `FixMatch` (System → Tasks), each series a
`series.matchfixed` event; then each series offers to put its files in their season folders or rename them. In Import
library, a folder given to a series of the library takes it from its old folder, whose files stay there to import.
**Suspects**: each rescan looks at the series' folder; season folders the series has no season for, or at least 3
files fitting none of its episodes and a fifth of them, mark the series ⚠ (card, its page with *Fix match…*, the
filter *May be in another's folder*) and **Series → Library check** (decision 202, was System → Health; the Series list says how many above it) lists them, with why, *Fix match…* and *Rescan*; Sonarr's
`GET /api/v3/health` says how many. When most of those files bear the series' own name (decision 205), the
series is no other's: its files are **not recognised** (named in a way Catasonarr does not read), said so, with
*Compare numbering…* instead of *Fix match…*, and Sonarr's health check says it apart. A rescan reads such names
too: in a season folder, the season and episode written together after the series' name (`Season #1/Allo Allo -
101 - The Fallen Madonna.avi` is S01E01; `Season #1` is a season folder like `Season 1`), else the episode's
title in the name (specials included), when it means one episode. **Import files…** (decision 206, on the series'
line of files not recognised, in the Library check and in *Compare numbering…*) lists the folder's files no episode
has, each with its episode guessed (changeable), and imports the ticked ones where they are with their episodes
(renamed to the series' format when *Rename* is ticked, as it is at first); **Ignore** marks a file as no episode
(an extra, a trailer): a rescan leaves it and it counts in no check (`catasonarr_ignoredfiles`, backed up, audited
`series.filesIgnored`).

**File name formats** (decision 209): Hugo's own formats, written with tags, e.g.
`{series} - {season}x{absolute} - {title}` for `Carnivale - 2x19 - Damascus.avi` (season 2, the 19th episode of the series: S02E07). The tags:
`{series}`, `{year}`, `{season}`, `{episode}`, `{lastepisode}`, `{absolute}`, `{lastabsolute}`, `{date}` (or
`{airyear}`, `{airmonth}`, `{airday}` in any order), `{title}`, `{quality}`, `{group}` and `{any}`; separators match
one another, letters any case, the video extension is left out and anything may follow the last number. The general
ones are in **Settings → Media → File name formats** (with the tags, a test of a name as Catasonarr reads it, and
the 98 built-in formats, taken from Sonarr's source, each with what it is for and a name it reads); a series' own in its **Edit… → File name
formats…**, which also turns off the general and built-in ones it should not use, and previews a format on its files
no episode has. A general format with `{season}` and `{absolute}` is warned about, as it would read every series'
2x16 as the 16th of the whole series (decision 212). A name is read by the series' formats, then the general ones, then the built-in ones: the first that
reads it decides. They read the files on disk, the downloads and the releases (a release only with `{series}`, and a
series' format only for that series). Kept in `catasonarr_nameformats` and `catasonarr_seriesformats`, backed up,
audited.

**After a change, the files** (decision 177): a new series type, season folders on or off, or a Fix match asks whether
to **move the files to their season folders** (names kept) and whether to **rename** them; each shows first what it
would change, file by file. Every file keeps its **original name**: the name it had before it was first renamed (a
file found on the NAS keeps the name it was found with), shown in the file's details and in the rename's preview.

**Search and actions apart** (decision 164): on the Series page and in Wanted → Missing and Cutoff unmet, the search
is on one row and the actions on another, a thin line between them; both stay under the top bar while the page
scrolls. Series: the filter, its selects, *Show all* and the count; then *Refresh all* (▾ *Force refresh all*, *Only rescan
the folders*; decision 204), *Upgrades…*, *Monitoring…* and *Rename…*. Wanted: the **Series** box, *Unmonitored too* and the pages; then
*This page*, *Search selected* and *Search all*.

**Backups** (decision 171): **System → Backups** lists Catasonarr's own backups, in the NAS folder
`/volume1/Backups/meloes/catasonarr` (mounted at `/backups`): its settings (quality definitions and profiles, custom
formats, delay and release profiles, tags, root folders, remote path mappings, indexers, Jackett, download clients,
Plex, the calendar's feed, the notices, OMDb's key, Tautulli's address and key, the library's size each day, the series numbered as IMDb, the files ignored and the file name
formats, naming and
every setting), its library (series, episodes, files) and its history
(history, blocklist, torrents), with the ids' counters; one gzipped line of MongoDB's extended JSON per record. Made
every day by the backup of meloes (decision 170, with the API key), with **Backup now**, and before every load; the
newest 20 and the first of each of the last 6 months are kept. **Download** saves one on the computer: it holds every
password, API key, OMDb's and Tautulli's keys and Plex's token as they are (Hugo's choice; it asks first, and it is audited). **Load…** (one of
the folder) and **Load a file…** (one from the computer) **merge** by default: a record changed after the backup was
made stays as it is, the others become the backup's, those only in the backup are created, nothing is deleted, and
loading it again changes nothing more. When a record changed is `updatedAt`, which every write now sets (all at once,
in the MongoDB template and its save events); a record written before that counts as older than any backup.
**Force** (ticked once more) makes every collection exactly the backup's and deletes what it does not have. A backup
of how things were is made first; then the lists kept in memory and the Wanted are made again. Each backup, load,
force, download and removal is an event (`backup.created`, `backup.loaded`, `backup.forced`, `backup.downloaded`,
`backup.pruned`), a load with what it created, updated, kept, left and deleted per collection. Not backed up: the
queue of commands, the releases held, the indexers' health, the tasks' runs and TRaSH Guides' copy.

While one is made (decision 172) **System → Backups** shows how far it is, read again every 1.5 s: a percentage (each
collection weighs its records, counted first), the collection being written and each one done or waiting. **Backup
now** opens a dialog with the same, which can be closed while it goes on and says at the end what it made. A backup
is a background run (`backup`): the badge of what runs and System → Tasks show it with its percentage. One is made at
a time; another waits for it. **Refresh** reads the list again.

A load says how far it is too (decision 174), in its dialog (after choosing merge or force; it can be closed while the
load goes on), in System → Backups and in the tasks' badge (`backup-load`): three phases, reading and checking the
file, the backup of how things are and loading the records, each weighing as long as it took in the last load (kept
in `catasonarr_loadtimes`; equal the first time), moving inside by the file read, that backup's progress and the
records loaded; the collection being loaded, and each one's records so far, created, updated, kept, the same and
deleted. **Load a file…** shows first the file being sent (MB of MB).

**Upgrades only where asked** (decision 161): a series upgrades its files below the cutoff by itself (the RSS sync,
a search no one asked for) only when **Upgrade automatically** is on: off by default, for every series already
there and for those added (Seerr too). Off, a release that would replace a file is rejected with *The series
upgrades only on request*; a search someone asks for still upgrades: Wanted → Cutoff unmet (*Search*, *Search
selected*, *Search all*, each asking first, with **Keep upgrading these series**, unticked, which turns them on), an
episode's *Search* or *Interactive…*. A series' **Search monitored…** and a season's **Search season…** ask: only
what is missing (the default) or the upgrades too; `SeriesSearch` and `SeasonSearch` without `upgrades` (Seerr's)
grab only what is missing. The quality profile still says how far upgrades go (*Upgrades allowed* and its cutoff):
without it, not even a search asked for upgrades. Turned on and off on the series' page (beside Monitored), in its
**Edit…**, in the Series page's **Upgrades…** (every series, with a filter) and in **Wanted → Upgrading** (the series
that are on, each with *Turn off*); in Cutoff unmet they show *auto*. Each change is a `series.updated` with
`autoUpgrades` before and after. The releases held back before this go on as they were.

**Wanted** (decisions 145 and 149): **Missing** (episodes already aired, without a file) and **Cutoff unmet** (a
file below its profile's cutoff: quality or custom formats' score), each tab with its count. Monitored only, or
*Unmonitored too*; every column sorts, on the server, 50 a page; choose episodes (or the whole page) for *Search
selected*, *Search* and *Interactive…* on each, and *Search all* (asks first: every episode is a search on every
indexer). The **Series** box (decision 158) suggests the names as they are typed and keeps only the series whose name
has what it holds, several when several do: the lists, their counts and *Search all*. Each episode keeps its file's id and each file whether it is below the cutoff and its score, kept by
every write of a file and graded again in the background when a profile, a custom format a profile scores or a
series' profile changes (one `wanted.recalculated` event, with the counts of each series). The first start fills
them in for every series (`wanted.backfillStarted` … `wanted.backfillFinished`); meanwhile the page says it is
calculating.

A series' page
shows each episode's file (quality, size, below the cutoff) with *Search* and *Interactive…* per episode and per
season, *Search monitored* and *Refresh* (TVmaze, TMDB and IMDb, then the folder; ▾ *Only rescan the folder*,
decision 204), and *Search missing* for the series and for each monitored season: only the
monitored episodes already aired and without a file, never an upgrade; a season pack only when every episode in it
is missing, else episode by episode (decision 141). Each episode has *Info* (decision 143): the episode, its file's
full path (with *Copy*), size, quality, languages, release group, release and original name, custom formats, the
video, audio and subtitles ffprobe read, and its last 10 events in the history. The interactive search lists every release found, best first, with its
score and why it was rejected; any can be grabbed. **Settings** (decision 150) are in sections, each in sub-tabs
that stay at the top with the section's buttons: General (Connections, API key, About, Root folders, Tags),
Indexers (OK, Quarantine, Untested, Jackett, RSS and releases), Download clients (Clients, Finished and failed),
Profiles (Release, Delay, Remote path mappings), Media management (Episode naming, Folders, File name formats,
Importing, Quality profiles, Custom formats, Qualities) and Plex. Each opens on the sub-tab last used in the browser (Indexers on OK). **Quality profiles**: add, edit, clone,
delete (not while a series uses one); the editor sets *Upgrades allowed* and *Upgrade until*, the qualities best
first (tick, ▲▼, group with the one below, ungroup) and the custom formats' scores. The series' page shows its
profile with its cutoff ("HD-1080p · until WEB 1080p"). **Custom formats** (decision 151): add, edit, clone,
delete, import and export their JSON (Sonarr's and the TRaSH Guides'), with every condition Sonarr has. **Scores**:
each file's score (the points of its custom formats in the profile) beside its quality, and each series' lowest
and average with how it comes about, on its page (*On disk*) and in the lists of a profile's series and of the
series with files of a quality (Media management → Qualities). **★ Default profile**: Add series and the library
import start on it, the API uses it when no profile is sent, and *Apply the default…* gives it to series chosen.
A click on a file's **score** shows where each point comes from (each custom format and its conditions), the
quality and score against the cutoff, the points it lacks and the most in theory
(`GET /api/v1/episodefile/{id}/score`, decision 152). **Edit…** on a series' page (decision 152), as Sonarr's: its quality profile, whether new seasons are monitored,
its type and season folders; a new profile grades its files again, nothing is searched for.
**Sizes** (decision 152, Media management → Qualities): each quality's minimum, preferred and maximum MB per minute.
**Cap on each episode** (the profile's editor, *Size*): Catasonarr's own, e.g. 2 GB for episodes up to 45 minutes;
a season pack passes when each episode fits. **TRaSH Guides**: *Match with TRaSH* gives the custom formats their
`trash_id` by name. **Export YAML / Import YAML…** (Quality profiles): recyclarr.yml (profiles, the sizes the guides
have, their custom formats by `trash_id`, as Recyclarr reads it) and catasonarr.yml (the cap, the default profile,
delay profiles, other sizes, own custom formats), with only the profiles and custom formats marked **Recyclarr**
(a badge in each list; a click makes it *local*, Catasonarr's only). After each change that a mounted file holds (on meloes
catasonarr.yml, `CATASONARR_PROFILES_FILE`), the page shows it written again, with what differs, to commit in
`microshift/apps/catacumbas69-apps/catasonarr/profiles/`: otherwise the next start undoes the change. A change that
recyclarr.yml holds goes, from Export YAML, to `microshift/apps/media/recyclarr/recyclarr.yml`, or Recyclarr's
Sunday sync undoes it.

**Import of downloads**: a finished torrent in `catasonarr` (its path as Catasonarr sees it, through the remote path
mappings) has each video file matched to its episodes and read with ffprobe; Sonarr's import rules decide (not a
sample, enough free space, an upgrade, not imported before, an episode title when needed). Accepted files are moved
into the series' folder under Sonarr's name, the old file to the recycle bin; then the torrent and its data are
removed from the client (*Remove completed*, on by default). Nothing is done with an unknown series: the queue says
why.

**Import from Sonarr**: quality, custom formats, the naming (folders and episode files), the general settings (not
the recycle bin), the qBittorrent and Transmission clients **with their passwords** (their category becomes
`catasonarr`; a host inside K3s becomes `<name>.catacumbas69.com`, port 80, http), release and delay profiles, remote
path mappings and their tags, from the zip of a Sonarr backup (System → Backup → Backup Now, then download it;
decisions 120 and 122), on the Mac:

```
bash microshift/apps/catacumbas69-apps/catasonarr/catasonarr-import-sonarr.sh ~/Downloads/sonarr_backup_v4.0.14.2939_2026.11.25_21.00.00.zip
```

It reads the zip's `sonarr.db` in a temporary folder, without unzipping anything next to the zip, and asks for the
API key without showing it. `CATASONARR_URL=http://localhost:8086` sends it to the Catasonarr in IntelliJ instead
(profile `no-auth`, no key). Delete the zip afterwards: it holds Sonarr's API key and the clients' passwords.

## Two ways in

| Path | Login | Who |
|---|---|---|
| `/api/v3/**` with a key | Sonarr's API key, in `X-Api-Key` or `?apikey=` (the key of the Sonarr it replaces) | Prowlarr, Bazarr, Overseerr, Jellyseerr, Homarr, the import script |
| `POST /api/v1/backups` with the key | The same key; only this one of Catasonarr's own calls (decision 171) | The backup of meloes (decision 170) |
| `/api/v3/**` without a key | The Dex session, with CSRF (`X-XSRF-TOKEN`) | The page |
| everything else | Dex (`https://auth.catacumbas69.com`), as Catapulsar (SEC-2): `/api/**` answers `401`, pages go to Dex | The browser |
| `/actuator/health/**`, `/actuator/prometheus`, `/swagger-ui.html`, `/v3/api-docs` | none | Probes, Prometheus (Catasonarr's own metrics too, decision 157), API docs |

`GET /api/v3/system/status` answers with Sonarr's field names, `appName` `Sonarr` (Recyclarr and Ruddarr refuse
any other, decision 169), `instanceName` `Catasonarr` and, as `version`, the
version of the Sonarr it replaces (`CATASONARR_SONARR_VERSION`, default `4.0.20.0`), so the clients' version
checks pass. Recyclarr goes through `/recyclarr/api/v3/...` (decision 152), the same API with the same key.

## Configuration

Catasonarr's own settings are `catasonarr.*`; catarr's are `catarr.*` (decision 180), filled from the same
`CATASONARR_*` variables below: the variables did not change. `catarr.collection-prefix=catasonarr_` keeps catarr's
collections Catasonarr's, and `catarr.app-name=Catasonarr` is the name catarr shows.

| Variable | Default | |
|---|---|---|
| `CATASONARR_AUTH_API_KEY` | *(empty: refuses to start with login)* | Secret `catasonarr-api-key` (key `api-key`), written by `catasonarr-secret.sh` |
| `CATASONARR_AUTH_CLIENT_SECRET` | *(empty: refuses to start with login)* | Secret `catasonarr-oidc` (key `client-secret`), written by `dex-secret.sh` |
| `CATASONARR_AUTH_ISSUER`, `CATASONARR_AUTH_CLIENT_ID` | `https://auth.catacumbas69.com`, `catasonarr` | Dex |
| `CATASONARR_INSTANCE_NAME`, `CATASONARR_SONARR_VERSION` | `Catasonarr`, `4.0.20.0` | What `system/status` says |
| `CATASONARR_TMDB_TOKEN` | *(empty: TMDB off)* | TMDB's API Read Access Token; Secret `catasonarr-tmdb` (key `token`), written by `catasonarr-secret.sh tmdb` |
| `CATASONARR_IMDB_DIR` | a folder of the temporary directory | Where IMDb's daily files are kept (decision 200); on meloes `/imdb`, the PVC `catasonarr-imdb`. `catarr.imdb.omdb-daily-budget` (900) caps OMDb's requests a day |
| `CATASONARR_TVMAZE_URL`, `CATASONARR_TMDB_URL` | `https://api.tvmaze.com`, `https://api.themoviedb.org/3` | The tests point TVmaze at a fake |
| `CATASONARR_METADATA_REFRESHINTERVAL`, `CATASONARR_METADATA_REFRESHINITIALDELAY` | `PT12H`, `PT10M` | The refresh of every series |
| `CATASONARR_COMMANDS_KEEP` | `7d` | How long finished commands are kept; the background runs of System → Tasks, catarr's, are kept `catarr.tasks.keep` (7 days) |
| `CATASONARR_RECYCLARR_URL`, `CATASONARR_RECYCLARR_API_KEY` | *(empty: Recyclarr not shown)* | Recyclarr's API, for its next sync and Run now in System → Tasks (decision 153); on meloes `http://recyclarr.media.svc.cluster.local:7982` and the Secret `recyclarr-api-key`, copied by `recyclarr-secret.sh` |
| `CATASONARR_PROFILES_FILE`, `CATASONARR_RECYCLARR_FILE` | *(empty: none)* | The repository's catasonarr.yml (applied at start when it changed; on meloes from the ConfigMap `catasonarr-profiles`) and recyclarr.yml (not mounted on meloes), each compared after each change in Settings (decision 152) |
| `CATASONARR_TRASH_API_URL`, `CATASONARR_TRASH_RAW_URL` | `https://api.github.com`, `https://raw.githubusercontent.com` | Where the TRaSH Guides' custom formats are read (kept a day) |
| `CATASONARR_OUTSIDE_PULSAR_SERVICE_URL`, `CATASONARR_OUTSIDE_PULSAR_BROKER_URL`, `CATASONARR_OUTSIDE_MONGODB_HOSTS` | `http://meloes:31080`, `pulsar://meloes:31650`, `meloes:32017` | Shown in Settings → Connections as the way in from outside (IntelliJ, Compass); Catasonarr itself uses the cluster's names |
| `SPRING_DATA_MONGODB_URI` | the ReplicaSet in the cluster | Secret `catacumbas69-apps-mongodb` (key `uri`) |
| `PULSAR_SERVICE_URL`, `PULSAR_BROKER_URL`, `PULSAR_LISTENER_NAME` | the cluster's | As the other apps (§2.1) |
| `CATAPONTE_URL` | `http://cataponte:8082` | Where the `audit-catasonarr` bridge is registered |
| `CATAUDIT_URL` | `http://cataudit:8084` | Cataudit, which Activity → History → *Everything* reads (decision 213) |
| `SPRING_PROFILES_ACTIVE` | *(not set: login on)* | `no-auth` turns both logins off (IntelliJ, tests) |

## Run locally

Run `CatasonarrApplication` (port **8086**). IntelliJ *Environment variables* (replace `<user>` and `<password>`;
`.idea/` stays out of Git, CFG-2). `SPRING_PROFILES_ACTIVE=no-auth` turns off both logins, Dex for the page and the
API key for `/api/v3`; without it Catasonarr refuses to start for lack of the client secret and the key:

```
SPRING_PROFILES_ACTIVE=no-auth;PULSAR_SERVICE_URL=http://192.168.86.35:31080;PULSAR_BROKER_URL=pulsar://192.168.86.35:31650;PULSAR_LISTENER_NAME=external;SPRING_DATA_MONGODB_URI=mongodb://<user>:<password>@192.168.86.35:32017/catacumbas69?authSource=admin&directConnection=true;CATAPONTE_URL=http://localhost:8082
```

Start it after Cataudit and before Catapulsar: Cataponte → Cataudit → Catasonarr → Catapulsar. It registers `audit-catasonarr` in Cataponte at start-up and retries while Cataponte is not up. It
creates `catacumbas69/catasonarr` and its `events` topic in the Pulsar it points at. Open <http://localhost:8086>;
`curl -s http://localhost:8086/api/v3/system/status` answers without a key. `/data` and `/downloads` exist only in
the pod: on the Mac, add a local folder as root folder (Settings) to try adding series. TVmaze needs no key; for
TMDB add `;CATASONARR_TMDB_TOKEN=<token>` (never in Git).

## Test

`mvn verify` in `apps/`: unit tests (TVmaze's mapping, monitoring rules, folder names, titles, default profiles;
**Sonarr's 1409 parser cases**, `NetRegex`, episode file names, MediaInfo, the queue),
`SecurityConfigTests` with both logins on, `ProvisioningIT` and `SeriesApiIT` against real Pulsar and MongoDB
(Testcontainers; `SeriesApiIT` adds a series the way Overseerr does against a fake TVmaze, and imports quality rows
from Sonarr). The page's HTML, CSS and JavaScript are linted and formatted as Catapulsar's (ESLint, Stylelint,
html-validate, Prettier; `npm run format` fixes the formatting). What catarr took has its tests in catarr.

## The page's code

Plain HTML, CSS and JavaScript, no framework and no build (decision 165), in `src/main/resources/static/`, one
folder per area of the page with its scripts and its styles side by side. The generic core is catarr's, served from
its jar under `/catarr/` (decision 180): state, calls (`api.js`), elements and dialogs (`dom.js`), the session, live
updates and which of them are told (`system/notices.js`, Settings → General → Notices), tooltips, the folder browser,
sorted lists, the base styles and the bars, the badge of what runs and the fonts. `app.js`, first, says which app the page is (`APP`: id, name, icon), and Catasonarr's scripts give catarr's
what they call back: `route()`, `onApiWrite(path)`, `dateTime()` and `openRows()`.

| Folder | What it holds |
|---|---|
| `core/` | What every page uses besides catarr's: formats and dates (`format.js`), loading and errors (`problem.js`), scores |
| `series/` | The Series page (`list.js`, its order in `order.js`), a series' page and its episodes, posters, names, renames, Fix match and the suspects (`match.js`), monitoring and upgrades, editing and deleting |
| `add/`, `import/` | Add series, Import library |
| `calendar/` | The calendar (`calendar.js`) and its month, week and agenda (`views.js`) |
| `wanted/` | Missing and Cutoff unmet (`wanted.js`), Upgrading (`upgrading.js`) |
| `activity/` | The queue, the history (`history.js`; everything Catasonarr did in `changes.js`, its counts in `summary.js`) and the blocklist |
| `statistics/` | Statistics (`statistics.js`) and its charts, plain HTML and SVG (`charts.js`; the year under the first label of each, decision 229), which the history's summary uses too |
| `search/` | Interactive search |
| `settings/` | Each settings tab in its file (`folders.js`: Media management → Folders; `nameformats.js`: File name formats, also a series' window); `settings.js` has the tabs and what they share |
| `system/` | System → Tasks, its dashboard and Backups (the Library check, once Health, is in `series/check.js`); the badge of what runs is catarr's |

The scripts are classic scripts, listed in `index.html` in order: each only declares (functions, constants, the
state it keeps) and `main.js`, last, starts the page. A name is declared once across all of them, catarr's included;
ESLint is told each file's neighbours' names and catarr's, so a name used and declared nowhere, declared twice, or
one catarr calls back and Catasonarr does not declare, fails the lint. `main.css`
imports each area's styles in order: the later win where two say the same.

## Deploy

`microshift/apps/catacumbas69-apps/catasonarr/` and the ArgoCD Application `catasonarr` (manual Sync, as the other
apps). One replica, 512 Mi / 1 Gi (heap ~512 Mi, decision 148), with the OpenTelemetry agent. It runs as user and group 1000 (as Sonarr's
PUID/PGID) and mounts the NAS as Sonarr does: `/data` (`/volume1/Media`) and `/downloads` (`/volumeUSB4/usbshare`);
the image has `ffprobe` (Alpine's `ffmpeg`). Before the first Sync, see the one-time setup
in [`microshift/apps/catacumbas69-apps/README.md`](../../microshift/apps/catacumbas69-apps/README.md#catasonarr).

Prometheus watches its readiness: `CatacumbasServiceDown` (critical) fires when no replica is ready, and
`CatacumbasConsumerPaused` when its pages consumer is paused (orch.md decision 154).

Its connections (orch.md decision 191) are checked when it starts, at every full hour and when Catapulsar asks: `mongodb`, `pulsar-broker`, `pulsar-admin`, and outside the platform each download client that is on
(`download-client:<name>`), each indexer with RSS or a search on (`indexer:<name>`), `jackett`, `plex` and `tautulli` when they are
on, each tested as its Test button does without keeping the result; shown in Catapulsar → Consumers → Connections,
alerted on after 15 min down (`CatacumbasConnectionDown`), pausing nothing.
