# Glossary

The acronyms, rule prefixes and names used in [`orch.md`](orch.md), the READMEs and the ADRs. Versions are in
[`TECHNOLOGIES.md`](TECHNOLOGIES.md).

**Keep it current (DOC-6):** a change that brings a new acronym, rule prefix or name into the docs adds it here in
the same commit.

## Project names

| Name | Meaning |
|---|---|
| **catacumbas69** | The project and this repository; also the Pulsar tenant, the MongoDB database and the domain `*.catacumbas69.com` |
| **Catapulsar** | Web UI for Pulsar and BFF for the other apps (port 8081; formerly Pulsário) |
| **Cataponte** | Runs the bridges: consumes a topic and fans each message out to other topics (8082; formerly Passário) |
| **Cataudit** | Owns the audit trail (8084) |
| **Catasonarr** | TV series manager that speaks Sonarr's API v3 (8086; decision 109); GPL-3.0 |
| **Sonarr** | The open-source TV series manager Catasonarr replaces; its API v3 is what Prowlarr, Bazarr, Overseerr, Jellyseerr and Homarr speak |
| **Seerr** | The request app (merge of Overseerr and Jellyseerr) on meloes; sends series to Catasonarr as to a Sonarr (decision 116) |
| **Prowlarr** | The indexer manager on K3s; adds its indexers to Catasonarr as to a Sonarr (Apps → Sonarr, decision 124) |
| **Jackett** | The other indexer manager on K3s (`jackett.catacumbas69.com:8080/jackett`); Catasonarr reads its indexers itself (decision 132) |
| **TVmaze** | The free series database Catasonarr reads series and episodes from (decision 112); CC BY-SA |
| **catacommons** | Shared Java library of the apps (not a service) |
| **catarr** | Shared library of the media apps (not a service): what Catasonarr and Cataradarr share, with its common page under `/catarr/` (decision 180); GPL-3.0 |
| **Cataradarr** | The films manager to come, Radarr's replacement, as Catasonarr is Sonarr's (decision 180) |
| **meloes** | The NUC that runs MicroShift, where everything in `microshift/` is deployed |
| **necromancer** | The Mac (Intel, macOS 13) where the code is written, built and pushed |
| **K3s cluster** | The other cluster, synced by Flux from `clusters/` and `apps/<group>/`; not part of these apps |
| **system bridge** | A bridge an app registers itself at start-up, `audit-<app>`, copying its events to Cataudit |
| **goes by** (titleChoice) | The name a Catasonarr series uses as its title, folder and file names: original, pt-PT, English or TVmaze's; the others still find its releases (decision 146) |
| **quarantine** | Catasonarr's indexers whose last test failed or that a search failure leaves out for a while: not asked until they pass a test (Settings → Indexers, decision 140) |
| **flow** / **tracking id** | A request and everything it leads to (e.g. an episode's search, grab, download, import and Plex scan); its events share one `trackingid`, a UUID, which Catapulsar's audit filters by (EVT-9, decision 138) |
| **cutoff** | The quality (or group) of a profile at which upgrades stop (*Upgrade until*), with the custom formats' *Upgrade until score*; a file below it is in Wanted → Cutoff unmet (decisions 145, 149 and 150) |
| **grade** | What a Catasonarr file keeps about its series' profile: below the cutoff or not (`cutoffNotMet`) and its custom formats' score; worked out on each write and again when a profile changes (decision 149) |
| **backfill** | Catasonarr's first start after decision 149: every episode's file id and every file's grade filled in, in the background, between `wanted.backfillStarted` and `wanted.backfillFinished` |
| **custom format** | A set of conditions (release title, group, language, source, resolution, size, indexer flag, release type) a release or a file meets or not; each quality profile gives it points (Media management → Custom formats, decision 151) |
| **score** | A release's or a file's custom format score: the sum of the points its formats have in the series' profile; a series' score is its files' lowest and average (decision 151) |
| **default profile** (★) | The quality profile new series get when none is chosen, also through the API (decision 151) |
| **sub-tab** | A section inside a settings page (e.g. Media management → Quality profiles), kept at the top with its buttons; each page opens on the last one used in the browser (decision 150) |
| **Recyclarr** | The tool that syncs quality profiles, sizes and the TRaSH Guides' custom formats from a YAML file into Sonarr; on meloes it syncs `recyclarr.yml` into Catasonarr every Sunday through `/recyclarr` (decision 152) |
| **viewing** | An episode someone watched to its end in Plex, as Tautulli marks it; stopped and gone on with, it is still one (decision 217) |
| **Renovate** | The tool that looks for new versions of the charts and images in `microshift/` every day and opens a pull request for each one asked for; run by the Renovate Operator on meloes (decision 222) |
| **Dependency Dashboard** | The GitHub issue where Renovate lists the updates it found: a ticked box asks for that pull request (decision 222) |
| **TRaSH Guides** | The community's guides for Sonarr and Radarr: custom formats (each with a `trash_id`), sizes and profiles, which Recyclarr applies (decision 152) |
| **trash_id** | A custom format's id in the TRaSH Guides; recyclarr.yml names formats by it, and Catasonarr keeps it on each format it matched (decision 152) |
| **recyclarr.yml** / **catasonarr.yml** | The repository's profile files (`microshift/apps/media/recyclarr/` and `microshift/apps/catacumbas69-apps/catasonarr/profiles/`): Recyclarr's (profiles, sizes, the guides' custom formats) and Catasonarr's own (the cap on each episode, the default profile, delay profiles, other sizes, own custom formats) (decision 152) |
| **Recyclarr's** (mark) | A quality profile or custom format that Recyclarr manages: marked by itself when Recyclarr or an import of recyclarr.yml creates or changes it; only these go to the exported YAML. The others are *local*, Catasonarr's only (decision 152) |
| **cap on each episode** | Catasonarr's own limit in a quality profile: the most an episode may take, for episodes up to a length; a season pack passes when each episode fits (decision 152) |
| **quality size** (quality definition) | A quality's minimum, preferred and maximum MB per minute of episode, as Sonarr's Settings → Quality (decision 152) |
| **task run** / **background run** | One run of work Catasonarr does in the background: a scheduled task, a command, its own work after a change, or a Recyclarr sync; kept 7 days with what it did and how long it took, each step an event `task.*` (decision 153) |
| **scheduled task** | Work Catasonarr runs by itself again and again (RSS sync, Check downloads…), one at a time, again its time after its run ended; can be run now or switched off (decision 153) |
| **System → Tasks** | Catasonarr's page of the background work: Now, Scheduled, History and Dashboard; the badge in the top bar opens a panel of what runs and waits (decision 153) |
| **Alertmanager** | Part of the monitoring on meloes: holds the alerts Prometheus' rules raise (`catacumbas69-alerts.yaml` and the chart's); Grafana shows them and Catapulsar's 🔔 counts those firing (decision 154). It sends no notification |
| **dead letter** / **DLQ** | A message that kept failing on its own, moved after `dlq.max-deliveries` deliveries to `<topic>-<subscription>-DLQ` with the subscription `dlq`, where it waits for someone (decision 154, from orch.md decision 154) |
| **kill overkill** | Decision 154: Catametricas (topic statistics, 2026-10-31) and Catavigia (alerts with history, 2026-11-07) removed, replaced by Pulsar's state now, Prometheus, Alertmanager and Grafana |
| **file name format** | A way file and release names are written, that Catasonarr reads: Hugo's, written with tags, general or a series', tried first; then Sonarr's built-in ones (decision 209) |
| **tag** (of a file name format) | A part of a file name format in braces that reads one thing: `{series}`, `{season}`, `{episode}`, `{absolute}` (the number in the whole series), `{date}`, `{title}`, `{any}`… (decision 209) |
| **built-in format** | One of Sonarr's 98 expressions for names, in Sonarr's order, tried after Hugo's formats; shown with an example, and a series can turn each off (decision 209) |

## Rule prefixes (orch.md)

Every rule has an ID `<PREFIX>-<n>`; the prefix names the area.

| Prefix | Area | Section |
|---|---|---|
| **ARCH** | Architecture | §2 |
| **CFG** | Configuration contract | §2.1 |
| **READ** | Readability principles, every language | §3.1 |
| **JAVA** | Java conventions | §3.2 |
| **HTML** | HTML conventions | §3.3 |
| **JS** | JavaScript conventions | §3.4 |
| **CSS** | CSS conventions | §3.5 |
| **DOC** | Documentation | §3.6 |
| **CODE** | Java and Spring code structure | §4.1 |
| **PUL** | Pulsar usage | §4.2 |
| **MONGO** | MongoDB usage | §4.3 |
| **EVT** | Events | §4.4 |
| **API** | REST contracts and errors | §5 |
| **UI** | Catapulsar's frontend | §6 |
| **PERF** | Performance | §7 |
| **RES** | Resilience | §8 |
| **TEST** | Testing | §9 |
| **OBS** | Observability | §10 |
| **SEC** | Security | §11 |
| **OPS** | Build and deploy | §12 |
| **GIT** | Workflow and definition of done | §13 |
| **G** | A known gap: code that does not yet follow a rule | §14 |

The strength words come from RFC 2119: **MUST** / **MUST NOT** are mandatory, **SHOULD** is the default unless
there is a written reason, **MAY** is optional.

## Technical acronyms

| Acronym | Stands for | Here |
|---|---|---|
| **ADR** | Architecture Decision Record | `apps/docs/adr/NNNN-title.md` (DOC-4) |
| **ANSI** | American National Standards Institute | Its escape codes colour a terminal's text; Alloy takes them out of Seerr's log lines (decision 120) |
| **API** | Application Programming Interface | Each app's REST API under `/api/v1` |
| **ARIA** | Accessible Rich Internet Applications | `aria-label`, `aria-describedby`: what a screen reader says; Catasonarr's tooltips (decision 121) |
| **BFF** | Backend For Frontend | Catapulsar's API, which forwards to the other apps for its UI (ARCH-2) |
| **BOM** | Bill Of Materials | The Spring Boot parent that manages library versions |
| **CA** | Certificate Authority | Our own CA, issued by cert-manager (decision 97) |
| **CI** | Continuous Integration | The GitHub Actions workflows |
| **CORS** | Cross-Origin Resource Sharing | Closed by default (API-7; `CATAPONTE_CORS_ALLOWED_ORIGINS`) |
| **CPU** | Central Processing Unit | meloes has 4; requests and limits in each Deployment |
| **CRD** | Custom Resource Definition | Kubernetes types added by operators (cert-manager, Prometheus, MongoDB) |
| **CRI-O** | Container Runtime Interface, OCI implementation | MicroShift's container runtime |
| **CRUD** | Create, Read, Update, Delete | The bridges' API in Cataponte |
| **CC BY-SA** | Creative Commons Attribution-ShareAlike | TVmaze's data licence: credited in Catasonarr's page |
| **CF** | Custom Format | Sonarr's scored release traits; Catasonarr scores releases and files with them (decision 122) |
| **CSRF** / **XSRF** | Cross-Site Request Forgery | Catapulsar's and Catasonarr's token in the `XSRF-TOKEN` cookie (SEC-2) |
| **DLQ** | Dead-Letter Queue | The topic a message goes to after too many failed deliveries (decision 68) |
| **DNS** | Domain Name System | The records that point `*.catacumbas69.com` at meloes |
| **DOM** | Document Object Model | The page Alpine.js updates |
| **DTO** | Data Transfer Object | The records the REST APIs read and write |
| **DV** / **HDR** | Dolby Vision / High Dynamic Range | Video kinds ffprobe finds (`DV HDR10`, `HDR10Plus`, `HLG`, `PQ`); Sonarr's `{MediaInfo VideoDynamicRangeType}` (decision 122) |
| **ECDSA** | Elliptic Curve Digital Signature Algorithm | The key type of our CA (P-256) |
| **ECS** | Elastic Common Schema | The JSON layout of the apps' logs (OBS-3) |
| **ffprobe** | FFmpeg's media prober | Reads each episode file's codecs, languages, HDR and runtime, as Sonarr (decision 122) |
| **GitOps** | Git as the source of truth for what runs | Argo CD on meloes, Flux on K3s |
| **GPL** | GNU General Public License | Sonarr's licence, so also Catasonarr's (`apps/catasonarr/LICENSE`, GPL-3.0) |
| **HTTP(S)** | HyperText Transfer Protocol (Secure) | Every Route is HTTPS (SEC-8) |
| **iCal** / **ICS** | The iCalendar format (RFC 5545), `.ics` files | Catasonarr's calendar feed, `/feed/v3/calendar/Catasonarr.ics` (decision 130) |
| **ID** | Identifier | Rule IDs, trace IDs, bridge IDs |
| **IT** | Integration Test | Test classes named `*IT`, run by failsafe with Testcontainers |
| **JDK** / **JRE** / **JVM** | Java Development Kit / Runtime Environment / Virtual Machine | Temurin 21 |
| **JSON** | JavaScript Object Notation | Events, API bodies, logs |
| **LTS** | Long-Term Support | Java 25 |
| **LVMS** | Logical Volume Manager Storage | MicroShift's storage (TopoLVM, `topolvm-provisioner`) |
| **MDC** | Mapped Diagnostic Context | Per-thread log fields: `bridgeId`, `trace_id` (OBS-4, OBS-11) |
| **NFS** | Network File System | The NAS share with the media and the downloads |
| **NUC** | Next Unit of Computing | The small Intel PC that is meloes |
| **OIDC** | OpenID Connect | The login protocol Dex speaks (decision 98) |
| **OTel** | OpenTelemetry | The Java agent in every app (OBS-11) |
| **OTLP** | OpenTelemetry Protocol | How the agent sends traces to Alloy (ports 4317 and 4318) |
| **P** / **NP** | Persistent / Non-persistent (Pulsar topic) | Catapulsar's labels for a topic that stores its messages or one that stores nothing (decision 189) |
| **PKCE** | Proof Key for Code Exchange | Used by Grafana's login through Dex |
| **PSI** | Pressure Stall Information | meloes' CPU, memory and I/O pressure, on the host dashboard |
| **PUID** / **PGID** | Process user / group id (linuxserver.io images) | Sonarr's 1000/1000; Catasonarr runs as the same (decision 112) |
| **PV** | Persistent Volume | The static NFS volumes of Catasonarr (`catasonarr-storage.yaml`) |
| **PVC** | Persistent Volume Claim | A pod's disk: MongoDB, Pulsar, Prometheus, Loki, Tempo, Grafana, registry |
| **RBAC** | Role-Based Access Control | Kubernetes permissions; Argo CD's `argocd-rbac-cm` |
| **REST** | Representational State Transfer | The apps' HTTP APIs |
| **RHEL** | Red Hat Enterprise Linux | meloes' operating system |
| **RPM** | RPM Package Manager | How MicroShift is installed on meloes |
| **RSS** | Really Simple Syndication | The indexers' feeds of new releases, read on every RSS sync (every 15 min in Catasonarr, decision 122) |
| **SCC** | Security Context Constraints | OpenShift's pod security; granted by RoleBindings in git (`nonroot-v2` for Catasonarr's user 1000) |
| **SHA** | Secure Hash Algorithm (here: a commit's hash) | The image tag `<version>-<short sha>` (OPS-2) |
| **SSO** | Single Sign-On | One Dex session for Catapulsar, Grafana and Argo CD |
| **qBittorrent** / **Transmission** | Torrent clients | Catasonarr's download clients, each with the category `catasonarr` (decision 122) |
| **TLS** | Transport Layer Security | Ended at the router with the wildcard certificate (`termination: edge`) |
| **IMDb** | Internet Movie Database | Catasonarr's second source (decision 200): its daily files give ratings, years, genres and episodes; IMDb wins where it says something, the numbering stays TVmaze's |
| **OMDb** | Open Movie Database | A service over IMDb's data with a free key: the day each episode aired (decision 200) |
| **Tautulli** | The monitor of Plex: who watched what, and when | Statistics in Catasonarr reads it every hour (decision 217) |
| **TMDB** | The Movie Database | Catasonarr's pictures and pt-PT summaries, when its token is set (decision 112) |
| **TVDB** | TheTVDB | The series ids Sonarr's clients send; Catasonarr finds the series by them in TVmaze (decision 112) |
| **Torznab** | Torrent indexer API in the Newznab style | How Prowlarr's indexers answer Catasonarr's searches and RSS (decision 122) |
| **TTL** | Time To Live | MongoDB TTL indexes; claims and status documents that expire; the 1 h message TTL of `catasonarr/pages` (decision 118); in Catapulsar, a topic's **T** label (decision 189) |
| **WS** / **WebSocket** | A connection that stays open both ways | Catasonarr's `/api/v1/updates`, through which its pages hear about changes (decision 118) |
| **UI** | User Interface | Catapulsar's web page; the Grafana, Argo CD and Pulsar UIs |
| **URI** / **URL** | Uniform Resource Identifier / Locator | MongoDB's connection string; the apps' editable URLs |
| **UUID** | Universally Unique Identifier | The Dex user's ID, a flow's `trackingid` (EVT-9), and other generated identifiers |
| **webcal** | The address scheme that opens an iCal feed in the system's calendar app | *Open in calendar app* in Catasonarr's *iCal feed* (decision 130) |
| **WCAG** | Web Content Accessibility Guidelines | The UI's accessibility target: 2.2 level AA (§3.3) |
| **YAML** | YAML Ain't Markup Language | Every manifest in `microshift/` |
