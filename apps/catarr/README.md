# catarr

catarr is the **library of the media apps** (orch.md decision 180). It holds what Catasonarr shares with
Cataradarr (to come). It is not a service: each app runs it inside itself, with its own settings, collections,
events and page. The two apps stay apart so each keeps answering its original's clients as that original does
(Sonarr's for Catasonarr, Radarr's for Cataradarr). catarr is everything they would otherwise write twice.

**This module is GPL-3.0** ([`LICENSE`](LICENSE)): parts of it (qualities, languages, .NET regex) are translated
from Sonarr's, which is GPL-3.0.

Engineering rules: [`../orch.md`](../orch.md). Decision: orch.md 180.

## What is in it

Part A of decision 180: what in Catasonarr was not already about series.

| Package (`com.catacumbas69.catarr.`) | What it holds |
|---|---|
| `config` | `CatarrProperties` (`catarr.*`), `CatarrApp` (the app's id and name), `CatarrCollections` (the app's collections), `CatarrConfig` (clock, MongoDB's timeouts, Pulsar's clients), login (Dex for the page, the API key for `/api/v3`), filters (trace id, version, `/recyclarr`), OpenAPI, `updatedAt` |
| `quality`, `parser` | Sonarr's qualities and sources; the parser pieces that are not episodes: qualities, languages, extensions, .NET's regex |
| `model`, `dto` | Quality profiles and definitions, custom formats, delay and release profiles, tags, languages, indexers, download clients, remote path mappings, torrents, task runs, Plex's sign-in, the calendar feed's key, which notices are shown (decision 198); the API bodies they travel in |
| `service` | `QualityService` (profiles, definitions, custom formats; it asks the app through `ProfileRules`), `ProfileService`, `RemotePathMappingService`, `TrashGuides`, `RecyclarrMarks`, `Sequences` (ids), `CatarrEvents` and `Flow` (events), `NoticeService` (which changes the page tells, decision 198), the file system, YAML |
| `indexers`, `jackett`, `providers` | Torznab, the indexers and their health, Prowlarr's "disabled till", Jackett read by the app itself, the providers' fields and schema |
| `download`, `decision` | qBittorrent and Transmission, a profile's qualities in order, rejections, release profiles' terms |
| `tasks` | `TaskTracker` (every background run), `ScheduledTasks` and its stats, `Jobs` (the app's list), Recyclarr's API |
| `imdb` | IMDb as a second source (decision 200): `ImdbDatasets` (its daily files, downloaded when changed and read into MongoDB on a thread of their own; the titles an app wants in full come from its `ImdbWanted`), `OmdbService` (OMDb's key, a daily budget and every answer kept), `TsvReader`, `ImdbIds` |
| `tautulli` | Tautulli (decision 217): `TautulliClient` (its API, the key never in an address), `TautulliService` (the key kept once accepted, the viewings read every hour into the app's `viewings`) |
| `media`, `pages`, `controller` | ffprobe's reader, Plex sign-in; the pages' topic and bridge; the controllers of all of these, `/api/v1/notices`, `/api/v1/changes` (the app's events, from Cataudit; decision 213), `/api/v1/tautulli`, `/api/v1/imdb` and `/api/v1/omdb` among them |

Part B is made common when Cataradarr starts, with both cases in view: the decision engine, downloads followed,
the queue, history, blocklist, commands, backups, Sonarr's API mapping and Sonarr's own fields (`tvCategory`).

## How an app uses it

- **Maven**: a module of the reactor (`apps/pom.xml`), before the apps; the app depends on `com.catacumbas69:catarr`.
- **Spring**: the app scans it, `@SpringBootApplication(scanBasePackages = {"com.catacumbas69.<app>",
  "com.catacumbas69.catarr"})` and the same in `@ConfigurationPropertiesScan`.
- **Settings**: `catarr.*`, filled from the app's own variables (Catasonarr's `CATASONARR_*`):
  - `catarr.collection-prefix`: Catasonarr's `catasonarr_`, so its collections did not move. The documents are named
    `#{@catarrCollections.prefix}…`.
  - `catarr.app-name`: used in User-Agents, messages, Plex's product and OpenAPI. The id is `catacommons.app`, for
    the actor of what the app does by itself, threads and Secrets.
  - `catarr.tasks.keep`: how long the background runs are kept.
  - The others: `auth`, `pulsar`, `mongo`, `outside`, `compat`, `trash`, `profiles`, `recyclarr`, `plex`,
    `grafana-url`, `indexers` and `imdb` (`dir`, `datasets-url`, `omdb-url`, `omdb-daily-budget`; defaults in
    `ImdbProperties`), and `tautulli.media-type` (`episode`, the default, or `movie`).
- **Beans the app gives**:
  - a `ProfileRules`: whether a profile is in use, which custom format conditions it knows, and what to do when the
    grading changes (Catasonarr's `SonarrProfileRules`);
  - a `Jobs`: its scheduled tasks, catarr's among them;
  - a `trashRestClient`;
  - an `ImdbWanted` (optional): the IMDb ids to read in full from IMDb's files (Catasonarr's `ImdbSource`: its
    series').
- **Each app keeps its own** indexers, download clients and profiles, as Sonarr and Radarr do. Prowlarr syncs
  both.
- **Errors**: catarr's error handler answers for every controller under `com.catacumbas69`, so the app's
  package must be there (Catasonarr's is `com.catacumbas69.catasonarr`).
- **Integration tests**: `CatacumbasContainers.register(registry, "catarr")`, because Pulsar's settings are
  `catarr.*`.

## The common page

Plain HTML, CSS and JavaScript, as the apps' pages (decision 165). The files are in
`src/main/resources/META-INF/resources/catarr/`, which Spring Boot serves at **`/catarr/`** from the jar:

- `core/`: state, calls (`api.js`), elements and dialogs (`dom.js`), the session, live updates, tooltips, the
  folder browser, sorted lists, and the base, layout, table, dialog and tooltip styles;
- `core/live.js` tells the changes in a notice at the bottom right, except the kinds hidden; each notice has a *Notify*
  switch, `toggleSwitch()` in `dom.js` (decisions 198, 201), and a click elsewhere on it closes it (decision 211);
  with `APP.changes`, a *See…* too, to the app's list of changes on the ones told (decision 213); `splitButton()` there too, a button with its
  other choices behind ▾ (decision 204); `liveWatchers`: what an application follows in every change whatever page
  is shown, such as a badge (decision 208);
- `system/tautulli.js`: Tautulli's address and key, for the app's Settings (decision 217);
- `system/badge.js`: the badge of what runs;
- `system/notices.js`: `noticesSection()`, the app's Settings → General → Notices;
- `system/imdb.js`: `imdbSection()`, the app's Settings → General → IMDb (decision 200);
- `fonts/`: Inter (OFL).

The app's page loads these with its own scripts. Its `app.js`, first, declares `APP` (`id`, `name`, `icon`). It
also declares what catarr's scripts call back:

- `route()`: its router;
- `onApiWrite(path)`: told after each change `api()` made;
- `dateTime(iso)`;
- `openRows(runs)`.

Settings, System → Tasks, scores, dates and the problem card still mix in series and come with part B.

## Test and lint

`mvn verify` in `apps/`: catarr's unit tests (qualities and profiles, the default profile, TRaSH Guides, Recyclarr's
marks, YAML, tasks and the scheduler, indexers and their status, Jackett, providers, qBittorrent, torrents, the
filters, `updatedAt`, Plex sign-in, HDR, flows, notices, IMDb's ids and files), Checkstyle, and ESLint, Stylelint and Prettier on the page
(`package.json`; `npm run format` fixes the formatting). The tests that start a Spring context stay in the app
(Catasonarr's `SecurityConfigTests`, `SystemControllerTest` and others test catarr's controllers there).
