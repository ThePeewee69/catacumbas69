# orch.md — Engineering rules for `catacumbas69/apps`

This file is the single source of truth for **how Catapulsar, Cataponte, Cataudit and Catasonarr are built,
changed and run** (Catametricas and Catavigia were removed on 2026-12-06, decision 154).
It is written for two readers:

- **Humans** — read it top to bottom once; use the checklists when reviewing.
- **Coding agents** — treat every rule tagged `[MUST]` as a hard constraint. Before changing code, read the
  rules for the area you touch. When a rule and existing code disagree, follow the rule and fix the code in
  the same change (or list it under [Known gaps](#14-known-gaps) if out of scope). Never weaken a rule to fit
  the code.

Rule strength follows RFC 2119: **MUST** / **MUST NOT** are mandatory, **SHOULD** is the default unless
there is a written reason, **MAY** is optional. Each rule has an ID (e.g. `ARCH-3`) so reviews and commits
can cite it.

What each part is built with, and the versions, is in [`TECHNOLOGIES.md`](TECHNOLOGIES.md); the acronyms, rule
prefixes and names are explained in [`GLOSSARY.md`](GLOSSARY.md).

This file lives at `apps/orch.md`. `apps/<module>/orch.md` (catapulsar, cataponte, cataudit, catacommons) are
symlinks to it — edit only the original.

---

## 1. System overview

```
                    ┌──────────────────────────────┐
  Browser ─────────▶│  Catapulsar  (:8081)         │──── Admin REST ───▶ Pulsar broker
  (Alpine.js UI)    │  UI + BFF API                │                     (HTTP :8080 / NodePort 31080)
                    └──┬──────────┬──────────┬───┬─┘                     overviews: the state now
         REST bridges  │   REST   │          │   │ REST: alerts firing (decision 154)
                       │   audit  │          │   └──────────────────────────────────────┐
                       ▼          ▼          ▼ catapulsar_settings                      ▼
              ┌──────────────┐ ┌──────────┐ ┌──────────────────────────┐ ┌──────────────────────────┐
              │ Cataponte    │ │ Cataudit │ │ MongoDB  catacumbas69    │ │ Alertmanager (monitoring)│◀─ Prometheus'
              │ (:8082)      │ │ (:8084)  │ │ (ReplicaSet, 3 members)  │ │ Grafana: alerts, history │   rules
              │ bridge engine│ └────▲─────┘ └──────────────────────────┘ └──────────────────────────┘
              └──────┬───────┘      │ consumes cataudit/audit
                     │ binary protocol: user bridges, and audit-<app>: <app>/events → cataudit/audit
                     ▼
               Pulsar broker (:6650 / NodePort 31650)
```

| Component | Responsibility | Owns (data) | Talks to |
|---|---|---|---|
| **Catapulsar** | Web UI for Pulsar (tenants, namespaces, topics, subscriptions, backlog, produce); UI for bridges and for the audit trail (BFF to Cataudit); overviews of the state now, read from Pulsar, with links to Grafana's history; the alerts badge, counted from Alertmanager (decision 154); runtime settings (Cataponte, Cataudit, Alertmanager and Grafana URLs, intervals), published on the settings topic; events for its actions | `catapulsar_settings` | Pulsar Admin API, Pulsar binary (produce/peek, events), Cataponte REST, Cataudit REST, Alertmanager and Grafana REST, MongoDB |
| **Cataponte** | Runs bridges: consumes a source topic and fans each message out to 1..n destination topics; CRUD API for bridge config; system bridges registered by the apps (`audit-<app>`); per-topic traffic counts; loop blocking; bridge areas limited by glob patterns (ADR 0014); events for bridge and area changes; each bridge's state as a metric (decision 154). Runs N replicas, each running every enabled bridge; Pulsar spreads the messages (ADR 0012) | `cataponte_bridges`, `cataponte_areas`, `cataponte_subscription_cleanups`, `cataponte_traffic_minutes`, `cataponte_traffic_totals`, `cataponte_worker_status` | Pulsar binary + Admin API, MongoDB |
| **Cataudit** | Owns the audit trail (ADR 0009): consumes `catacumbas69/cataudit/audit` (fed by the `audit-<app>` bridges), stores every event once, serves a query API | `cataudit_events` | Pulsar binary + Admin API, MongoDB |
| **catacommons** | Shared library (not a service): CloudEvents envelope, event publisher with retries, Pulsar names, start-up provisioning of the tenant/namespace/topics, registration of the app's audit bridge (ADR 0008, 0009) | — | Pulsar binary + Admin API through each app's clients; Cataponte REST |
| **catarr** | Shared library of the media apps (not a service, decision 180): what Catasonarr shares with Cataradarr (to come): qualities and quality profiles, custom formats, delay and release profiles, tags, indexers (Torznab, Prowlarr, Jackett), download clients (qBittorrent, Transmission), remote path mappings, background tasks, TRaSH Guides and Recyclarr, Plex sign-in, login, events and the common page (`/catarr/…`). Settings under `catarr.*`; each app keeps its own collections (its prefix). **GPL-3.0** | each app's, with its prefix (`catasonarr_*`) | MongoDB, Pulsar, Dex, Prowlarr, Jackett, qBittorrent, Transmission, plex.tv, GitHub (TRaSH) through each app |
| **Catasonarr** | TV series manager that speaks **Sonarr's API v3**, so Prowlarr, qBittorrent, Transmission, Bazarr, Overseerr, Jellyseerr and Homarr use it as they use Sonarr (decision 109). Phase 1 (decision 112): series and episodes, root folders, quality profiles, definitions and custom formats, tags and commands, through Sonarr's API v3 and its own page; series data from **TVmaze** (TMDB for pictures and the Portuguese summary). **GPL-3.0** (its release parser is translated from Sonarr's) | `catasonarr_*` | MongoDB, Pulsar (its one events topic), Dex; TVmaze, TMDB (optional), the NAS over NFS (`/data`, `/downloads`); later Prowlarr, qBittorrent, Transmission |

**Names.** The apps were renamed on 2026-10-31: Pulsário → **Catapulsar**, Passário → **Cataponte**,
Contário → **Catametricas** (folders, Maven artifacts, packages, classes, properties, environment variables,
metrics, images and docs). Every MongoDB collection now carries its owner's prefix (`catapulsar_*`,
`cataponte_*`, `catametricas_*`, `cataudit_*`). The apps keep **no backward compatibility** (decision 40): the
collections from before (`pulsario_settings`, `contario_*`, `bridges`, `bridge_traffic_*`, `audit_logs`) held only
test data and were dropped by hand; no code reads or migrates them.

**Events and audit (§15 phases 1–2, §4.4).** Every app owns a Pulsar namespace `catacumbas69/<app>`,
created at start-up, and publishes a CloudEvent to `catacumbas69/<app>/events` for every action it audits.
At start-up each app also registers its **system bridge** `audit-<app>` in Cataponte, which copies those
events to `catacumbas69/cataudit/audit`; Cataudit stores them and is the only audit trail. Catapulsar also
publishes the shared settings to the compacted topic `catacumbas69/catapulsar/settings`, read from phase 3.

Runtime: MicroShift on `meloes` (NUC, `192.168.86.35`), deployed with ArgoCD. Local development runs
from IntelliJ on the Mac (`necromancer`) against the cluster through NodePorts. The technologies and their
versions, layer by layer: [`TECHNOLOGIES.md`](TECHNOLOGIES.md).

---

## 2. Architecture rules

- **ARCH-1 [MUST]** Each service owns its MongoDB collections. A service MUST NOT read or write another
  service's collection. Cross-service data goes through the owner's REST API or its events; there are no
  exceptions. Statistics are read from Pulsar, their history from Prometheus through Grafana (decision 154), and
  shared settings travel on the settings topic (ADR 0011), never through another app's collection.
- **ARCH-2 [MUST]** The browser talks only to Catapulsar. Catapulsar exposes the bridge API to its UI as a
  **backend-for-frontend (BFF)** proxy (`/api/v1/bridges/**` → Cataponte). Cataponte is not exposed outside
  the cluster except for local development.
  *Why:* one origin (no CORS) and Cataponte stays internal. Catapulsar names who made the change in
  `X-Catacumbas69-User` (the user signed in through Dex, decision 100) so Cataponte's audit events name the user.
  The audit view works the same way: the
  browser calls Catapulsar's `/api/v1/audit/**`, which forwards to Cataudit (ADR 0009).
- **ARCH-3 [MUST]** Cataponte is the only component that consumes or produces on behalf of a bridge.
  Catapulsar MUST NOT implement relay logic.
- **ARCH-4 [MUST]** Bridge configuration in MongoDB is the desired state; Cataponte reconciles running
  workers to it on a fixed interval (`bridge.reconcile.interval`). API calls change the document only;
  they MUST NOT start or stop workers directly. This keeps one code path for start/stop/restart.
- **ARCH-5 [MUST]** Cataponte may run **any number of replicas**; every replica runs every enabled bridge and
  **Pulsar spreads the messages** through the bridge's subscription type (ADR 0012, superseding ADR 0002):
  `Failover` (ordered) — one replica receives, the others stand by and take over; `Key_Shared` — spread by key,
  order kept per key; `Shared` (unordered) — spread round-robin. **`Exclusive` is not allowed**: the API refuses
  it and existing bridges were moved to `Failover`. Each replica adds to the traffic counters only what it relayed
  itself, and writes the status of its workers to `cataponte_worker_status`, so `GET /api/v1/bridges/status`
  answers for all replicas. After a subscription type change, replicas restart one by one; a replica whose type
  differs from the consumers still connected fails to start and retries with back-off until they agree.
- **ARCH-6 [MUST]** Bridge delivery is **at-least-once**: the source message is acknowledged only after
  every destination accepted it; any failure → negative ack → redelivery. Consumers of destination topics
  MUST tolerate duplicates. Do not add "exactly-once" claims anywhere without Pulsar transactions.
- **ARCH-7 [SHOULD]** Keep services stateless apart from MongoDB and Pulsar. In-memory state (e.g. Cataponte's
  worker map and counters) is a cache of runtime facts, never configuration.
- **ARCH-8 [MUST]** Configuration follows 12-factor: every environment-specific value is an env var with a
  cluster-internal default in `application.properties`. No profile-specific property files with hosts or
  credentials.

### 2.1 Configuration contract

| Env var | Service | Default (in-cluster) | Local (necromancer) |
|---|---|---|---|
| `PULSAR_SERVICE_URL` | all (admin API; namespace creation at start-up) | `http://pulsar.pulsar.svc.cluster.local:8080` | `http://192.168.86.35:31080` |
| `PULSAR_BROKER_URL` | all (binary protocol; events) | `pulsar://pulsar.pulsar.svc.cluster.local:6650` | `pulsar://192.168.86.35:31650` |
| `PULSAR_LISTENER_NAME` | all | *(empty)* | `external` |
| `SPRING_DATA_MONGODB_URI` | all | Secret `catacumbas69-apps-mongodb` (key `uri`): the operator's connection string of the user `catacumbas69-apps` (decision 84) | NodePort `32017` + `authSource=admin&directConnection=true` |
| `SPRING_DATA_MONGODB_DATABASE` | all (in the cluster: the operator's URI names `admin`) | `catacumbas69` (ConfigMap) | *(not set: the URI names the database)* |
| `CATAPONTE_URL` | Catapulsar (default of the editable URL), Cataudit and Catasonarr (audit bridge registration) | `http://cataponte.<ns>.svc.cluster.local:8082` | `http://localhost:8082` |
| `CATAUDIT_URL` | Catapulsar (default of the editable URL of the audit view), Catasonarr (its whole history, decision 213) | `http://cataudit:8084` | `http://localhost:8084` |
| `ALERTMANAGER_URL` | Catapulsar (default of the editable URL of the alerts badge, decision 154) | `http://prometheus-kube-prometheus-alertmanager.monitoring.svc:9093` | a port-forward to it |
| `GRAFANA_URL` | Catapulsar (default of the editable URL the badge and the overviews open, decision 154) | `https://grafana.microshift.catacumbas69.com` | same |
| `CATAPULSAR_REFRESH_INTERVAL_SECONDS` | Catapulsar | `10` | `10` |
| `CATAPULSAR_AUTH_ISSUER`, `CATAPULSAR_AUTH_CLIENT_ID` | Catapulsar (login through Dex, SEC-2) | `https://auth.catacumbas69.com`, `catapulsar` | *(not used: profile `no-auth`)* |
| `CATAPULSAR_AUTH_CLIENT_SECRET` | Catapulsar | Secret `catapulsar-oidc` (key `client-secret`, `dex-secret.sh`) | *(not used)* |
| `SPRING_PROFILES_ACTIVE` | Catapulsar, Catasonarr | *(not set: login on)* | `no-auth` (no login; actor = the browser's address) |
| `CATASONARR_AUTH_API_KEY` | Catasonarr (Sonarr's API v3, decision 109) | Secret `catasonarr-api-key` (key `api-key`, `catasonarr-secret.sh`): the key of the Sonarr it replaces | *(not used: profile `no-auth`)* |
| `CATASONARR_AUTH_ISSUER`, `CATASONARR_AUTH_CLIENT_ID` | Catasonarr (the page's login through Dex) | `https://auth.catacumbas69.com`, `catasonarr` | *(not used)* |
| `CATASONARR_AUTH_CLIENT_SECRET` | Catasonarr | Secret `catasonarr-oidc` (key `client-secret`, `dex-secret.sh`) | *(not used)* |
| `CATASONARR_INSTANCE_NAME`, `CATASONARR_SONARR_VERSION` | Catasonarr (`GET /api/v3/system/status`) | `Catasonarr`, `4.0.20.0` | same |
| `CATASONARR_TMDB_TOKEN` (optional) | Catasonarr (TMDB's pictures and Portuguese summary, decision 112) | Secret `catasonarr-tmdb` (key `token`, `catasonarr-secret.sh tmdb`); without it TMDB is off | *(empty: TMDB off)* |
| `CATASONARR_OUTSIDE_PULSAR_SERVICE_URL`, `CATASONARR_OUTSIDE_PULSAR_BROKER_URL`, `CATASONARR_OUTSIDE_MONGODB_HOSTS` (optional) | Catasonarr (Settings → Connections, from outside, decision 119) | `http://meloes:31080`, `pulsar://meloes:31650`, `meloes:32017` | same |
| `CATASONARR_TVMAZE_URL` (optional) | Catasonarr (series data, decision 112) | `https://api.tvmaze.com` | same (the tests point it at a fake) |
| `CATASONARR_METADATA_REFRESHINTERVAL` (optional) | Catasonarr (refresh of every series, decision 112) | `PT12H` | same |
| `CATACOMMONS_*` (optional) | all | see `CatacommonsProperties`: retries `1s,2s,4s`, retention `7d`/`2GB`, backlog quota `1GB` (must be below the retention), `consumers` topic retention `7d` | same |
| `CATAPONTE_STATUS_WRITEINTERVAL`, `CATAPONTE_STATUS_STALEAFTER` (optional) | Cataponte (status of each replica, ADR 0012) | `PT5S`, `PT30S` | same |
| `CATAPONTE_CORS_ALLOWED_ORIGINS` (optional) | Cataponte | *(empty: CORS closed)* | *(empty)* |
| `SERVER_PORT` | all (only for a second local instance) | Catapulsar `8081`, Cataponte `8082`, Cataudit `8084`, Catasonarr `8086` | e.g. `8092`, `8093` |

`CATAPONTE_URL`, `CATAUDIT_URL`, `ALERTMANAGER_URL` and `GRAFANA_URL` are defaults; each can be changed at runtime
from Catapulsar's Settings → Connections (`PUT /api/v1/settings/cataponte|cataudit|alertmanager|grafana`), which
stores them in
`catapulsar_settings`, audits the change and publishes it on the settings topic. Deleting the setting goes back
to the env var.

**Running locally.** Each app's README has the line to paste into the IntelliJ run configuration's
*Environment variables* (`KEY=value;KEY=value`, with `<user>` and `<password>` to replace). For a second
instance, copy the run configuration, add `;SERVER_PORT=…` and allow multiple instances.

**Start order (local): Cataponte → Cataudit → Catasonarr → Catapulsar**; second instances at any time after.
Every app starts alone and retries what it needs, so no order is required; this one avoids gaps and warnings:

1. **Cataponte first.** Every other app registers its `audit-<app>` bridge there at start-up. Without Cataponte
   the registration is retried after 10 s, doubling up to 5 min, so a late Cataponte delays it by minutes.
   The first time a bridge runs, its subscription starts at the latest message, so events published before
   that never reach Cataudit; afterwards the durable subscription keeps them until the bridge runs again.
2. **Cataudit second.** It consumes `catacumbas69/cataudit/audit`, where every audit bridge writes. Its
   subscription likewise starts at the latest message the first time and keeps what arrives while it is down
   afterwards; started early, the audit view also works from the first action.
3. **Catasonarr third**, whenever: it registers its own audit and pages bridges in Cataponte.
4. **Catapulsar last.** It is the UI and calls the others; started last, its health and panels are fine from the
   start instead of answering `503` until the others are up.

In the cluster there is no start order: the same retries cover it, and after the first deployment the durable
subscriptions exist.

- **CFG-1 [MUST]** Bind config with `@ConfigurationProperties` records (validated with `@Validated`), not
  scattered `@Value` fields.
- **CFG-2 [MUST NOT]** commit credentials anywhere — properties files, manifests, README, or IntelliJ run
  configurations. `.idea/` MUST be git-ignored (run configs contain the Mongo password).

---

## 3. Conventions, readability and documentation

Code is written to be **read by a human first**. Every language follows its standard, widely used
conventions, and those conventions are **enforced by tools in the build**, not by memory.

### 3.1 Principles (all languages)

- **READ-1 [MUST]** Names say what a thing is or does, in English, without abbreviations except
  well-known ones (`id`, `url`, `dto`). `bridgeWorker`, not `bw`; `isRunning()`, not `chk()`.
- **READ-2 [MUST]** One level of abstraction per function. A function either orchestrates (calls other
  well-named functions) or does detailed work — not both.
- **READ-3 [MUST]** Early returns over nested `if`s; no more than 3 levels of nesting.
- **READ-4 [MUST]** No magic numbers or strings: name them as constants or configuration
  (`SEND_TIMEOUT_SECONDS`, `bridge.reconcile.interval`).
- **READ-5 [MUST]** No dead code, commented-out code or `TODO` without an owner and a gap ID
  (`// TODO(G-7): export as Micrometer counter`).
- **READ-6 [MUST]** Comments explain **why**, not what. If a comment explains what the code does, rename
  or extract instead.
- **READ-7 [MUST]** Formatting is automatic and identical for everyone: `apps/.editorconfig` (UTF-8, LF,
  final newline, trimmed trailing whitespace; 4 spaces for Java/XML, 2 spaces for HTML/JS/CSS/YAML/JSON;
  max line length 120).
- **READ-8 [MUST]** SOLID at class/module level: single responsibility, depend on abstractions at
  boundaries (e.g. a `BridgeClient` interface in Catapulsar for calls to Cataponte), no circular
  dependencies between packages.

### 3.2 Java

Standard: **Java Language Specification naming conventions**, **Oracle/OpenJDK code conventions** for
layout, and the idioms of *Effective Java* (3rd ed.). Formatting matches IntelliJ's default Java style
(4-space indent, K&R braces, 120 columns).

- **JAVA-1 [MUST]** Naming: `UpperCamelCase` types, `lowerCamelCase` methods/fields/locals,
  `UPPER_SNAKE_CASE` constants (`static final` immutable), lowercase packages with no underscores.
  Interfaces are not prefixed (`BridgeClient`, not `IBridgeClient`); implementations are named by what
  makes them different (`HttpBridgeClient`).
- **JAVA-2 [MUST]** Braces on every `if`/`for`/`while`, even single statements. One statement per line.
  Imports explicit — no wildcard imports (`org.apache.pulsar.client.api.*` must be expanded).
- **JAVA-3 [MUST]** Member order: constants, static fields, instance fields, constructors, public methods,
  package/private methods, nested types. Overloads stay together.
- **JAVA-4 [MUST]** `Optional` only as a return type, never as a field or parameter. Return empty
  collections, never `null`. Use `Objects.requireNonNull` at public boundaries.
- **JAVA-5 [MUST]** Prefer `final` locals/fields where it helps reading; prefer immutable types
  (`record`, `List.copyOf`).
- **JAVA-6 [MUST]** Checked exceptions are wrapped in domain exceptions at layer boundaries
  (`BridgeStartException`), never leaked to controllers as `Exception`.
- **JAVA-7 [MUST]** Enforced with **Checkstyle** (Google checks adapted to 4-space indent and 120 columns,
  config in `apps/build/checkstyle.xml`) bound to `mvn verify`; build fails on violations.

### 3.3 HTML

Standard: **WHATWG HTML Living Standard**, **WCAG 2.2 level AA** for accessibility.

- **HTML-1 [MUST]** Valid, semantic markup: `<header>`, `<nav>`, `<main>`, `<section>`, `<button>` for
  actions, `<a>` only for navigation. No clickable `<div>` without `role="button"`, `tabindex="0"` and
  keyboard handling — prefer a real `<button>`.
- **HTML-2 [MUST]** Every form control has a `<label for>` (or `aria-label`); icon-only buttons have
  `aria-label`; decorative SVGs have `aria-hidden="true"`; modals use `role="dialog"` + `aria-modal`.
- **HTML-3 [MUST]** Lowercase element and attribute names, double-quoted attribute values, 2-space
  indent, one top-level section per feature with a comment banner (`<!-- ══ Bridges ══ -->`).
- **HTML-4 [MUST]** No inline `style=""` except for one-off values computed by Alpine bindings; styling
  goes in the area's CSS classes. No inline `<script>` blocks.
- **HTML-5 [MUST]** Enforced with **html-validate** (`html-validate:recommended` +
  `html-validate:a11y`, plus `input-missing-label` for HTML-2), with a small plugin
  (`apps/catapulsar/html-validate-alpine.mjs`) that tells it what Alpine adds: `:attr` is the attribute `attr`
  and `x-text` gives the element text. Void elements self-close and the doctype is lowercase, as Prettier
  writes them. `role="button"` is accepted on the picker items (decision 94).

### 3.4 JavaScript

Standard: **ECMAScript 2022**, idioms from **MDN** and the **Airbnb JavaScript Style Guide** (naming and
structure), formatted by **Prettier** defaults (2 spaces, single quotes, semicolons, trailing commas).

- **JS-1 [MUST]** `const` by default, `let` when reassigned, never `var`. Strict equality (`===`) only,
  except `x == null` / `x != null` for "null or undefined".
- **JS-2 [MUST]** `lowerCamelCase` functions/variables, `UPPER_SNAKE_CASE` module constants,
  verbs for methods (`loadBridges`, `toggleDestination`), `is/has` for booleans.
- **JS-3 [MUST]** `async`/`await` with `try/catch/finally` for every network call; no unhandled promise.
  Loading flags are reset in `finally`.
- **JS-4 [MUST]** Every method in the Alpine component has a **JSDoc** block with a one-line summary,
  `@param` and `@returns` where applicable.
- **JS-5 [MUST]** No DOM manipulation by hand (`document.querySelector`) inside the Alpine component —
  state drives the DOM.
- **JS-6 [MUST]** Enforced with **ESLint** (`eslint:recommended`, `browser` env, `Alpine` global, JS-1, and
  **eslint-plugin-jsdoc** for JS-4) and **Prettier --check**.
- **JS-7 [MUST]** A page's code is split by area, not kept in one file (decision 165): one folder per area of the
  page (`series/`, `settings/`, …) with its scripts and styles, `core/` for what all share. Classic scripts, no
  build: each only declares, `main.js` (listed last in `index.html`) starts the page; a top-level name is declared
  once across all the files, which ESLint checks. Catapulsar too (decision 167): its Alpine component is joined in
  `main.js` from each area's part (`bridgesPart()`, …), and its markup is split into pieces (`<area>/*.html`)
  that `index.html` names with `data-include`, put in place before Alpine starts.

### 3.5 CSS

Standard: **W3C CSS** specs, **stylelint-config-standard**, Prettier formatting.

- **CSS-1 [MUST]** Class names in `kebab-case`, component-scoped by prefix (`.bridge-card`,
  `.bridge-card-header`, `.topic-picker`). No IDs for styling except the three layout regions
  (`#sidebar`, `#main`, `#content`).
- **CSS-2 [MUST]** Colours, radii, spacing and fonts come from custom properties in `:root`; no new hex
  colours inline in rules.
- **CSS-3 [MUST]** One rule per line block, properties in a consistent order (layout → box → typography →
  visual → motion). No `!important`.
- **CSS-4 [MUST]** File is organised in commented sections matching the UI (`/* ── Bridges panel ── */`),
  in the same order as `index.html`. One exception: every rule for table cells (`td`, `th`) is in the
  **Table** section, in order of specificity, so that no later rule has a lower one (Stylelint
  `no-descending-specificity`).
- **CSS-5 [MUST]** Visible keyboard focus (`:focus-visible`) on every interactive element; text contrast
  ≥ 4.5:1 (WCAG AA).
- **CSS-6 [MUST]** Enforced with **Stylelint** (`stylelint-config-standard`).
- **CSS-7 [MUST]** The look stays: the blur of the bars and fixed heads (`backdrop-filter`) and the animations
  and transitions are kept, so the apps stay attractive; a speed problem is solved another way, never by taking
  them out.
- **CSS-8 [MUST]** A page's styles are split by area as its scripts are (JS-7): one file per area beside its
  scripts, `core/` for what all share, and a `main.css` that imports them in order (decision 165).

### 3.6 Documentation

- **DOC-1 [MUST]** Javadoc on every public type and every public method in `api/`, `service/` and
  `config/`: what it does, parameters, return value, exceptions, and threading/transaction notes where
  relevant. Trivial getters/setters and record components need no Javadoc beyond the record's.
- **DOC-2 [MUST]** Each package has a `package-info.java` stating its responsibility in one paragraph.
- **DOC-3 [MUST]** Each service has a `README.md` with: purpose, how to run locally (env vars from §2.1),
  how to test, API link (`/swagger-ui.html`), and operational notes.
- **DOC-4 [MUST]** Architecture decisions are recorded as **ADRs** (Michael Nygard format: Context,
  Decision, Consequences) in `apps/docs/adr/NNNN-title.md`. Existing decisions to record first:
  BFF for bridges (ARCH-2), Cataponte replicas (ARCH-5), at-least-once fan-out (ARCH-6),
  config-as-desired-state reconciliation (ARCH-4).
- **DOC-5 [SHOULD]** Diagrams as text (Mermaid or ASCII) in Markdown, so they are versioned with the code.
- **DOC-6 [MUST]** A change that adds, removes or upgrades a technology updates
  [`TECHNOLOGIES.md`](TECHNOLOGIES.md) (version and the file that pins it), and one that brings a new acronym, rule
  prefix or name into the docs adds it to [`GLOSSARY.md`](GLOSSARY.md), in the same commit.

### 3.7 Tooling

| Language | Formatter | Linter | Runs in |
|---|---|---|---|
| Java | IntelliJ default style + `.editorconfig` | Checkstyle | `mvn verify` |
| HTML | Prettier | html-validate | `npm run lint` in `apps/catapulsar` |
| JS | Prettier | ESLint | `npm run lint` in `apps/catapulsar` |
| CSS | Prettier | Stylelint | `npm run lint` in `apps/catapulsar` |

The frontend lint tools are dev-only (`apps/catapulsar/package.json`, `devDependencies`, exact versions,
`package-lock.json` committed); they never ship in the jar. Prettier uses width 120 and single quotes
(`.prettierrc.json`). `mvn verify` in Catapulsar runs `npm ci` and `npm run lint` through
`frontend-maven-plugin`, with **Node 26** downloaded into `apps/catapulsar/node/` (git-ignored, kept across
`mvn clean`), so one command checks everything, in the CI too. `npm run format` rewrites the three files
(decision 94).

---

## 4. Java / Spring code rules

**Baseline:** Java 25 (decision 194), Spring Boot 3.5 (its last release, 3.5.16; its OSS support ended in June
2026, so moving to Spring Boot 4 is a known gap), Maven, one Spring Boot app per service.

### 4.1 Structure

```
com.catacumbas69.<service>
├── <Service>Application.java
├── config/        @Configuration, @ConfigurationProperties, client beans
├── controller/    @RestController + @RestControllerAdvice (Problem Details)
├── dto/           request/response records and the mappers to/from the model
├── service/       business logic, orchestration, workers, domain exceptions
├── model/         Mongo @Document classes and value objects
└── repository/    Spring Data repositories
```

Every package has a `package-info.java` (DOC-2). Dependencies point downwards only:
`controller → dto, service → model, repository`. `service` never imports `controller` or `dto`.

- **CODE-1 [MUST]** Controllers are thin: validate input, call one service method, map to a DTO. No
  repository access from controllers.
- **CODE-2 [MUST]** API request/response types are **records in `dto/`**. Mongo documents MUST NOT be
  returned from or bound to controllers (prevents leaking internal fields and makes schema changes safe).
- **CODE-3 [MUST]** Constructor injection only (`final` fields; Lombok `@RequiredArgsConstructor` is fine).
  No field `@Autowired`.
- **CODE-4 [SHOULD]** Prefer records and immutable value objects. Lombok is allowed for `@Slf4j`,
  `@RequiredArgsConstructor`, `@Getter`/`@Setter` on documents. Avoid `@Data` on classes with identity or
  collections exposed to callers.
- **CODE-5 [MUST]** Logging through SLF4J with parameters (`log.info("x={}", x)`), never string
  concatenation, never `System.out`. Prefix-free messages — the logger name and MDC carry context.
- **CODE-6 [MUST]** No swallowed exceptions. `catch (Exception ignored) {}` is allowed only when closing
  resources during shutdown, with a comment.
- **CODE-7 [MUST]** Long-running loops (Pulsar workers) run on threads the service creates and stops
  explicitly; they MUST respond to interruption and close their Pulsar resources on every exit path.
- **CODE-8 [SHOULD]** Methods ≤ ~40 lines, classes with one reason to change. Extract when a method needs a
  comment to explain its sections.
- **CODE-9 [MUST]** Dependency versions are managed by the Spring Boot BOM or a `<properties>` entry —
  no inline versions in `<dependency>` blocks.

### 4.2 Pulsar

- **PUL-1 [MUST]** One `PulsarClient` and one `PulsarAdmin` bean per service (`destroyMethod = "close"`),
  created by the app's own configuration from `PULSAR_BROKER_URL` + optional `PULSAR_LISTENER_NAME` and
  `PULSAR_SERVICE_URL`; catacommons uses them. Never create clients per request.
- **PUL-2 [MUST]** Every service and catacommons use the **same Pulsar client version**, from the broker's
  LTS line.
- **PUL-3 [MUST]** Topics are always stored and passed as fully-qualified names
  (`persistent://tenant/namespace/topic`).
- **PUL-4 [SHOULD]** Bridge subscriptions are named `cataponte-<bridge-name>` unless the user sets one;
  never reuse an application's own subscription.
- **PUL-5 [MUST]** Producers/consumers are closed when a worker stops, including when `start()` fails
  halfway.

### 4.3 MongoDB

- **MONGO-1 [MUST]** Timestamps come from Spring Data auditing (`@CreatedDate`, `@LastModifiedDate`,
  `@EnableMongoAuditing`), not set by hand in controllers.
- **MONGO-2 [MUST]** Once there is data worth keeping, schema changes are backward compatible: read old and new
  shapes, write only the new one, and remove the old shape only after a migration has rewritten all documents.
  **Not applied today** (decision 40): with test data only, a change replaces the old shape and old data is
  dropped.
- **MONGO-3 [SHOULD]** Declare indexes in code (`@Indexed`, `@CompoundIndex`) with
  `spring.data.mongodb.auto-index-creation=true`; `cataponte_bridges.name` and `cataponte_areas.name` are unique.
- **MONGO-4 [MUST]** Local connections to the ReplicaSet use `directConnection=true` against the
  NodePort; in-cluster connections use the replica-set URI.
- **MONGO-5 [MUST]** Counters are written with `$inc` bulk upserts on a unique key, never read-modify-write:
  `cataponte_traffic_minutes` (`bridgeId`, `role`, `topic`, `minute`) and `cataponte_traffic_totals`
  (`bridgeId`, `role`, `topic`). Both are kept forever (no TTL); queries over minutes are bounded to
  7 days (PERF-5).
- **MONGO-6** *(Removed with Catametricas, decision 154: no app stores Pulsar's counters any more; their history
  is Prometheus'.)*
- **MONGO-7 [MUST]** Maps whose keys come from outside (event `before`/`after`/`details`, flattened as
  `source.topic`) are stored as lists of `{key, value}` pairs, never as map keys: MongoDB map keys cannot
  contain dots and Spring Data refuses them. The API turns them back into maps.

---

### 4.4 Events (ADR 0008)

- **EVT-1 [MUST]** Publish only through catacommons' `EventPublisher`, **after** the change is stored. It is
  asynchronous, retried (`1s, 2s, 4s`) and never fails or delays the caller; an event still not sent is
  logged at `ERROR` with its full JSON. Never publish before the change or make a request fail because
  publishing failed.
- **EVT-2 [MUST]** Event type `com.catacumbas69.<app>.<entity>.<verb>.v1`, verb in the past tense
  (`created`, `backlog-cleared`); `subject` is the thing the event is about and is also the message key, so
  events about one thing stay in order. A breaking change of `data` is a new type (`.v2`) published next to
  the old one until every consumer has moved.
- **EVT-3 [MUST]** `data` is `{actor, before, after, details}` with text values only: build it with
  `EventData.action(...)` or `EventData.change(...)`, which flatten nested values (`source.topic`) and join
  lists with commas. `actor` is the user signed in to Catapulsar through Dex (`preferred_username`, SEC-2), which
  Catapulsar names to the other apps in `X-Catacumbas69-User` (`catacommons` `Actor`); without that header (a
  direct call) or without login (profile `no-auth`) it is the client IP address (ADR 0008). Changes an app makes
  on its own have the app name.
- **EVT-4 [MUST]** The audit trail **is** the events: every audited action publishes an event and nothing
  else (no app writes an audit collection). Each app registers its `audit-<app>` system bridge at start-up
  through catacommons (`AuditBridgeRegistrar`, `PUT /api/v1/bridges/system/{name}` on Cataponte,
  idempotent, retried in the background); Cataudit stores what arrives on `catacumbas69/cataudit/audit`,
  keyed by event id (ADR 0009).
- **EVT-5 [MUST]** An app writes only to topics in its own namespace `catacumbas69/<app>`. Topics are
  declared as `TopicSpec` beans (the events topic is declared by catacommons) and created at start-up by
  `PulsarProvisioner`, never by hand; topics are non-partitioned.
- **EVT-6 [MUST]** Namespace policies are set by the app on every start: retention 7 days / 2 GB, backlog
  quota 1 GB with `producer_exception`. The quota MUST be below the retention size (Pulsar answers `412`
  otherwise); `CatacommonsProperties` refuses to start when it is not. Compacted topics get topic policies: a
  compaction threshold of 1 MB, and their own retention: infinite for the settings. Each app's `consumers` status
  topic is **non-persistent** since decision 187 (it had 7 days, decision 106). Retention removes old messages
  only; the compacted view (the latest value of each key) stays.

Event catalogue (phase 1):

| Source | Type (`com.catacumbas69.` + …) | Subject | `data` |
|---|---|---|---|
| Catapulsar | `catapulsar.topic.created\|deleted.v1` | topic | actor |
| Catapulsar | `catapulsar.subscription.created\|deleted\|backlog-cleared.v1` | topic | details: `subscription` |
| Catapulsar | `catapulsar.message.produced.v1` | topic | details: `key`, `payload`, `properties.*`… |
| Catapulsar | `catapulsar.message.peeked\|skipped.v1` | topic | details: `subscription`, `count` |
| Catapulsar | `catapulsar.setting.changed.v1` | setting key (below) | before/after: `value` |
| Catapulsar | `catapulsar.bridge.create\|update\|delete\|enable\|disable-requested.v1` | bridge id (create: id from the response, else the requested name) | details: `status` (Cataponte's HTTP status, `503` if unreachable), `request` (body) |
| Cataponte | `cataponte.bridge.created\|updated\|deleted\|enabled\|disabled.v1` | bridge id | before/after: flattened definition; actor `cataponte` for its own system bridge |

System bridges (ADR 0009): `audit-<app>` = `catacumbas69/<app>/events` → `catacumbas69/cataudit/audit`,
subscription `cataponte-audit-<app>` (`Failover`, ordered), flagged `system` and shown with a badge; otherwise
ordinary bridges. Registering again keeps an enabled state a user changed; a deleted one comes back at the
app's next start. Registration events have the app name as actor (`X-Catacumbas69-App`). Catasonarr also registers
`pages-catasonarr` = `catacumbas69/catasonarr/events` → `catacumbas69/catasonarr/pages` (decision 118).

Settings topic `catacumbas69/catapulsar/settings` (ADR 0011): key = setting key, value `{"value": "<text>"}`,
empty value (tombstone) = default. Catapulsar publishes on every change and every value (or tombstone) at
start-up, from `catapulsar_settings` (document id = key).

- **EVT-7 [MUST]** Every service reads shared settings only through catacommons' `SharedSettings` (a Pulsar
  `TableView` on the topic, opened at start-up and retried while Pulsar is down): `get(key)` or
  `listen(key, …)`. Until the topic has been read, and for a missing or invalid value, the configured default
  is used; nobody waits for the topic. An app that uses no shared setting sets
  `catacommons.settings.enabled=false` (Cataponte, Cataudit).
- **EVT-8 [MUST]** A change is applied at once by the replica that made it and reaches every other replica
  and service through the topic; settings are never read from MongoDB at request time.

| Key | Used by |
|---|---|
| `catapulsar.cataponte-url` | Catapulsar |
| `catapulsar.cataudit-url` | Catapulsar |
| `catapulsar.alertmanager-url` | Catapulsar (decision 154) |
| `catapulsar.grafana-url` | Catapulsar (decision 154) |
| `catapulsar.refresh-interval-seconds` | Catapulsar |
| `dlq.max-deliveries` | every app with consumer control, Cataponte (decision 154) |

- **EVT-9 [MUST]** Events that belong to one **flow** (a request and everything it leads to, in one app or across
  apps) carry the same `trackingid`, a random UUID, as a CloudEvents extension attribute
  (`CloudEvent.trackingid`, published with `EventPublisher.publish(..., trackingId)`; optional, `null` outside a
  flow, so the topics' schema stays compatible). The flow starts where the request is received; whatever carries
  the work on (a stored record, a background thread, a message to another app) carries the id with it. A flow
  **ends with an event that says so** (for each thing it was about, e.g. each episode). Cataudit stores it as
  `trackingId` and filters by it (`GET /api/v1/audit?trackingId=`), and Catapulsar's audit shows it as a column a
  click filters by, oldest first (decision 138).

## 5. REST contracts and errors

- **API-1 [MUST]** All endpoints live under `/api/v1/…`. Breaking changes → `/api/v2`, never silent.
- **API-2 [MUST]** Resource-oriented URLs, plural nouns: `GET/POST /api/v1/bridges`,
  `GET/PUT/DELETE /api/v1/bridges/{id}`. State changes that are not CRUD are sub-resources with POST:
  `POST /api/v1/bridges/{id}/enable`.
- **API-3 [MUST]** Status codes: `200` read/update, `201` + `Location` on create, `204` on delete,
  `400` validation, `404` missing, `409` conflict (e.g. duplicate name), `502` upstream (Pulsar/Cataponte)
  failure.
- **API-4 [MUST]** Errors are RFC 9457 **Problem Details** (`application/problem+json`) produced by one
  `@RestControllerAdvice` per service (`spring.mvc.problemdetails.enabled=true`). Field errors go in an
  `errors` extension: `[{ "field": "...", "message": "..." }]`. The frontend reads `detail`/`title`.
- **API-5 [MUST]** Input is validated with Jakarta Validation on request records (`@NotBlank`,
  `@Size`, `@Pattern` for topic names). Cross-field rules (destination ≠ source) live in a custom
  validator or the service, never only in the UI.
- **API-6 [MUST]** Each service publishes OpenAPI 3 via springdoc (`/v3/api-docs`, UI at
  `/swagger-ui.html`). The spec is the contract — update annotations with every API change.
- **API-7 [MUST]** CORS is closed by default. Only local development may enable it, for an explicit
  origin list from config — never `allowedOriginPatterns("*")`.
- **API-8 [SHOULD]** List endpoints that can grow (audit log, messages) are paginated
  (`page`, `size`, max 100).

---

## 6. Frontend (Catapulsar static UI)

Stack: plain HTML + Alpine.js 3 (from cdnjs, pinned version); `index.html` and its pieces, the scripts and the styles
split by area (JS-7, CSS-8, decision 167).

- **UI-1 [MUST]** Every `<template x-if>` / `<template x-for>` contains **exactly one element root**.
  Text-only content (`<template x-if="…">📤</template>`) breaks Alpine — wrap it in a `<span>`.
- **UI-2 [MUST]** Static assets are cache-busted: links carry `?v=<N>`, and `N` is bumped in the same
  change that edits a script, a style sheet or a piece of the page: in every line of `index.html` and of
  `main.css` (the pieces take it from `core/include.js`). The server sends `Cache-Control: no-cache`.
- **UI-3 [MUST]** All HTTP calls go through one helper (`api()`), which turns Problem Details into toast
  messages. No `fetch` scattered in templates.
- **UI-4 [MUST]** The UI language is **English** — labels, placeholders, empty states, toasts.
- **UI-5 [MUST]** Destructive actions (delete topic/subscription/bridge, skip messages, clear backlog) ask for
  confirmation and name the target.
- **UI-6 [SHOULD]** Group state and methods by feature (`bridges.*`, `backlog.*`), each in its area's part;
  keep expressions in HTML to simple reads and single calls.
- **UI-7 [MUST]** Pickers and lists have bounded height (scroll inside), consistent with `.sub-picker`
  styles; no unbounded growth of the page.
- **UI-8 [MUST]** Views are mutually exclusive: opening a topic closes the Bridges panel and vice versa.
- **UI-9 [SHOULD]** Colours, radii and fonts only from the CSS variables in `:root`.
- **UI-10 [MUST]** Auto-refresh only repeats reads: sidebar lists, Overview statistics, subscription list,
  bridge list/status/traffic. It never repeats an action with side effects or one that writes an audit
  entry (backlog peek). It refreshes in place (no spinner, no toast), skips while the browser tab is
  hidden, and lists are replaced only when they changed. The on/off switch is per browser; the interval
  is shared (settings topic, 2–300 s, audited).
- **UI-11 [MUST]** The UI works on phones. Below **768 px** (decision 95): the sidebar is a **drawer** opened by
  ☰ (it closes when a tenant, namespace or topic is chosen, on a tap outside, or with Esc); the views (Overview,
  Bridges, Alerts, Audit, Consumers) are **tabs at the bottom**; the top bar keeps ☰, the connection dot, Auto,
  ↻ and ⚙ without their text; **data tables become one card per row** (each `<td>` of a main row carries the
  `data-label` of its column; a row's detail opens inside its card); dialogs fill the screen with their buttons
  always visible; touch targets are at least **44 px** and fields use 16 px text. Every phone rule is in
  `core/phone.css`, inside `@media (width < 768px)`, so a computer's layout does not change.

---

## 7. Performance

Targets are measured on `meloes` (NUC, MicroShift) with the broker on the same node.

- **PERF-1 [MUST]** Each Cataponte bridge sustains **≥ 1,000 msg/s** (1 KiB payloads, up to 3 destinations)
  with p99 forward latency **< 100 ms**. Catapulsar read endpoints answer p95 **< 300 ms**.
- **PERF-2 [MUST]** No blocking round-trip per message in Cataponte. Sends are asynchronous
  (`sendAsync`) and pipelined; the number of unacknowledged messages per bridge is bounded by
  `maxInFlight` (default 1,000) with a semaphore, so memory stays flat under back-pressure.
- **PERF-3 [MUST]** Producers use batching (`batchingMaxPublishDelay` 1 ms, `batchingMaxMessages` 1,000)
  and `blockIfQueueFull=true`; consumers use `receiverQueueSize` 1,000 and grouped acks
  (`acknowledgmentGroupTime` 100 ms). Values are configuration, not literals.
- **PERF-4 [MUST]** Ordering is a per-bridge choice (`ordered`, default `true`):
  - **ordered** — pipelined sends through one producer per destination keep source order on success.
    On any failure the worker pauses, waits for in-flight sends, and calls
    `redeliverUnacknowledgedMessages()` so the stream is replayed **in order** (duplicates possible,
    reordering not). Requires a `Failover` or `Key_Shared` subscription — `Shared` is rejected by validation
    (and `Exclusive` always is, ARCH-5).
  - **unordered** — failures are negative-acked individually and redelivered later; any subscription type
    is allowed. Highest throughput.
- **PERF-5 [MUST]** Catapulsar never loads unbounded data into memory: peek counts are capped (≤ 100),
  lists are paginated (API-8), and the topic list for the bridge form is fetched with bounded
  concurrency.
- **PERF-6 [SHOULD]** Reuse clients: one `PulsarClient`, one `PulsarAdmin`, one HTTP client per
  downstream; never create them per request.
- **PERF-7 [SHOULD]** Hot paths avoid per-message allocations that can be hoisted (e.g. build the
  property map once per message, not once per destination), and avoid logging per message at INFO.
- **PERF-8 [MUST]** Traffic counting costs no I/O per message: workers increment in-memory atomics per
  (bridge, role, topic, minute); `TrafficRecorder` flushes them in two bulk writes every
  `cataponte.traffic.flush-interval` (5 s) and once more on shutdown. `SOURCE` counts a message when every
  destination accepted it; `DESTINATION` counts each accepted send. Redeliveries are counted again
  (at-least-once, ARCH-6).

---

## 8. Resilience

The services must keep working — or degrade visibly and recover on their own — when MongoDB, Pulsar or the
other service is slow or down.

- **RES-1 [MUST]** Both services **start** with MongoDB or Pulsar unavailable. Readiness reports the
  outage (OBS-2); nothing crashes or exits.
- **RES-2 [MUST]** Every remote call has explicit timeouts: Pulsar client (`connectionTimeout` 10 s,
  `operationTimeout` 30 s, producer `sendTimeout` 30 s), Pulsar admin (connect 5 s, read 30 s),
  Catapulsar → Cataponte HTTP (connect 2 s, read 10 s), MongoDB (`serverSelectionTimeoutMS` 5000).
- **RES-3 [MUST]** Reconnects use exponential back-off with a cap (Pulsar client `startingBackoffInterval`
  100 ms, `maxBackoffInterval` 30 s).
- **RES-4 [MUST]** Bridge isolation: each bridge runs on its own worker; an exception in one bridge MUST
  NOT stop, slow or restart another. The reconciler wraps every per-bridge action in its own
  `try/catch`.
- **RES-5 [MUST]** A bridge that fails to start is retried with **exponential back-off** (1 s → 60 s cap),
  not on every reconcile tick. Its status shows `FAILED`, the last error and the next retry time.
- **RES-6 [MUST]** If MongoDB cannot be read, the reconciler **keeps the current workers running** and
  retries on the next tick. Desired state is only acted on when it was read successfully.
- **RES-7 [MUST]** Graceful shutdown: stop receiving, wait for in-flight sends (bounded by the shutdown
  grace period), ack what was delivered, flush and close producers, then close the consumer.
  Un-acked messages are redelivered after restart (at-least-once, ARCH-6).
- **RES-8 [MUST]** Negative acks use a redelivery delay (`negativeAckRedeliveryDelay` 1 s) so a broken
  destination does not cause a hot retry loop.
- **RES-9 [MUST]** Concurrent edits are detected: `cataponte_bridges` documents carry `@Version`; a stale update
  returns `409 Conflict`.
- **RES-10 [MUST]** Write endpoints are idempotent where HTTP says so (`PUT`, `DELETE`,
  `POST …/enable|disable`). Deleting a missing bridge returns `404`, never `500`.
- **RES-11 [MUST]** Audit writes are best-effort and never fail the user's action: an audit failure is
  logged (with the full entry in Cataponte) and the operation result is returned.
- **RES-13 [MUST]** No message loops between bridges (ADR 0005): a create, update or enable that would
  close a cycle among enabled bridges is rejected with `400`; the reconciler never runs a bridge on a
  cycle (state `BLOCKED`), even when the documents were written to MongoDB directly.
- **RES-14 [MUST]** Traffic counts that cannot be written to MongoDB stay in memory and are retried on the
  next flush; a write failure never affects relaying.
- **RES-15 [MUST]** A consumed message is always acknowledged or negatively acknowledged, whatever fails while
  handling it; an unexpected error is logged at `ERROR` with the exception and the message is delivered again.
- **RES-12 [MUST]** The UI degrades per feature: if Cataponte is down, the Bridges panel shows the error
  and the rest of Catapulsar keeps working; every request shows a clear toast on failure.

---

## 9. Testing

Pyramid: many unit tests, focused slice tests, few end-to-end tests.

- **TEST-1 [MUST]** Unit tests (JUnit 5, AssertJ, Mockito) for all service logic, with no network, no
  Docker and no Spring context — they run in seconds. Mandatory targets:
  - Cataponte: `BridgeManager` reconcile decisions (start / stop / restart on `updatedAt` change / keep
    running when Mongo fails / back-off after start failure); `BridgeWorker` fan-out to every
    destination, ack only after all destinations succeed, ordered-mode replay vs unordered nack,
    `maxInFlight` bound; bridge validation (destinations, source ≠ destination, ordered ⇒ not `Shared`,
    no `Exclusive`).
  - Catapulsar: audit is best-effort (RES-11), BFF error mapping (Cataponte down → `502`), input
    validation of topic names and peek counts.
- **TEST-1b [MUST]** Pulsar and Mongo types are mocked at the service boundary (`PulsarClient`,
  `Consumer`, `Producer`, repositories); tests assert behaviour (what was sent, acked, nacked,
  started), not implementation details.
- **TEST-2 [MUST]** Slice tests for every controller (`@WebMvcTest`): status codes, Problem Details shape,
  validation messages.
- **TEST-3 [MUST]** Integration tests with **Testcontainers** for MongoDB and Pulsar
  (`org.testcontainers:mongodb`, `org.testcontainers:pulsar`): at least one test that creates a bridge
  and observes a message arriving on every destination. Containers are wired with
  `@DynamicPropertySource` / `@ServiceConnection`. They are classes named `*IT`, run by failsafe in
  `mvn verify`, against `CatacumbasContainers` from catacommons' test-jar (decision 91). Locally they need a
  container engine: with Podman, see catacommons' README.
- **TEST-4 [SHOULD]** A Playwright smoke test for the UI with the API mocked: load page, open a topic,
  open Bridges, create a bridge, go back to a topic, and fail on any console error. It is Catapulsar's
  `CatapulsarUiIT` (decision 93), run by failsafe in `mvn verify`; its fixtures are in
  `src/test/resources/ui-smoke/`; it runs once on a computer-sized screen and once on a phone (UI-11). Elements
  it uses carry a `data-testid` (kebab-case, by zone: `tree-topic`,
  `bridge-form-save`…): keep them when the markup changes.
- **TEST-5 [MUST]** `mvn verify` passes before a change is considered done. The developer runs it on
  `necromancer`, and GitHub Actions runs it again on every push to `main` and every pull request that changes
  `apps/` (workflow `apps`, decision 88). Tests MUST NOT depend on the NUC or any shared environment.
- **TEST-6 [SHOULD]** Test names describe behaviour: `reconcile_restartsWorker_whenUpdatedAtChanges()`.

---

## 10. Observability

- **OBS-1 [MUST]** Both services include Actuator with `health`, `info`, `prometheus` exposed;
  liveness and readiness groups enabled (`management.endpoint.health.probes.enabled=true`).
- **OBS-2 [MUST]** Readiness includes MongoDB and a Pulsar health indicator (client connected / admin
  reachable). Liveness does **not** include external dependencies.
- **OBS-3 [MUST]** Logs are JSON on stdout in the cluster (structured logging, ECS format) and
  human-readable locally. In the cluster `SPRING_MAIN_BANNER_MODE=console` keeps Spring's banner, as plain lines
  before the JSON (decision 108). Alloy ships them to Loki (decision 104); Kubernetes labels `app`, `namespace` come from
  Alloy, not from the app, and so do the label `level` and the structured metadata `trace_id` and `span_id`, read
  from the JSON.
- **OBS-9 [MUST]** A failure the code handles (retried or ignored) is logged once, in one line, by our code.
  Library loggers that repeat it at WARN with a stack trace are lowered to ERROR in `application.properties`
  (Pulsar client: `BinaryProtoLookupService`, `PulsarClientImpl`, admin `BaseResource`).
- **OBS-4 [MUST]** Cataponte puts `bridgeId` and `bridgeName` in the MDC inside worker threads.
- **OBS-5 [MUST]** Cataponte exposes Micrometer metrics per bridge, tagged `bridge`:
  `cataponte_messages_forwarded_total`, `cataponte_forward_errors_total`, `cataponte_bridges_running`.
  The `/api/v1/bridges/status` counters read from the same meters.
- **OBS-6 [MUST]** Every configuration change is audited by its owner as an event (§4.4) and lands in
  Cataudit (ADR 0009), whichever client made it: Catapulsar records topic, subscription, backlog, produce,
  peek and settings changes (settings with `before`/`after`) and every bridge request it forwards; Cataponte
  records every bridge change with the definition `before` and `after`. A new configurable thing is not done
  until its changes are audited.
- **OBS-7 [MUST]** Cataponte stores per-topic message and byte counts per bridge: all-time totals and
  per-minute history, served at `GET /api/v1/bridges/traffic`, `/{id}/traffic` and
  `/{id}/traffic/minutes?from&to`.
- **OBS-10 [MUST]** Everything Catapulsar shows (the view of one topic, and the cluster, tenant and namespace
  overviews) is the **current state**, read directly from Pulsar's admin API on every refresh (decision 154). The
  history is Prometheus', seen in Grafana's Pulsar dashboards, which each overview row and each topic link to.
- **OBS-8 [MUST]** The overviews (`GET /api/v1/overview`, `/{tenant}` and `/{tenant}/{namespace}`) sum every
  topic's statistics of the scope, partitions into their topic, Pulsar's own topics (`__…`) left out, at most 8
  calls in flight; a topic or namespace that cannot be read is named in `unread` (decision 154). The alerts are
  Prometheus' rules (`microshift/apps/monitoring/catacumbas69-alerts.yaml`), held by Alertmanager and seen in
  Grafana; Catapulsar's badge counts those of severity critical or warning (`GET /api/v1/alerts/summary`).
- **OBS-11 [MUST]** In the cluster every app runs the **OpenTelemetry Java agent** (decision 104): no tracing code
  or dependency in the apps. The agent traces HTTP, MongoDB and Pulsar (a message carries its trace from one app
  to the next), sends traces only (`OTEL_METRICS_EXPORTER` and `OTEL_LOGS_EXPORTER` are `none`: metrics stay on
  `/actuator/prometheus`, logs on stdout) to Alloy, and puts `trace_id` and `span_id` in the MDC, which the ECS
  log lines carry. `OTEL_SERVICE_NAME` is the app's name, the same as the Loki label `app`. Only the
  instrumentations the apps use are on (decision 105): a new library to trace needs its
  `OTEL_INSTRUMENTATION_<NAME>_ENABLED` in every Deployment. Locally and in the tests there is no agent.

---

## 11. Security

- **SEC-1 [MUST]** Secrets (Mongo user/password, any tokens) come from Kubernetes Secrets mounted as env
  vars. Locally they live only in the IntelliJ run configuration, which is git-ignored.
- **SEC-2 [MUST]** Catapulsar needs a login: every page and API call goes through **Dex**
  (`https://auth.catacumbas69.com`, OpenID Connect) — the UI can delete topics and skip backlog. Only the health
  probes, the Prometheus scrape and the API docs are open. The API answers `401` without a session (the page then
  reloads through Dex), every change needs the CSRF token (cookie `XSRF-TOKEN`, header `X-XSRF-TOKEN`) and
  signing out ends Dex's session too. The profile `no-auth` turns the login off, for IntelliJ and the tests only.
  The other apps keep their Routes without login (home network only), so the `X-Catacumbas69-User` they receive
  is trusted as it comes (decisions 98, 100).
- **SEC-8 [MUST]** Every Route on meloes is HTTPS (`termination: edge`, HTTP redirected; the registry also
  accepts HTTP) with the router's wildcard certificate, issued by our own CA through cert-manager. Pods that call
  an HTTPS address trust the CA from the ConfigMap `catacumbas69-ca` that trust-manager writes (decision 97).
- **SEC-3 [MUST]** Mongo users have least privilege: `readWrite` on `catacumbas69` only.
- **SEC-4 [MUST]** Validate and bound all user input (topic names, counts, payload sizes); never build
  Pulsar admin paths from unvalidated strings. Names start with a letter, a digit or `_` (Pulsar's own names,
  `__compaction`, `__change_events`), then letters, digits, `. _ = : -`.
- **SEC-7 [MUST]** Pulsar's own subscriptions (names starting with `__`) are read-only in Catapulsar: they can be
  listed and peeked, but creating, deleting, skipping or clearing them is refused with `400` and the UI hides
  those actions. Skipping `__compaction` would break topic compaction.
- **SEC-5 [MUST]** Containers run as non-root with a read-only root filesystem where possible
  (MicroShift `restricted-v2` SCC compatible: no fixed UID).

- **SEC-6 [MUST]** Settings that make the server call a URL (the Cataponte URL) accept only absolute
  `http`/`https` URLs without credentials, query or fragment, and every change is audited. Anyone who can
  open Catapulsar could point it at another host, which is one more reason for SEC-2's login.
---

## 12. Build and deploy

- **OPS-1 [MUST]** Multi-stage Dockerfile per service: Maven build stage → JRE 21 runtime stage, layered
  jar (`java -Djarmode=tools`), non-root, `EXPOSE` the service port; the JVM options come from
  `JAVA_TOOL_OPTIONS` in the Deployment, never from the `ENTRYPOINT` (decision 89). The build context is `apps/`
  (`docker build -f <app>/Dockerfile .`): the build stage runs `mvn -pl <app> -am package` so catacommons is compiled with the app, with the Maven repository
  in a BuildKit cache mount; `apps/.dockerignore` sends only the reactor. The build stage runs on the build
  machine's platform (`FROM --platform=$BUILDPLATFORM`) and only the runtime stage is the target platform, so an
  ARM Mac builds `linux/amd64` images for meloes without emulating Maven. Images for the cluster are built with
  Podman by `apps/build/push.sh <app|all>` (decision 81).
- **OPS-6 [MUST]** `apps/pom.xml` is an aggregator only: it lists `catacommons` and every app. Each module
  keeps `spring-boot-starter-parent` as its parent and its own version; apps depend on
  `catacommons` through a `catacommons.version` property. `mvn clean install` at `apps/` builds and checks
  everything.
- **OPS-2 [MUST]** Image tags are immutable (`<version>-<git-sha>`); `latest` is never deployed. Images go to
  the registry in MicroShift (`registry.catacumbas69.com`, decision 82). `apps/build/push.sh` refuses to build with
  uncommitted changes under `apps/` (`FORCE=1` builds a `-dirty-<date-time>` tag, for tests only) and writes the
  pushed tag into the app's `kustomization.yaml` (decision 83). `apps/build/prune-registry.sh` keeps the newest
  `KEEP` tags of each image (default 5) and every tag in use, and deletes the rest (decision 155).
- **OPS-3 [MUST]** Kubernetes manifests live in this repository under `microshift/` and are synced by ArgoCD
  (one Application per app, Sync by hand). All apps share the namespace `catacumbas69-apps`, one folder per app
  (`microshift/apps/catacumbas69-apps/<app>/`: ConfigMap, Deployment, Service, Route, kustomization). Each
  Deployment sets resource requests/limits, startup/liveness/readiness probes on Actuator, and config via
  ConfigMap + Secret; the MongoDB URI is the only secret and is never in git (decisions 84–87). Runbook:
  `microshift/apps/catacumbas69-apps/README.md`.
- **OPS-4 [MUST]** Cataponte may run several replicas with a rolling update (ARCH-5); during the update old
  and new pods run side by side, which Pulsar handles like any other replicas. Cataudit may run several
  replicas: its `Shared` subscription splits the audit topic between them and inserts are keyed by event id
  (ADR 0012).
- **OPS-5 [SHOULD]** Graceful shutdown (`server.shutdown=graceful`) so workers stop and ack in-flight
  messages before the pod dies; `terminationGracePeriodSeconds` ≥ 30.

---

## 13. Workflow and definition of done

- **GIT-1 [MUST]** Conventional commits: `feat(cataponte): …`, `fix(catapulsar): …`, `docs: …`. One logical
  change per commit; cite rule IDs when a commit exists to satisfy one.
- **GIT-2 [MUST]** No commits with secrets, `target/`, or `.idea/`.

**Definition of done** — a change is done only when:

1. `mvn verify` passes for every touched service, including Checkstyle and the frontend linters
   (TEST-5, JAVA-7, HTML-5, JS-6, CSS-6).
2. New/changed endpoints are in OpenAPI and return Problem Details on error (API-4, API-6).
3. UI changes bumped the asset version and produce no console errors (UI-2, TEST-4).
4. Config changes are reflected in §2.1 and in the manifests.
5. Public Java types/methods and every JS method touched are documented (DOC-1, JS-4); an ADR exists
   for any new architectural decision (DOC-4).
6. This file is updated if a rule changed, and [Known gaps](#14-known-gaps) is updated if one was closed
   or opened.

---

## 14. Known gaps

The code does not yet follow every rule. Agents fixing a gap remove it here in the same change.

| ID | Service | Gap | Rule |
|---|---|---|---|

*(none open)*

Closed on 2026-10-30:

- **Cataponte** (`mvn verify` green, 46 tests, 0 Checkstyle violations): Boot 3.5, Pulsar client 4.0.3,
  `@ConfigurationProperties`, auditing, indexes, `/api/v1`, DTOs, validation, Problem Details, OpenAPI,
  Actuator probes, Micrometer meters, MDC, async fan-out with ordering modes, start back-off, `@Version`,
  explicit timeouts, Javadoc, `package-info.java`, README, Dockerfile, CORS closed.
- **Catapulsar** (`mvn verify` green, 31 tests, 0 Checkstyle violations): Boot 3.5, `@ConfigurationProperties`, explicit timeouts, `/api/v1`, DTOs, validation with
  `@PulsarName`, Problem Details (Pulsar 4xx kept, 5xx → 502, Cataponte down → 503), OpenAPI, bridge BFF with
  audit, asynchronous best-effort audit, audit indexes, producer cache, skip endpoint (was missing),
  `binary` flag fix, health indicators, Prometheus, Javadoc, `package-info.java`, Checkstyle, README,
  Dockerfile fix, English UI strings.
- **Shared**: ADRs 0001–0004, `.editorconfig`, `build/checkstyle.xml`.
- **Later the same day** (`mvn verify` green on 2026-10-31: Cataponte 77 tests, Catapulsar 50 tests, 0 Checkstyle
  violations): per-topic traffic counts in MongoDB (OBS-7, PERF-8,
  MONGO-5), loop blocking (RES-13, ADR 0005), audit of every configuration change by its owner (OBS-6,
  ADR 0006), runtime-editable Cataponte URL, clear backlog per subscription in Overview.
- **2026-12-02, more memory for Catasonarr** (decision 148): 512 Mi / 1 Gi, heap ~512 Mi.
- **2026-12-02, a series' names and the rename** (decisions 146 and 147): original, pt-PT, English or TVmaze's name,
  kept on each series; a rename of its folder and files only when asked, with a preview.
- **2026-12-04, the Wanted from what is stored, and the settings in sub-tabs** (decisions 149 and 150): each episode
  keeps its file's id and each file its grade, so Missing and Cutoff unmet are indexed queries paged by MongoDB;
  General, Download clients, Profiles and Media management in sub-tabs, with a quality profile editor.
- **2026-12-09, only the future episodes** (decision 163): the Add's monitor options applied to series already there
  (*Monitor…*, *Monitoring…* for many), kept on the series; the Series page filters by them.
- **2026-12-09, search and actions apart** (decision 164): the Series page's and Wanted's toolbars on two rows, the
  search on one and the actions on the other.
- **2026-12-09, the page's code by area** (decision 165): Catasonarr's `catasonarr.js` (9 683 lines) and
  `catasonarr.css` (3 140) split into 46 scripts and 16 style sheets, one folder per area; nothing else changed.
- **2026-12-09, the user at the right again** (decision 166): with nothing running in the background, the user and
  *Sign out* had moved to the left of the top bar.
- **2026-12-09, Catapulsar's page by area** (decision 167): `catapulsar.js`, `catapulsar.css` and `index.html`
  split by area as Catasonarr's; the markup's pieces put in place before Alpine starts.
- **2026-12-10, the audit dashboard's flows** (decision 168): a trackingId opens its flow in a new tab; the App
  filter lists only the apps with events in the period.
- **2026-12-11, the backup of meloes** (decision 170): every day at 04:00 and by hand, MongoDB, the Secrets, the
  settings' volumes, Catasonarr and the host's files to the NAS; Catapulsar's Backups view; how to make meloes again.
- **2026-12-11, Catasonarr's backups** (decision 171): System → Backups; loading merges by `updatedAt` (what changed
  after the backup stays) or forces; a backup before every load; downloads with the secrets.
- **2026-12-11, how far a backup is** (decision 172): a percentage and what it does now, for the backup of meloes
  (its row in Catapulsar, and a dialog after Backup now) and Catasonarr's (System → Backups, a dialog, the tasks'
  badge); Refresh in System → Backups.
- **2026-12-11, the Series page's order** (decision 173): by title, year, genre (in sections), added, newest episode,
  next episode, size, episodes missing or rating, ↑/↓, kept in the browser.
- **2026-12-11, how far a load is** (decision 174): loading a Catasonarr backup says its phase, what it loads and each
  collection's counts so far, in the Load dialog, System → Backups and the tasks' badge; a file's sending first.
- **2026-12-11, the folders' formats** (decision 175): Media management → Folders, *Title* or *Title (Year)* (and
  more), how they look with series of the library, and the rename of only the folders that change.
- **2026-12-11, Fix match** (decision 176): a folder's series chosen from TVmaze, swapping with the series that had it
  or replacing it, files linked again in place; suspects marked and listed; System → Health.
- **2026-12-11, files after a change** (decision 177): a new type, season folders or Fix match asks to move the files
  to their season folders and to rename them; original names kept and shown.
- **2026-12-11, the Series filters on one row** (decision 178): the five filters in a *Filters ▾* panel with how many
  are on; those on shown as removable chips; Order stays in the row.
- **2026-12-11, no tooltip on the series' cards** (decision 179): the card shows its title and the rest already;
  the ⚠ keeps its tooltip.
- **2026-12-28, `push.sh` keeps only the 2 newest images of each app on the Mac** (decision 234).
- **2026-12-28, Pulsar 5, the registry 3, and limits for Renovate** (decision 233).
- **2026-12-28, and a click on one of them, its episodes** (decision 232).
- **2026-12-28, a click on a person lists the series they watched** (decision 231).
- **2026-12-28, the last point of a line says its value** (decision 230).
- **2026-12-28, the year under the charts** (decision 229).
- **2026-12-28, the histories' filters in one button, on one row** (decision 228).
- **2026-12-28, one connection check an hour, not hundreds** (decision 227): 415,000 of the 468,000 events lost while
  Pulsar was stopped were these.
- **2026-12-28, the events back in the audit, and the alerts by email** (decision 226).
- **2026-12-28, Pulsar's volume was full** (decision 225): from 10 to 50 GB, and two alerts that would have told.
- **2026-12-27, System → History has *Refresh*** (decision 224).
- **2026-12-27, what Recyclarr changed** (decision 223): its changes are told as Recyclarr's, with a choice of their own
  in Activity → History → Everything.
- **2026-12-27, who chooses when an app is updated** (decision 222): Renovate on meloes lists the new versions of the
  charts and images in `microshift/`, and every one of these is now exact.
- **2026-12-27, what was watched in a month** (decision 221): in Statistics → Watched, a click on a column lists the
  episodes watched then. On a phone, *Unwatched* fits the screen, each series on its line and the figures under it, and
  so do the heads of every page with tabs.
- **2026-12-27, when a file arrived** (decision 220): a file found on the disk has the date it has there, not the day a
  rescan found it; those already in the library are corrected once.
- **2026-12-27, Recyclarr's web UI** (decision 219): `https://recyclarr.catacumbas69.com`, only through Dex; Recyclarr
  pinned at 9.3.0.
- **2026-12-27, a summary of the history** (decision 218): History → *Everything* → *Summary* counts the changes by kind
  and by day, with the list's filters, and says how many episodes were watched in the same days.
- **2026-12-27, Statistics** (decision 217): a menu with the space the series take, what is watched and what is not,
  from Tautulli, and the downloads; there only once Tautulli accepted its key (Settings → Tautulli).
- **2026-12-22, far pages as quick as the first** (decision 216): History → *Everything* reads each page from the last
  change shown instead of passing over the ones before, and counts them all only with the first page; Cataudit's
  search takes `olderThan`, `newerThan` and `count`, and has an index for an app's pages.
- **2026-12-22, pages that do not shift** (decision 215): in History → *Everything*, the pages after the first stay as
  of the moment the first was read; Refresh or the first page bring what happened since.
- **2026-12-22, a Refresh in the History** (decision 214): both of its lists can be read again by hand.
- **2026-12-22, everything that happened** (decision 213): Activity → History → *Everything* lists all that Catasonarr
  did, from Cataudit, with filters, each change's details and what came with it; a notice's *See…* opens it on the
  changes told, a series' *All changes* on that series. Cataudit's search takes kinds, text, a series and who.
- **2026-12-22, a general format that would misread other series** (decision 212): one with `{season}` and
  `{absolute}` is warned about, and the form's example for a general format is now one by date.
- **2026-12-22, a click closes a notice** (decision 211): the message at the bottom right goes away when clicked, also
  over an open dialog; its *Notify* switch still only sets the switch.
- **2026-12-22, file name formats** (decision 209): Hugo's formats written with tags
  (`{series} - {season}x{absolute} - {title}`), general (Settings → Media → File name formats) or a series' (Edit… →
  File name formats…), tried before Sonarr's 98 built-in ones, which are listed with an example each and can be
  turned off per series; a test of a name, and a preview on a series' files no episode has. Used for the files on disk, the downloads and the releases.
- **2026-12-22, Compare numbering… in one window** (decision 210): the window itself no longer scrolls; the episodes
  scroll inside it, the files below them, and its buttons stay in sight.
- **2026-12-22, the Activity badge at once** (decision 208): the number beside Activity counts Needs attention and
  Stalled, and is read again as soon as a download is removed, fails, completes or is imported, not only every 30 s.
- **2026-12-22, what stays while a list scrolls** (decision 207): Interactive search keeps the indexers' line, the
  filter and the headings at the top; Import files…, Compare numbering… and Import anyway keep their headings.
- **2026-12-21, Import files…** (decision 206): a series' files not recognised, imported by hand with their episode
  where they are (renamed if ticked), or ignored as no episodes.
- **2026-12-21, names Catasonarr did not read** (decision 205): `Season #1/Allo Allo - 101 - Title.avi` and titles in
  names are read; IMDb's episodes paired by title, then day, then order; files not recognised are not "another
  series' folder".
- **2026-12-21, one Refresh, ▾ Only rescan** (decision 204): Refresh (the series again, then its folder) and Rescan
  (the folder only) side by side read as the same; now one button, Refresh, with ▾ for Only rescan the folder.
- **2026-12-21, Compare numbering** (decision 203): a series' episodes as numbered now beside IMDb's numbering (or
  TVmaze's, numbered as IMDb), with their files and whether their names fit, before changing anything.
- **2026-12-21, Series → Library check** (decision 202): System → Health moves into Series as a tab, *Library
  check (n)*, with a line above the Series list when a series may be in another's folder.
- **2026-12-21, smaller buttons, Notify switch, Queue without the troubled** (decision 201): buttons and fields 30 px
  everywhere; a notice's *Don't show again* became a small *Notify* switch; the Queue page leaves out what Needs
  attention or Stalled show.
- **2026-12-21, IMDb as the second source** (decision 200): IMDb's daily files and OMDb (with a key) join TVmaze;
  IMDb wins where it says something, the numbering stays TVmaze's (or IMDb's, per series); ratings on the page,
  order and filter by rating; TheTVDB left out (its API asks for a paid subscription).
- **2026-12-21, which notices are shown** (decision 198): Settings → General → Notices, each kind of change by who
  made it (people, API keys, the app), kept in MongoDB; *Don't show again* on a notice; Seerr's commands every
  minute hidden from the start.
- **2026-12-21, Search for missing on the calendar** (decision 199): as Sonarr's, for the episodes shown that aired
  and are missing; asks first with how many.
- **2026-12-21, Activity → Needs attention and Stalled** (decision 197): the downloads that are not fine, each
  with why and which files; the stalled torrents with their files, seeds, peers and trackers, *Force resume* or
  *Replace…*; their number beside Activity; the alerts after 12 hours.
- **2026-12-17, imports with a bar, in a safe order, never blocking** (decision 196): copies between the NAS's
  volumes in chunks on a thread of their own, the percentage in the queue's row, the old file to the bin only once
  the new one is whole; the queue's toolbar on one line, its buttons icons.
- **2026-12-17, compact object headers** (decision 195): `-XX:+UseCompactObjectHeaders` in the four apps'
  `JAVA_TOOL_OPTIONS`, once they run Java 25; heap compared before and after in Grafana.
- **2026-12-17, Java 25** (decision 194): every app on Java 25 and Spring Boot 3.5.16; a virtual thread blocked
  inside `synchronized` no longer keeps its carrier thread.
- **2026-12-17, a setting changed at start-up no longer lost**: Catapulsar publishes every setting at start;
  while the namespace is still being created those sends wait for their retry, and a retry could arrive after a
  value changed since and overwrite it (`CatapulsarApiIT` failed: `dlq.max-deliveries` 7, then the start-up
  tombstone). The settings sender now drops a value once a newer value of the same key was sent, also among
  the values waiting for the producer (`superseded` in `catacommons_messages_total`); the retries have a thread of
  their own (`catacommons-retries`), no longer behind provisioning; and the start-up publication leaves out a
  setting changed while it read MongoDB (the change and the start-up values are sent one at a time).
- **2026-12-17, Import anyway and the queue's series** (decision 193): **Import…** on a blocked download imports
  the files ticked whatever they were rejected for, with their episode chosen when needed; the queue filters by
  series (a list, a click on a name, *Only these series*), ↗ opens the series.
- **2026-12-17, Catapulsar restarted with the Consumers panel open** (fix to decision 188): it waited 1.5 s for the
  report's answers inside a `synchronized` method; on virtual threads (Java 21) that keeps the carrier thread, and
  with one CPU there is one, so every request stopped, the liveness probe's too. Now the lock only decides whether to
  ask, and the wait is outside it. On shutdown the tombstones are written all at once (3 s in all, no longer 3 s
  each).
- **2026-12-17, each replica's connections** (decision 191): a Connections tab, every app checks MongoDB, Pulsar
  and the services outside at start, hourly and when asked; `connection.lost|restored`, alert after 15 min; one
  `commands` topic per app.
- **2026-12-17, a topic's full name, to copy** (decision 190): in the topic view, the breadcrumb and the
  namespace's list.
- **2026-12-17, what each topic is** (decision 189): Catapulsar lists non-persistent topics and partitioned
  topics with their partitions, with P / NP, partitions, compaction, retention and TTL; topics are created
  persistent or not, with partitions; Grafana's topics table has a *Tipo* column.
- **2026-12-17, no more consumer status every 10 s** (decision 188): on change, at start, every hour and when
  Catapulsar asks (`report`); a replica that does not answer is not shown.
- **2026-12-17, the consumers' state** (decision 187): non-persistent `consumers` topics (the persistent ones are
  deleted once, by hand), gone replicas cleared, Catapulsar reads under its name, connections checked at start and every hour.
- **2026-12-16, the queue's filter** (decision 186): free text over every column, until another page is opened;
  the batch acts on the items shown.
- **2026-12-16, a Grafana dashboard with the detail of Pulsar** (decision 185): "Pulsar · detalhe" in the folder
  Pulsar; the broker publishes per producer and per consumer metrics.
- **2026-12-14, grabbing a release of an unknown series from a client** (decision 184): as Sonarr, by the
  `episodeId` or `seriesId` sent, else by what was searched; its episodes from its name, else those searched.
- **2026-12-13, choosing what a release is before grabbing it** (decision 183): a release the interactive search
  could not tie to episodes opens a choice (the season and episodes of the series searched, quality, languages,
  download client) instead of an error; the rules are asked again and a rejection is confirmed.
- **2026-12-12, catarr stays a library for now** (decision 182): catarr as a service of its own, answering both
  apps, was weighed; it stays a library until Catasonarr and Cataradarr are stable, then is looked at again.
- **2026-12-12, the interactive search's filter and search** (decision 181): a filter over every column; the search
  can be changed (free text, as written) and run again, a series' title picked, and saved for its searches (first,
  only to search); forgotten from the search or from Edit.
- **2026-12-12, catarr: what Catasonarr and Cataradarr share** (decision 180): a new library, `apps/catarr`, with
  the parts of Catasonarr that are not series (part A); Catasonarr unchanged outside.
- **2026-12-08, the subscriptions left behind** (decision 162): Catapulsar's Consumers panel lists the durable
  subscriptions with no consumer for 7 days, to delete by hand, and deletes every hour those matching a pattern; all
  audited. meloes' `/boot` and ArgoCD's unused Dex cleaned.
- **2026-12-08, upgrades only where asked** (decision 161): a series upgrades its files by itself only when *Upgrade
  automatically* is on (off by default); a search someone asks for may always; the series' searches ask.
- **2026-12-08, files put there by someone else** (decision 160): *Rescan all*; a file a rescan finds is in the
  history (*File found on disk*), the audit (with its torrent's flow when known) and an alert for an hour.
- **2026-12-08, the audit in Grafana** (decision 159): the dashboard *catacumbas69 · Audit* reads Cataudit's
  collection through a community MongoDB plugin, as a user that may only read it; `MongoDBNoMajority` no longer
  fires for the arbiters' empty StatefulSet.
- **2026-12-08, Wanted by series, and the pages' subscriptions that go with their pod** (decision 158): a series
  box in Wanted; *By task* as the Dashboard's own sub-tab; Catapulsar's icon in Safari; the pages' subscription
  non-durable, so a pod that goes leaves none behind.
- **2026-12-08, Catasonarr in Grafana, and no torrent left behind** (decision 157): Catasonarr's own metrics, five
  alerts (client down, no indexer, import blocked, task failing, torrent stalled) and a dashboard; *Replace…* for a
  stalled download; deleting files, a season's or a series asks to remove their torrents from the clients.
- **2026-12-08, the queue in batches, and the torrents' own events** (decision 156): the queue's items are ticked
  and grabbed or removed together; each torrent is told as `torrent.added`, `torrent.completed` and
  `torrent.removed` with its files, indexer and release, and each held-back release as `pendingrelease.added` and
  `pendingrelease.removed`, all in their flows.
- **2026-12-06, the registry pruned** (decision 155): `apps/build/prune-registry.sh` keeps the newest 5 tags of
  each image and those in use, deletes the rest, garbage-collects and restarts the registry.
- **2026-12-06, kill overkill apps** (decision 154): Catametricas and Catavigia removed. The overviews show the state
  now, read from Pulsar, with links to Grafana's Pulsar dashboards; the alerts are Prometheus' rules, held by
  Alertmanager, seen in Grafana, counted by Catapulsar's 🔔; the dead-letter rules move here from ADR 0015.
- **2026-12-06, what runs in the background** (decision 153): a badge in the top bar while something runs or waits,
  with a panel of it; **System → Tasks** with Now, Scheduled (Run now, on/off), a history of 7 days and a dashboard;
  every run kept and told as an event; Recyclarr's next sync read from its API.
- **2026-12-05, custom formats, scores and the default profile** (decision 151): Catasonarr edits its custom formats
  itself (Sonarr's import is only the start); each series shows its files' scores and qualities; a ★ default
  quality profile; an audit of what Sonarr does and Catasonarr does not yet, for Hugo to prioritize.
- **2026-12-05, the series profile, recyclarr.yml and catasonarr.yml** (decision 152): "Séries 1080p" (WEB and
  Bluray 1080p as the cutoff, HDTV-1080p and 720p after 24 hours, 45 MB/min, 2 GB an episode up to 45 minutes) kept
  in the repository as Recyclarr's YAML plus Catasonarr's own; Recyclarr 9 syncs it every Sunday through
  `/recyclarr`; quality sizes editable; custom formats matched with the TRaSH Guides; the page shows the files to
  commit after each change.
- **2026-12-02, Wanted** (decision 145): Missing and Cutoff unmet, as Sonarr's, in the API and on the page.
- **2026-12-01, the history sorts at once** (decision 144): up to 2000 records it is read once and sorted in the
  browser; the quality column sorts again.
- **2026-12-01, each episode's Info** (decision 143): its file's full path, size, quality, video, audio, subtitles
  and its history, in a dialog.
- **2026-12-01, a faster activity, and the indexers' tabs** (decision 142): custom formats kept, lighter history
  pages, indexes to sort; Settings → Indexers with Jackett and RSS in their own tabs and a fixed head.
- **2026-12-01, Search missing** (decision 141): a series' page searches only what is missing, of the series or of
  one season, never an upgrade.
- **2026-12-01, the indexers in quarantine** (decision 140): Settings → Indexers in tabs OK, Quarantine and Untested,
  with counts, *Test* on each indexer in quarantine and *Test quarantined*.
- **2026-12-01, the activity sorts** (decision 139): every column of the queue, the history (over every page) and the
  blocklist sorts; the tabs, the buttons and the headings stay in place while a list scrolls.
- **2026-12-01, one id for each flow** (decision 138, rule EVT-9): events of one flow share a `trackingid`;
  Catasonarr tells each step of a search, its grab and its download, and ends each episode's; Catapulsar's audit
  filters by it and sorts by any column, with its filters and headings fixed while the list scrolls.
- **2026-12-01, downloads where they are, and a release table that sorts** (decision 137): an episode in the
  download queue shows where its download stands (series page, calendar in blue); the release table sorts by any
  column and shows only the approved releases by default.
- **2026-12-01, only the indexers that passed their test** (decision 136): searches and the RSS sync ask only them;
  a failed one is tested again when its time comes; the search dialog lists only those asked.
- **2026-12-01, why no download client** (decision 135): a grab with no client says why (none on, the indexer's
  client off, or tags the series does not have).
- **2026-12-01, each indexer's health** (decision 134): every test kept (result, time, when the indexer may be
  asked, Prowlarr's date respected), new indexers tested within a minute, shown in the list; Jackett's errors
  shown; the release table's headings stay at the top.
- **2026-12-01, a search followed while it runs, and the day card** (decision 133): each indexer shown as it
  answers, with *Stop waiting*; only the indexers that work are asked; a click on a day shows all its episodes over
  the month; qBittorrent 5's session cookie.
- **2026-12-01, Jackett read by Catasonarr** (decision 132): Settings → Indexers → Jackett (address, API key read
  from Jackett, Test, Sync now); each of Jackett's indexers kept as "<name> (Jackett)", as Prowlarr's full sync.
- **2026-12-01, searches that end, and indexers that failed** (decision 131): the interactive search waits at most
  45 s and says how each indexer answered; an indexer that failed is left out for a while, as in Sonarr, and at
  least as long as Prowlarr disabled it; the router waits 5 min; qBittorrent's login errors say why.
- **2026-12-01, Catasonarr's calendar** (decision 130): Month, Week and Agenda, the episodes coloured by state over
  their series' posters, a hover card where the day's posters fan out, Sonarr's `/api/v3/calendar`, and an iCal feed
  with its own token.
- **2026-12-01, loading and errors on Catasonarr's page** (decision 129): the grid's shape with a shine, or the
  symbol beating, while a page loads; a failed page shows the time, the request, its answer and its trace id, with
  *Copy details* and *Open in Grafana*.
- **2026-12-01, a fast Series page** (decision 128): the posters and fanart kept by Catasonarr on a 10 Gi PVC, the
  statistics counted in one pass, the list of series kept in memory and in the browser, only the card that changed
  drawn again, and *Force refresh all*.
- **2026-11-30, small things on Catasonarr's page** (decision 127): a card that tries again by itself when
  Catasonarr is not answering, its version at the bottom of the side bar, and the filter or search that stays at the
  top while the page scrolls.
- **2026-11-30, Plex sign-in from the page** (decision 126): *Authenticate with Plex.tv* in Settings → Plex, as
  Sonarr's; the token is kept in MongoDB, never shown; the Secret `catasonarr-plex` is gone.
- **2026-11-29, Catasonarr's new look** (decision 125): dark greys and an indigo accent as Seerr's, a side bar with
  icons (a bar at the bottom on a phone), posters as Seerr's title cards, a series' page over its fanart, Inter
  served by Catasonarr, and a simpler round symbol.
- **2026-11-29, Prowlarr's app test** (decision 124): `/api/v3/indexer/schema` also lists Newznab, and a Newznab
  indexer sent to `/api/v3/indexer/test` passes untested, and every answer carries Sonarr's `X-Application-Version`,
  so Prowlarr's *Test* of the Catasonarr app works; a Newznab indexer is still never kept. Settings with a dot in
  their name (`seedCriteria.seedRatio`) are kept in MongoDB with `．` in its place.
- **2026-11-26, the API key in Settings** (decision 123): Settings → General shows Catasonarr's API key hidden, with
  *Show* and *Copy*, read only through the Dex session.
- **2026-11-25, Catasonarr searches, downloads and imports** (decision 122, phases 2 and 3): all of Sonarr's parser
  with its 1409 test cases, Torznab indexers (Prowlarr), Sonarr's decision rules, qBittorrent and Transmission in
  the category `catasonarr`, import with Sonarr's file names, ffprobe, the recycle bin and Plex; Activity, the
  interactive search and the settings' sections on the page.
- **2026-11-25, tooltips** (decision 121): every button, button-like link, tick box and menu of Catasonarr's page
  says what it does in a tooltip of its own, with the mouse and with the keyboard.
- **2026-11-25, small things for Seerr and the import** (decision 120): Catasonarr answers Sonarr's queue, empty
  until phase 3; Seerr's level and module are labels in Loki; the import from Sonarr takes the backup's zip.
- **2026-11-24, connections in Settings** (decision 119): Pulsar's and MongoDB's connections (without the
  password), each with a health check.
- **2026-11-24, live pages** (decision 118): Catasonarr's pages update themselves through a WebSocket, fed by a
  system bridge to the topic `pages` and one subscription per replica; Catapulsar and Catavigia find the apps with
  consumers instead of naming them.
- **2026-11-24, paths in any case** (decision 117): Seerr's `/api/v3/qualityProfile` now answers, as in Sonarr.
- **2026-11-23, Seerr** (decision 116): Seerr on meloes in the namespace `media`, with its own login through Plex,
  sending series to Catasonarr through its Route.
- **2026-11-23, import library and the new look** (decision 115): Sonarr's Library Import, matching folders by
  name, year or id; pages in lavender greys with one deep violet, and Catasonarr's logo and icon; the stray "null"
  on Add series is gone.
- **2026-11-23, browse for folders** (decision 114): Sonarr's `/api/v3/filesystem` and a Browse button with
  suggestions for the root folders; `catasonarr-import-sonarr.sh` reads a temporary copy, so Sonarr's WAL database
  opens (copy it from Sonarr's own backup).
- **2026-11-22, the alert brings the app's page** (decision 113): Catasonarr's `service.down` opens its page from
  Catapulsar, which still knows no app by name; `ProvisioningIT` of Catasonarr reads the readiness as JSON
  (no unchecked warning).
- **2026-11-21, Catasonarr phase 1** (decision 112, G-22 closed): series and episodes through Sonarr's API v3
  (series, episode, rootfolder, qualityprofile, qualitydefinition, customformat, tag, command, language) and its
  own page (series, add, detail, settings); series data from TVmaze, TMDB optional; the NAS mounted as Sonarr's;
  `catasonarr-import-sonarr.sh` imports quality and naming from a copy of `sonarr.db`; the page is linted and
  formatted in `mvn verify` as Catapulsar's.
- **2026-11-21, Catavigia watches Catasonarr** (decision 111): `service.down` covers it too.
- **2026-11-21, restarts by deleting the pod** (decision 110): `dex-secret.sh` no longer uses `rollout restart`,
  which ArgoCD undid, so a new client reached Dex; the same for mongo-express (`mongo-admin.sh`), argocd-server,
  the Pulsar broker and the MongoDB operator.
- **2026-11-21, Catasonarr skeleton** (decision 109, G-22 opened): a sixth app, speaking Sonarr's API v3; the
  module, the login (Dex for the page, Sonarr's API key for the API v3), `system/status`, its deployment;
  `apps/.dockerignore` includes Catasonarr.
- **2026-11-21, technologies and glossary** (DOC-6): `TECHNOLOGIES.md` lists every technology with its version
  and the file that pins it; `GLOSSARY.md` explains the acronyms, rule prefixes and names.
- **2026-11-20, Spring's banner** (decision 108): the five apps print it again at start-up.
- **2026-11-20, logs back and readable** (decision 107): Loki's schema starts in 2024 and Alloy drops lines older
  than 7 days, so old lines no longer make Loki refuse whole batches; the log panels read like a `tail`.
- **2026-11-19, consumer status retention** (decision 106): the compacted `consumers` topics keep 7 days of
  messages instead of all of them.
- **2026-11-18, log dashboards** (decision 104): **pods · logs** and **meloes · journal** in Grafana's folder Logs.
- **2026-11-18, lighter agent** (decision 105): the OpenTelemetry agent only turns on the instrumentations the apps
  use, because with all of them the nine JVMs starting together did not fit the startup probe; Loki loses the label
  `filename`.
- **2026-11-17, logs and traces** (decision 104, OBS-11): Loki (30 days) gets every pod's log and meloes' journal
  through Alloy; the five apps run the OpenTelemetry Java agent, and their traces go through Alloy to Tempo
  (14 days); Grafana links a log line to its trace and a span to its logs.
- **2026-11-17, scope** (decision 103): phase 6 (Catametricas' Prometheus source), Catavigia's external
  notifications and the K3s side of decision 102 dropped.
- **2026-11-17, exposed passwords** (decision 102): no history rewrite; the old password, reused across the UIs,
  is treated as burned and rotated on meloes (the Pulsar Manager's user replaced); K3s's Grafana and slskd still
  use it.
- **2026-11-17, MongoDB admin** (decision 101): the password of `peewee69` rotated and out of git (mongo-express reads
  the operator's connection string); DbGate, mongui and `pulsar-client` removed; `mongo-admin.sh`.
- **2026-11-15, login, HTTPS and requests** (SEC-2 done; decisions 96–100): every Route on meloes is HTTPS with a
  wildcard from our own CA (cert-manager, trust-manager); Dex at `auth.catacumbas69.com` signs in to Catapulsar,
  Grafana and ArgoCD with one session; Catapulsar needs the login (CSRF, `401` on the API, Sign out), and the
  audit's actor is the user, passed to the other apps in `X-Catacumbas69-User`; ArgoCD's own configuration is in
  git; the CPU requests of MongoDB and Pulsar were trimmed a little to make room.
- **2026-11-14, phones** (UI-11, decision 95): below 768 px the sidebar is a ☰ drawer, the views are tabs at the
  bottom, tables are cards, dialogs fill the screen and touch targets are 44 px; `CatapulsarUiIT` also runs the
  smoke flow on a phone. A computer's screenshots and computed styles are unchanged.
- **2026-11-14, UI conventions** (G-17, G-18, G-20 closed; decision 94): ESLint, Stylelint, html-validate and
  Prettier in `apps/catapulsar` (`npm run lint`, run by `mvn verify`); the three files formatted; JSDoc on every
  method; the 132 inline styles moved to one class each; `type="button"`, labels for every control,
  `role="dialog"` with `aria-modal` on every dialog, keyboard on every clickable element; the breadcrumb on a row
  of its own; assets at `?v=29`. Screenshots of 20 views and the computed style of every element were compared
  before and after: only the tree and the breadcrumb changed.
- **2026-11-13, UI started once**: `index.html` no longer has `x-init="init()"` on `<body>`. Alpine already calls
  the component's `init()`, so it ran twice: every first request went out twice and the alert badge had two timers.
- **2026-11-13, UI smoke test** (G-11 closed; decision 93): Catapulsar's `CatapulsarUiIT` opens the UI in a
  headless Google Chrome with the API mocked, opens a topic, creates a bridge and goes back to the topic; it fails
  on a call without a fixture, a console error or warning, an uncaught exception or a failed request.
  `data-testid` on the elements it uses.
- **2026-11-13, app of apps** (decision 86): the root Application `microshift` (`microshift/bootstrap/`) applies
  every file in `microshift/argocd/` on its own (prune, selfHeal); the apps' Applications stay manual.
- **2026-11-13, platform Applications in git** (decision 86): `pulsar`, `mongodb` and `mongodb-cluster`, created in
  the ArgoCD UI, are now in `microshift/argocd/` as they are in the cluster (automated sync, prune, selfHeal).
- **2026-11-13, resources on meloes** (decision 92): the apps' startup probe allows 5 minutes and every probe
  has a 3 s timeout; Grafana may use 1 Gi with `GOMEMLIMIT`; the Pulsar Manager is limited to 1 Gi, with a fixed
  `-Xmx512m` because its Java 8 does not see cgroup v2 limits.
- **2026-11-13, integration tests, step 3** (G-6 closed; decision 91): Catametricas' `ForcedCollectionIT` (a
  known backlog read by a forced collection and served by the subscription and topic APIs) and Catapulsar's
  `CatapulsarApiIT` (topic, subscription, produce and peek through the UI's API, clear a backlog, an alert
  threshold saved in MongoDB and published on the settings topic). Every app now has integration tests.
- **2026-11-12, integration tests, step 2** (decision 91): Catavigia's `ServiceDownAlertIT` (a fake app's
  readiness opens and closes `service.down`, through the task topic and MongoDB) and Cataudit's `AuditTrailIT`
  (an event stored and served, a duplicate stored once, a message that is not a CloudEvent sent to the DLQ);
  `CatacumbasContainers.setting(key, value)` writes shared settings before an app starts. Locally Ryuk works with
  Podman through `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE` (catacommons' README), and removes the containers;
  `CatacumbasContainers` no longer stops them in a shutdown hook, which raced Spring's own and kept the JVM up.
- **2026-11-12, integration tests, step 1** (decision 91): Testcontainers and failsafe, `CatacumbasContainers`
  in catacommons' test-jar, Cataponte's `BridgeForwardingIT`.
- **2026-11-11, monitoring on MicroShift** (decision 90): kube-prometheus-stack in `microshift/apps/monitoring/`
  with the five apps, Pulsar, cAdvisor, kube-state-metrics and node-exporter, and our dashboards for the apps and
  for meloes.
- **2026-11-11, JVM memory** (decision 89): heap at 50 % of the limit and exit on OutOfMemoryError, set in each
  Deployment's `JAVA_TOOL_OPTIONS`; the Dockerfiles' `ENTRYPOINT` no longer sets JVM options.
- **2026-11-11, CI** (G-21 closed; decision 88): GitHub Actions workflows `apps` (`mvn verify`), `manifests`
  (kustomize + kubeconform of `microshift/`, with the OpenShift Route schema in `.github/kubeconform/`) and
  `scripts` (shellcheck); actions pinned by SHA and kept up to date by Dependabot.
- **2026-11-09, MicroShift deployment** (G-16 closed; decisions 81–87): manifests for the five apps in
  `microshift/apps/catacumbas69-apps/`, ArgoCD Applications, image registry in the cluster, `apps/build/push.sh`
  (Podman, `linux/amd64`, tag written into the manifest), `apps/build/mongo-secret.sh`, MongoDB user
  `catacumbas69-apps`, Dockerfiles with a native build stage, `apps/.dockerignore` includes Catavigia.
- **2026-11-09, phase 7b of §15, step 3: alerts in Catapulsar** (`mvn clean install` at `apps/` green: catacommons
  39, Catapulsar 136, Cataponte 146, Catametricas 70, Cataudit 19, Catavigia 33 tests, 0 Checkstyle violations):
  Alerts button and badge, Alerts panel (Open and Archived, mark seen, actions to where each alert is fixed),
  Limit column and 📈 history chart on a subscription's row, Settings → Alerts and the Catavigia URL, alerts and
  limits forwarded to Catavigia and audited by both apps (decision 80). **Phase 7 is complete.**
- **2026-11-07/08, phase 7b of §15, steps 1–2: history per subscription and Catavigia** (`mvn clean install` at
  `apps/` green: catacommons 39, Catapulsar 130, Cataponte 146, Catametricas 70, Cataudit 19, Catavigia 33 tests,
  0 Checkstyle violations): Catametricas keeps each subscription's backlog and deliveries in the topic's snapshot,
  minutes and hours, served on `/api/v1/subscriptions` (decision 77); new service **Catavigia** (:8085) with its
  checks as tasks on Pulsar, debounce, open, seen and archived alerts, backlog limits per subscription, events and
  the `catavigia_alerts_open` metric (decisions 75, 76, 79); catacommons `AlertSetting` for the `alerts.*`
  thresholds. Step 3 (Catapulsar) to come.
- **2026-11-06, phase 7a of §15: dead letters and consumer control** (`mvn clean install` at `apps/` green:
  catacommons 37, Catapulsar 130, Cataponte 146, Catametricas 60, Cataudit 19 tests, 0 Checkstyle violations): DLQs in Cataudit,
  Catametricas and unordered `Shared`/`Key_Shared` bridges, `dlq.max-deliveries` shared setting (Settings → Dead
  letters); consumers pause on outages and resume by themselves, and can be paused, resumed and checked by hand from
  Catapulsar's Consumers panel through the `consumers` and `consumer-commands` topics; Catapulsar's dead-letters tab
  (peek, send back, discard, one or all); Cataponte tells refused messages from an unavailable destination and offers
  *Skip this message* on `Failover` bridges (decisions 66–74, ADR 0015).
- **2026-11-04/06, bridge areas, bridge subscriptions and UI** (`mvn clean install` at `apps/` green: catacommons 25,
  Catapulsar 114, Cataponte 136, Catametricas 58, Cataudit 18 tests, 0 Checkstyle violations): bridge areas
  (ADR 0014, decisions 54–59), `409` explaining a partitioned topic with the same name, subscriptions of deleted or
  changed bridges deleted, shared subscriptions refused and consumers named (decisions 60–63), name fields corrected
  as you type (64), sidebar nodes kept open (65).
- **2026-11-04, forced collection** (`mvn clean install` at `apps/` green: catacommons 25, Catapulsar 106,
  Cataponte 91, Catametricas 58, Cataudit 18 tests, 0 Checkstyle violations): `POST /api/v1/collect` in
  Catametricas, **Collect now** and **Live** in Catapulsar's overviews (decisions 50–53), Settings in tabs, topic view
  boundary (OBS-10). Creating a topic whose name is taken by an unlisted partitioned topic (no partitions yet)
  answers `409` *Partitioned topic exists* with the `pulsar-admin` commands to fix it.
- **2026-11-03/04, fixes found running the apps** (`mvn clean install` at `apps/` green: catacommons 25,
  Catapulsar 102, Cataponte 91, Catametricas 51, Cataudit 18 tests, 0 Checkstyle violations): namespace retention
  2 GB with the backlog quota below it (decision 41), Pulsar client loggers lowered (OBS-9), Pulsar system names
  accepted and `__*` subscriptions read-only (SEC-4, SEC-7), backlog size per subscription in Catapulsar, Cataudit
  event values stored as pairs (MONGO-7) and every message acknowledged or negatively acknowledged (RES-15).
- **2026-11-01, phase 5 of §15 and no backward compatibility** (`mvn clean install` at `apps/` green:
  catacommons 20, Catapulsar 98, Cataponte 91, Catametricas 51, Cataudit 14 tests, 0 Checkstyle violations):
  Cataponte runs N replicas; `Exclusive` refused; status merged over replicas (`cataponte_worker_status`,
  `replicas`/`activeReplicas` in the Bridges panel); collections `cataponte_*`. Every migration and legacy-shape
  code removed from all apps (settings, statistics, bridges, audit copy, `destination`, `bridge.migrated`).
- **2026-11-01, phase 4 of §15** (`mvn clean install` at `apps/` green: catacommons 20, Catapulsar 102,
  Cataponte 84, Catametricas 54, Cataudit 18 tests, 0 Checkstyle violations): Catametricas API (`topics`, `series`,
  `collector`, OpenAPI), collection tasks on `catacumbas69/catametricas/collect-tasks` with claims and
  conditional snapshot updates (lease removed, every replica collects), `contario_*` renamed to
  `catametricas_*`; Catapulsar overviews from the API, Catametricas URL editable.
- **2026-11-01, phase 3 of §15** (`mvn clean install` at `apps/` green: catacommons 20, Catapulsar 90,
  Cataponte 84, Catametricas 26, Cataudit 18 tests, 0 Checkstyle violations): `SharedSettings` (TableView) in
  catacommons; Catapulsar and Catametricas read their settings from the topic; `pulsario_settings` migrated to
  `catapulsar_settings` and dropped.
- **2026-11-01, phase 2 of §15** (`mvn clean install` at `apps/` green: catacommons 17, Catapulsar 88,
  Cataponte 84, Catametricas 26, Cataudit 18 tests, 0 Checkstyle violations): **Cataudit** (new service, port
  8084), `audit-<app>` system bridges registered by each app, `PUT /api/v1/bridges/system/{name}` in
  Cataponte, `audit_logs` no longer written and copied into `cataudit_events`, new audit view in Catapulsar,
  Cataudit URL editable like the Cataponte URL.
- **2026-10-31, phase 1 of §15** (`mvn clean install` at `apps/` green: catacommons 11, Catapulsar 83,
  Cataponte 80, Catametricas 26 tests, 0 Checkstyle violations): Maven reactor and `catacommons`,
  Pulsar namespaces created at start-up, events for every audited action (§4.4), settings topic published,
  Dockerfiles built from `apps/`.
- **2026-10-31** (`mvn verify` green): Catapulsar auto-refresh (UI-10), backlog tab with per-subscription
  statistics and peek on click, **Catametricas** (new service, ADR 0007) and the cluster/tenant/namespace
  overviews (OBS-8), collection interval editable in Catapulsar, clickable breadcrumb.

### Remediation plan

1. **UI conventions** — done: frontend lint tooling in `mvn verify`, JSDoc, semantic and accessible markup,
   inline styles moved to CSS (G-17, G-18, G-20, decision 94).
2. **Tests** — done: Testcontainers integration tests in every app (G-6, decision 91) and the Playwright smoke
   test of the UI (G-11, decision 93).
3. **Delivery** — done: MicroShift manifests (decisions 81–87) and CI (decision 88), which runs the frontend
   linters with `mvn verify` (decision 94).

---

## 15. Target architecture (proposed — ADR 0008–0013)

Status: **phases 1–5 implemented** (2026-10-31 – 2026-11-01); phase **7 implemented** (7a 2026-11-06, 7b 2026-11-09)
(decisions 42–49, 66–80); phase 6 dropped (decision 103). Until a phase below is implemented, the
rules in sections 1–14 stay in force. When a phase lands, the rules it changes are updated in the same change
and its ADRs become "Accepted".

```
                         REST (commands, queries)                          Pulsar tenant catacumbas69
 Browser ──▶ Catapulsar ───────────────┬──────────────▶ Cataponte ──────────┐
   (UI)      (N replicas)              └──────────────▶ Catametricas        │ bridges
                 │ publishes                                (N)            │ audit-<app>:
                 ├── catapulsar/events ─────────────────────────────────────┤ <app>/events
                 └── catapulsar/settings (compacted) ──▶ read by every      │   → cataudit/audit
                                                         service at start   ▼
 Cataponte (N) ── cataponte/events            Catametricas (N) ◀── catametricas/collect-tasks (Shared)
 Catametricas ─── catametricas/events                 │ MongoDB (history)
                                               Cataudit (N) ◀── cataudit/audit (Shared) → cataudit_events
```

Principles:

- **Commands and queries over REST, facts over events** (ADR 0008). Events are CloudEvents 1.0 in JSON with
  a registered schema, one namespace per app, key = subject, published after commit with retries.
- **Each collection has one owner**; other services use its API or its events (ADR 0010).
- **Audit** is a service of its own (Cataudit) fed by each app's events through Cataponte bridges that each
  app registers at start-up (ADR 0009).
- **Settings** are owned by Catapulsar and published on a compacted topic every service reads at start-up
  (ADR 0011).
- **Every service runs N replicas, all working**: Pulsar subscriptions distribute bridge messages, collection
  tasks and audit events; writes are idempotent (deterministic ids, conditional updates, claims) (ADR 0012).
- **Catametricas is the only metrics API**, and MongoDB its only source (ADR 0013; the Prometheus source was
  dropped, decision 103). Exception: everything in Catapulsar's **view of one topic** is that topic's current
  state, read directly from Pulsar on every refresh (OBS-10).

### Phases

Each phase ends with `mvn verify` green in every app, the docs updated and the app usable.

| # | Phase | Main changes | Status |
|---|---|---|---|
| 1 | Event foundations | Reactor + catacommons; tenant/namespaces/policies at start-up; CloudEvents publisher with retries in each app; events for every action already audited today (still writing `audit_logs` too); Catapulsar already publishes the settings topic | **Done** 2026-10-31 |
| 2 | Cataudit | New service; each app registers its `audit-<app>` system bridge; `audit_logs` copied into `cataudit_events` and no longer written; Catapulsar's new audit view reads Cataudit | **Done** 2026-10-31 |
| 3 | Settings topic | Catametricas and all Catapulsar replicas read the settings topic (`SharedSettings`, TableView); nobody reads settings from MongoDB; `pulsario_settings` → `catapulsar_settings` (copied, then dropped) | **Done** 2026-11-01 |
| 4 | Catametricas API and tasks | Query API (`topics`, `series`, `collector`); Catapulsar overviews built from it (Catametricas URL editable); collection tasks on Pulsar with claims and conditional snapshot updates; lease removed; `contario_*` → `catametricas_*` (renamed) | **Done** 2026-11-01 |
| 5 | Cataponte replicas | `Exclusive` rejected; N replicas, status merged over replicas (`cataponte_worker_status`); ADR 0002 superseded; collections `cataponte_*` | **Done** 2026-11-01 |
| 6 | Prometheus source | Once Prometheus/OpenMetrics/Loki run on MicroShift: short ranges from PromQL in Catametricas | **Dropped** 2026-11-17 (decision 103) |
| 7 | Alerts and dead letters | Dead-letter topics for our Shared/Key_Shared consumers; new service **Catavigia** with alert history; alerts and actions panel in Catapulsar; Settings dialog in tabs (decisions 42–49 and 66–80; ADR 0015 (removed, decision 154); 7a: DLQs and consumer control, 7b: Catavigia and alerts) | **Done** 2026-11-09 (7a 2026-11-06) |

### Decisions taken on 2026-10-31

1. Tenant, namespaces, topics and policies are created **by each app at start-up** (idempotent; every app
   needs Pulsar admin access).
2. Envelope, publisher, topic names and settings reader live in a shared library, **`catacommons`**.
3. *(Superseded by 40.)* Existing collections are **renamed to their owner's prefix** with a one-off, idempotent migration per
   owner (ADR 0010).
4. Until an authentication proxy exists, the event `actor` is the **client IP address**. *(Superseded by 100: the
   user signed in through Dex.)*
5. The apps become a **Maven multi-module build**: `apps/pom.xml` aggregates `catacommons` and every app;
   `mvn clean install` at `apps/` builds everything, and each Dockerfile builds from `apps/` with
   `mvn -pl <app> -am`.
6. **Cataudit** listens on port **8084**.

Phase 1 decisions (2026-10-31):

7. `apps/pom.xml` is **aggregator only**; every module keeps `spring-boot-starter-parent` and **its own
   version** (catacommons starts at `0.1.0-SNAPSHOT`).
8. catacommons is a Spring Boot **auto-configuration**; each app creates its own `PulsarClient` and
   `PulsarAdmin` (Cataponte gained the admin client, Catametricas the binary client).
9. Event topics are **non-partitioned**; namespace retention 7 days / 1 GB and backlog quota 1 GB with
   **`producer_exception`**. *(Retention changed to 2 GB by 41.)*
10. The event schema is a Pulsar JSON schema of `CloudEvent`, with **`data` as text maps**
    (`actor`, `before`, `after`, `details`).
11. Publishing is **asynchronous** with 3 retries (1 s, 2 s, 4 s), then `ERROR` with the full event.
12. Bridge changes are published by **both** apps: Catapulsar `bridge.*-requested` (every forwarded request,
    refused ones included) and Cataponte `bridge.*` (the change made).
13. Catametricas publishes only **state changes** of collection: `collection.failed` and
    `collection.recovered`.
14. *(Superseded by 40.)* Collections are renamed to their owner's prefix **in the phase of each owner** (see the table).
15. The settings topic is **created and published already in phase 1**, with the **new keys**; readers come
    in phase 3.
16. Docker builds cache the Maven repository with a **BuildKit cache mount**.

Phase 2 decisions (2026-10-31):

17. **Each app registers its own** `audit-<app>` bridge at start-up (catacommons); Catametricas gets
    `CATAPONTE_URL`, Catapulsar uses its editable Cataponte URL, Cataponte registers in-process.
18. Registration is idempotent through a new **`PUT /api/v1/bridges/system/{name}`** in Cataponte.
19. System bridges get **only a badge**: they can be edited, disabled and deleted like any bridge.
20. *(Superseded by 40.)* `audit_logs` is **copied and kept**: Cataudit copies it at every start (ids `legacy-<ObjectId>`); delete
    it by hand when no longer needed.
21. The audit view is **new, with filters** (app, entity, action, subject prefix, actor, period) and pages.
22. Audit events are kept **forever**.
23. Catapulsar and Cataponte **stop writing `audit_logs` for good** (the code is removed).
24. The **Cataudit URL is editable in Catapulsar**, like the Cataponte URL (Settings dialog, link in the Audit
    panel, check button, audited, published); `CATAUDIT_URL` is its default. Both share `UrlSetting`.

Phase 3 decisions (2026-11-01):

25. **Every** Catapulsar setting is read from the topic (URLs and intervals); `catapulsar_settings` is only
    written, and is the source Catapulsar republishes from at start-up.
26. *(Superseded by 40.)* `pulsario_settings` is **copied and dropped**: ids become the topic keys, a value already in
    `catapulsar_settings` wins, and the old collection is kept (with a warning) if it holds an unknown id.
27. Until the topic has been read, apps **use their configured defaults** (no waiting).
28. Cataponte reads **no** shared setting yet; the reader is available in catacommons when it needs one.

Phase 4 decisions (2026-11-01):

29. Catametricas' API is **generic**: `GET /api/v1/topics` (current state and all-time traffic per topic or
    partition), `GET /api/v1/series` (traffic and backlog per bucket, grouped by tenant, namespace or topic;
    steps below an hour read minutes, whole hours read hours; at most 2000 buckets) and
    `GET /api/v1/collector`. Catapulsar keeps building the overview rows, summary and chart buckets.
30. The **Catametricas URL is editable in Catapulsar**, like the Cataponte and Cataudit URLs
    (`catapulsar.catametricas-url`, default `CATAMETRICAS_URL`, check button, audited, published).
31. *(Superseded by 40.)* `contario_*` collections are **renamed** (`renameCollection`, indexes kept) to `catametricas_*` at start-up;
    `contario_locks` and `contario_status` are dropped. If both names exist, the old one is left with a warning.
32. One collection task **per namespace and interval**, id `<tenant>/<namespace>@<interval start>`; intervals
    are aligned to the epoch so every instance publishes the same ids. Claims live 6 h (TTL).
33. ~~**Every task is run, however late**~~ *(replaced by 43 and 66 in phase 7a: a task that fails N times on its own
    goes to the DLQ; one that fails because MongoDB or Pulsar is down pauses the consumer)*: the conditional snapshot
    update makes a late or repeated task harmless.
    A failed task releases its claim and is delivered again after 10 s, doubling up to 5 min.
34. Overviews answer **`503` with an error in the panel** when Catametricas is down (`catametricas` health
    component, not part of readiness).
35. The first collection of a **namespace** (no snapshot of it yet) only sets the baseline; a namespace that no
    longer exists marks its topics as gone. "Last collection" is the newest snapshot.

Phase 5 decisions (2026-11-01):

36. `Exclusive` is **refused** by the API (`400`); ordered bridges use `Failover` or `Key_Shared`.
37. Bridge status is **merged over replicas through MongoDB**: each replica writes its workers' status to
    `cataponte_worker_status` every 5 s (TTL 5 min, ignored after 30 s); the API returns the most advanced state,
    summed counters, and how many replicas run the bridge and how many receive (`replicas`, `activeReplicas`;
    `Failover` activity comes from the broker's consumer events). If MongoDB is down, a replica answers for itself.
38. Cataponte's collections are `cataponte_bridges`, `cataponte_traffic_minutes`, `cataponte_traffic_totals` and
    `cataponte_worker_status`; the old ones are not migrated (decision 40).
39. The loop check on writes stays **in-process**: two writes on different replicas at the same instant could
    still create a loop, and the reconciler then blocks those bridges (`BLOCKED`, ADR 0005).

No backward compatibility (2026-11-01):

40. The data in MongoDB is test data, so the apps keep **no backward compatibility**. Removed: the copy of
    `pulsario_settings` and its old ids (Catapulsar), the rename of `contario_*` (Catametricas), the copy of
    `audit_logs` and the `legacy` flag (Cataudit), the copy of `bridges`/`bridge_traffic_*`, the move from
    `Exclusive` to `Failover`, missing versions, the single `destination` field and the `bridge.migrated` event
    (Cataponte). The old collections, and the `legacy-*` entries already copied into `cataudit_events`, are dropped
    by hand. MONGO-2 applies again once there is data worth keeping.

Start-up fix (2026-11-01):

41. Pulsar refuses (`412`) a backlog quota equal to or above the namespace retention size, so the 1 GB / 1 GB of
    decision 9 stopped provisioning before the topics were created. Namespace retention is now **2 GB**, the backlog
    quota stays **1 GB**, and `CatacommonsProperties` **refuses to start** when the quota is not below the retention
    (compared in whole megabytes; a retention of zero or less is not checked).

Forced collection and live mode (2026-11-04):

50. Catametricas offers a **forced collection**, `POST /api/v1/collect?tenant&namespace`, synchronous. Each namespace
    of the scope runs through the normal claim and idempotent write as task `forced:<namespace>@<window start>`, so a
    namespace is collected **at most once every 5 s** (`catametricas.collect.forced-window`), shared by every caller
    and replica; later requests in the window count it as coalesced.
51. Each forced collection is **audited by its owner**, Catametricas, as `collection.forced` (actor = browser address
    from `X-Forwarded-For`). Catapulsar forwards the request (`POST /api/v1/overview/collect`) without an event of
    its own.
52. Catapulsar's overviews get **⟳ Collect now** (cluster, tenant and namespace) and **● Live** (namespace only):
    a forced collection every 5 s, **only while the browser tab is visible**, **off after 10 minutes** and when
    the user leaves the namespace.
53. While live mode is on, a **red banner** above the overview shows the namespace, the three limits and the time
    left, with a Stop button.

Bridge areas (2026-11-04, [ADR 0014](docs/adr/0014-bridge-areas.md)):

54. Cataponte owns **areas**: named groups of bridges (`cataponte_areas`), each with 0–20 **glob patterns** over
    topic names written without `persistent://` (`*` within one segment, `**` across segments; no patterns =
    every topic). A bridge has at most one area (`areaId`); without one it is in **Bridges**; system bridges are
    fixed in **System** (`areaId` refused).
55. A bridge in an area must have its **source and every destination** matching the area's patterns, on create, edit
    and move (`400` naming the topics that do not fit). Cataponte enforces it, so it holds for the API too.
56. Changing an area's patterns is **always accepted**: bridges that no longer fit keep running, marked
    **outside filter** (`outsideArea`), and must fit again when edited.
57. Deleting an area that has bridges needs a choice: **delete** them all, or **move** them to Bridges or another
    area (`DELETE /api/v1/areas/{id}?bridges=delete|move&to=`); without it, `409`.
58. **Every area action goes to Cataudit**: `area.created|updated|deleted` on `cataponte/events` through the
    `audit-cataponte` bridge; moves and bulk deletions also publish one `bridge.updated`/`bridge.deleted` per bridge.
59. Catapulsar's Bridges panel has tabs **System | Bridges | <areas> | + Area**, with counts; it opens on the last
    tab used (browser storage), System by default. *Running* counts the open tab; **+ New Bridge** is hidden on
    System and, in an area, creates the bridge there with topic pickers limited to the area's patterns.

Bridge subscriptions and consumers (2026-11-04):

60. Deleting a bridge **deletes its Pulsar subscription**, and so does changing a bridge's source topic or
    subscription name (the old one), unless another bridge still uses it. Cataponte queues the deletion in
    `cataponte_subscription_cleanups` and tries it after 30 s (the bridge's workers on every replica stop first;
    deleting while they are connected would make them subscribe again), without `force`, then every minute until it
    is gone. It is published as `subscription.deleted` (actor = who deleted the bridge, details = bridge and
    backlog), so Cataudit has it. Catapulsar **warns before the last confirmation**, with the subscription and the
    messages left in its backlog (or that it is kept because another bridge uses it).
61. Two bridges may not read the **same topic with the same subscription** (`409`): they would split its messages,
    or on `Failover` only one would receive. The bridge form suggests `cataponte-<bridge name>`.
62. Our consumers have **recognisable names** in Pulsar's statistics: `cataponte@<instance>/<bridge>`,
    `catametricas@<instance>`, `cataudit@<instance>` (instance = host name plus a random suffix).
63. Catapulsar's topic view shows, for each subscription (Subscription Details and the Backlog list), the **bridge**
    that uses it with its destinations (a link to the bridge) and **who is connected**: consumer name, address,
    connected since, client version, rate, unacked, and which one is active on `Failover`. All from Pulsar, except
    the bridge definitions, which come from Cataponte.
64. Name fields in Catapulsar (new topic, new subscription, bridge name and subscription, area name) **correct as you
    type or paste**: a character the name cannot have, a space included, becomes `-`, and a first character it
    cannot start with is not written. Area patterns keep `*`, `/` and `:`, and drop spaces. The APIs still validate.
65. Catapulsar's sidebar **keeps open every tenant and namespace you open**, remembered per browser. Clicking a name
    selects it and opens it; clicking the selected one opens or closes it. **Collapse all** closes everything but the
    path to the selection. Auto-refresh reloads only the selected node; the others reload when selected or after a
    page reload.

Phase 7 decisions (2026-11-04, ADR 0015 accepted 2026-11-06, removed by decision 154; detailed in 66–72):

42. A message that keeps failing is **poison**: after **N deliveries** (default **10**, about 2 minutes) Pulsar moves it
    to a **dead-letter topic** and the consumer carries on. N is a shared setting, editable in Catapulsar's Settings.
43. Dead-letter topics for **every Shared/Key_Shared consumer of ours**: Cataudit (`audit`), Catametricas collection
    tasks (this changes decision 33: a task that fails N times goes to the DLQ instead of running however late) and
    Cataponte bridges with `Shared`/`Key_Shared` subscriptions. `Failover` bridges stay as they are (Pulsar has no DLQ
    for them).
44. A new service, **Catavigia**, watches everything periodically and **keeps the history** of each alert (opened,
    closed). Alerts: poison messages (DLQ with messages), bridges `FAILED`/`BLOCKED`, Catametricas collection failing,
    services unavailable, subscription backlog above a limit, Pulsar brokers and bookies available/unavailable,
    MongoDB available/unavailable.
45. Backlog and DLQ numbers come from **Catametricas** (current backlog per topic, at most one collection interval old).
46. Actions are taken by **the owner of each resource** through its existing API (ADR 0010): Catapulsar for DLQ
    messages (peek, send back to the original topic, discard), Cataponte for bridges. Catavigia only watches.
47. Catapulsar gets an **alerts and actions** panel. Its Settings dialog is split into **tabs** (connections, refresh
    and collection, alerts), with the alert limits in the alerts tab. *(Connections and Refresh & collection done on
    2026-11-04, with the auto-refresh interval also editable there; the Alerts tab comes with phase 7.)*
48. Like every app, Catavigia publishes an **event for every action** (`alert.opened`, `alert.closed`, changes of its
    configuration) on `catacumbas69/catavigia/events`, and registers its `audit-catavigia` bridge so Cataudit stores
    them.
49. Catavigia exposes `alerts_open{type,severity}` on `/actuator/prometheus`, for Grafana once Prometheus runs on
    MicroShift. External notifications (Telegram, email) are not planned (decision 103).

Phase 7, after the review of ADR 0015 (2026-11-06):

66. **Only a message can be poison, not an outage.** Cataudit and Catametricas **pause** their consumer while MongoDB
    or Pulsar's admin API is down and **resume by themselves** when it answers; a Cataponte bridge whose destination
    fails for every message goes `FAILED` instead of negatively acknowledging. Only a failure of that message counts
    towards N deliveries.
67. Our consumers can be **paused, resumed and checked by hand**, per replica or all at once, from Catapulsar's
    **Consumers** panel. A manual pause is never resumed automatically. *Check connections* pings MongoDB and Pulsar's
    admin API now and reports each result. Status goes on the compacted topic `catacumbas69/<app>/consumers` (key =
    instance), commands on `catacumbas69/<app>/consumer-commands` (read by every replica), **through Pulsar, not
    MongoDB**, so they work while MongoDB is down. Each app audits `consumer.paused|resumed|checked`.
68. DLQs are named `<topic>-<subscription>-DLQ`, in the topic's namespace, created with the subscription `dlq`, whose
    backlog is the number of poison messages left to look at. Catapulsar's DLQ view peeks them and can **send back**
    one to its original topic or **discard** one or all, audited.
69. A `Failover` bridge stuck on a poison message offers **Skip this message**: Cataponte acknowledges that message,
    publishes `bridge.message-skipped`, and the bridge carries on.
70. Backlog alerts are **per subscription**: a subscription's own limit, set on its row in the topic view and kept by
    Catavigia, or the **global default** in Settings → Alerts. Every threshold has a global default there.
71. An open alert can be **marked as seen** (who, when; `alert.seen`): it stays open and leaves the badge count.
72. A closed alert **moves to the archive** (`catavigia_alerts_archive`), kept for ever, with its own tab and filters.
73. Cataudit registers its own **`audit-cataudit`** bridge, so its consumer events reach the audit trail (there is no
    loop: they are published on state changes, never per message). A message that is not a CloudEvent goes
    **straight to the DLQ** (property `DLQ_REASON`) instead of being dropped.
74. Cataponte tells a message the destination **refuses** (not valid, too large, schema not compatible: it counts
    towards the DLQ) from a destination that is **unavailable** (timeout, connection lost, quota full, topic
    terminated): the bridge goes `FAILED`, pauses and resends the held messages itself until accepted, so an outage
    never fills the DLQ. Only **unordered** `Shared`/`Key_Shared` bridges have a DLQ. Changing `dlq.max-deliveries`
    restarts them. *Skip this message* checks with Pulsar's admin API that the message is still the first
    unacknowledged one, then skips one entry (partitioned sources not supported yet).

Phase 7b, after the review of its design (2026-11-06, ADR 0015 points 8–13):

75. Catavigia's checks run as **tasks on Pulsar** (`catacumbas69/catavigia/check-tasks`, `Shared` subscription
    `catavigia`): every replica publishes one task per check and round, key `<check>@<round start>`, claimed in
    `catavigia_task_runs`; the debounce counts are in `catavigia_observations`. The consumer has the control of
    decision 67 (Consumers panel), pauses on outages (66) and has a DLQ (68).
76. While its MongoDB is down, each Catavigia replica keeps `mongodb.down` **in memory** (API, badge, metric) and
    publishes it as an event; the other checks stop; when MongoDB answers it is archived with its real duration.
77. Catametricas keeps the **history per subscription inside the topic's documents**: a list in the snapshot and a
    map `subs` in the minute and hour documents (backlog last and maximum, messages and bytes delivered, unacked),
    with the same retention, and serves it on `/api/v1/subscriptions` and `/api/v1/subscriptions/series`.
78. Catapulsar shows a subscription's history when its row is expanded in *Subscription Details* (exception to
    OBS-10 for history only), and keeps **Catavigia's URL** in Settings → Connections; Catavigia reads Catapulsar's
    URL from `CATAPULSAR_URL`.
79. Catavigia's checks, after the review of their design (2026-11-07, ADR 0015 points 14–19): `service.down` reads
    each app's **readiness** (the components of its full health that are not `UP` go in the details);
    `pulsar.broker.down` opens when fewer brokers are active than **expected** (`CATAVIGIA_EXPECTED_BROKERS`), and
    `pulsar.bookie.down` when brokers answer but the **broker health check** fails (Pulsar's admin API lists
    bookies that are down too); `consumer.paused` is **one alert per consumer** (`<app>/<consumer>`) naming the
    paused replicas; `backlog` leaves out the DLQs' `dlq` and Pulsar's `__*`; with Pulsar down no check runs
    (accepted); a check that cannot read its source is **delivered again** like any failed task (up to the DLQ),
    and a task of an old round still runs but changes no alert.
80. Catapulsar's alerts, after the review of their design (2026-11-08, ADR 0015 points 20–27): the **Alerts** button
    counts the open alerts not seen (red if one is critical, orange otherwise, grey `?` when Catavigia does not
    answer) and asks every 30 s while the browser tab is visible, whatever the auto-refresh; the panel's tabs Open
    and Archived are expandable tables like the audit; **Mark seen** per alert and **Mark all seen**; each alert's
    button opens where it is fixed, with the resource selected; the archive filters by type, subject and period.
    Settings → **Alerts** holds the four thresholds (`/api/v1/settings/alerts/{name}`) and the deliveries before the
    DLQ (the Dead letters tab is gone). A subscription's row gets a **Limit** column edited in place and a **📈**
    chart (backlog, maximum, delivered, limit; 24 h by default). Catavigia's URL is in Settings → Connections and
    `catavigia` is a health component. Marking as seen and changing a limit are audited by both apps
    (`*-requested` by Catapulsar).

MicroShift deployment (2026-11-09, closes G-16):

81. **Images** are built with **Podman** on the Mac by `apps/build/push.sh <app|all>`, for `linux/amd64`. The
    Dockerfiles' Maven stage runs on the build machine's own platform (`--platform=$BUILDPLATFORM`); only the
    runtime stage is amd64. necromancer is an Intel Mac on macOS 13, so everything builds natively, with
    **Podman 5.8** installed by Podman Desktop (Homebrew has no bottles for macOS 13 and Podman 6 dropped Intel
    Macs; 5.8 is supported until June 2027). Docker still works for local images.
82. The **registry** runs in MicroShift (`registry:2.8.3`; 3.1.5 since decision 233, namespace `registry`, 20 Gi PVC) behind the Route
    `registry.catacumbas69.com`, in plain HTTP like the other Routes (HTTPS too since decision 97) and without authentication, since it is
    reachable only from the home network (the Route waits up to 5 min for a layer). CRI-O on meloes lists it as an
    insecure registry; Podman pushes with `--tls-verify=false`.
83. **Tags** are `<version>-<short sha>`. `push.sh` refuses to build with uncommitted changes under `apps/`
    (`FORCE=1`: `-dirty-<date-time>`), pushes and **writes the tag** into the app's `kustomization.yaml`
    (`images[].newTag`); the commit of that change is what ArgoCD deploys.
84. The apps use their own **MongoDB user** `catacumbas69-apps` (read and write on `catacumbas69` only), declared
    in `mongodb-cluster.yaml`. Its password is generated by `apps/build/mongo-secret.sh password` and never shown;
    the operator's connection string is **copied** by `mongo-secret.sh copy` into the apps' namespace (Secret
    `catacumbas69-apps-mongodb`, key `uri`), because the operator's `connectionStringSecretNamespace` gets that
    Secret garbage-collected. The URI names `admin`, so the ConfigMaps set `SPRING_DATA_MONGODB_DATABASE`.
85. **Layout**: one namespace `catacumbas69-apps`, one folder per app with ConfigMap, Deployment, Service and
    **Route** (`<app>.catacumbas69.com`, all five). **Two replicas** of Cataponte, Cataudit, Catametricas and
    Catavigia, **one** of Catapulsar; rolling updates with `maxUnavailable: 0`; requests **25m / 384 Mi** (meloes
    has 4 CPUs and its requests were full: 100m did not fit the nine pods), limits **1 CPU / 768 Mi**; startup
    probe up to 3 min; non-root, `seccomp` RuntimeDefault, no capabilities.
86. One **ArgoCD Application** per app and one for the registry, in the namespace `argocd`, **synced by hand** in
    the UI (no automated sync), in the start order Cataponte → Cataudit → Catametricas → Catavigia → Catapulsar.
    The platform's own Applications, created earlier in the UI and kept in `microshift/argocd/` since 2026-11-13
    as they are in the cluster, sync **automatically** with prune and selfHeal: `pulsar` (`microshift/apps/pulsar`),
    `mongodb-cluster` (`microshift/apps/mongodb`) and `mongodb` (the `community-operator` chart, `targetRevision`
    `*`, so it follows the newest chart). A push to `main` in those folders reaches the cluster on its own, and an
    `oc apply` by hand there is undone within minutes: change git, then Refresh. Since 2026-11-13 a root Application
    **`microshift`** ("app of apps", `microshift/bootstrap/microshift.yaml`, applied once by hand and outside the
    folder it reads, so it does not manage itself) applies every file in `microshift/argocd/` with automated sync,
    prune and selfHeal: a new or changed Application reaches the cluster with a push, and deleting its file
    deletes the Application but not what it deployed, because none of them carries the
    `resources-finalizer.argocd.argoproj.io` (it must not be added). Each Application keeps its own sync policy.
87. **Names, never IPs**, so that moving the homelab to another network (192.168.86.x → 192.168.69.x) only changes
    DNS: the registry and the Routes are `*.catacumbas69.com`, and Pulsar's external listener is advertised as
    `meloes:31650` (`microshift/apps/pulsar/broker-init-script.sh`). Both names must resolve on the Mac and on
    meloes itself. The local URLs in the docs (IntelliJ) still name the IP for now.

CI (2026-11-11, closes G-21):

88. **GitHub Actions** on GitHub's runners (the repository is public, so they cost nothing), with three workflows
    that run on pushes to `main` and on pull requests, each only when its files change: **`apps`** (`mvn -B verify`
    of the reactor in `apps/`, Java 25 Temurin (21 until decision 194), Maven cache; the surefire, failsafe and Checkstyle reports, and the
    UI smoke test's trace and screenshot, are kept 7 days when it fails; Markdown changes do not trigger it),
    **`manifests`** (every folder of `microshift/` with a `kustomization.yaml` is built with kustomize, every other
    YAML file is read as it is, and kubeconform `-strict` checks each resource against Kubernetes 1.35, the
    CRDs-catalog for ArgoCD and the MongoDB operator, and the **Route schema generated from openshift/api** into
    `.github/kubeconform/`) and **`scripts`** (shellcheck on every `*.sh`). Actions are **pinned by commit SHA** and
    **Dependabot** updates them weekly; kustomize and kubeconform are downloaded with their checksums checked. Every
    step that runs something is a **script in `.github/scripts/`** (`apps-verify.sh`, `install-manifest-tools.sh`,
    `validate-manifests.sh`, `shellcheck.sh`), so the YAML holds no logic and each check also runs by hand outside
    the CI. No images are built or pushed: the registry is only reachable at home, so `apps/build/push.sh` stays
    manual.

JVM memory (2026-11-11):

89. Each app's **JVM options** are in its Deployment, in `JAVA_TOOL_OPTIONS`:
    `-XX:MaxRAMPercentage=50.0 -XX:+ExitOnOutOfMemoryError`. Measured on 2026-11-11 the apps used 50–70 MiB of
    heap, 135–165 MiB of non-heap, 8 MiB of direct buffers and about 45 threads; with the former 75 % the heap
    could reach 557 MiB and the worst case passed the 768 Mi limit (OOMKilled with the node full of free memory).
    At 50 % the heap stops at about 384 MiB and the worst case stays around 650 MiB. On an `OutOfMemoryError`
    the JVM exits and the pod restarts, instead of running half broken. The `ENTRYPOINT` no longer passes any
    `-XX` (a command-line option would override `JAVA_TOOL_OPTIONS`), so the options change through GitOps
    without a new image, and can differ per app.

Monitoring on MicroShift (2026-11-11):

90. **kube-prometheus-stack 93.2.2** on meloes, in the namespace `monitoring`, in one ArgoCD Application with
    three sources (the chart, its values in `microshift/apps/monitoring/kube-prometheus-stack-values.yaml`, and
    that folder), synced by hand with Server-Side Apply. **Lean**: operator, Prometheus, Grafana,
    kube-state-metrics and node-exporter; **no Alertmanager** (Catavigia raises the alerts) and none of the
    control-plane targets that MicroShift does not expose; small CPU requests (decision 85). Prometheus collects
    the **five apps** (PodMonitor on `app.kubernetes.io/part-of: catacumbas69`), the **Pulsar broker**, the
    **containers** (cAdvisor), the pods' state and **meloes** itself (node-exporter, with PSI since `psi=1` was
    added to the kernel); **30 days**, at most 17 GB, on a 20 Gi PVC. Grafana at
    `grafana.microshift.catacumbas69.com` (Prometheus at `prometheus.microshift.catacumbas69.com`; the K3s
    stack keeps the plain names), anonymous **Viewer** and an `admin` whose password a script generates into a
    Secret, never in git; 1 Gi PVC. Dashboards as code: **catacumbas69 · apps** and **meloes · máquina** (ours),
    StreamNative's Pulsar broker, topic and messaging dashboards, and JVM (Micrometer) and Spring Boot 3 from
    grafana.com. The SCCs are RoleBindings in git: `nonroot-v2` for the namespace, `privileged` only for the
    node-exporter. Loki and OpenMetrics exemplars can come later without changing this choice.

Integration tests (2026-11-12, first step of G-6):

91. **Testcontainers** in `mvn verify`: classes named `*IT` run by **failsafe** after the unit tests, against
    real **Pulsar 4.2.2** (5.0.2 since decision 233) and **MongoDB 7.0** (single-member replica set), the versions of meloes. One Pulsar and
    one MongoDB per test JVM, so **per module**, started once by `CatacumbasContainers` (catacommons' test-jar)
    and shared by every test class; each test uses topics and names of its own, and each app a database
    `it_<app>`. `CatacumbasContainers.register(registry, "<app>")` points `<app>.pulsar.*` and
    `spring.data.mongodb.uri` at them. The critical flows first: Cataponte's bridge relaying messages with keys
    and properties (`BridgeForwardingIT`), then Catavigia opening and closing an alert (`ServiceDownAlertIT`,
    against a fake app on a JDK `HttpServer`, no extra dependency) and Cataudit storing an event
    (`AuditTrailIT`); then Catametricas' forced collection (`ForcedCollectionIT`) and Catapulsar's API for topics,
    messages and settings (`CatapulsarApiIT`). The CI runs them (GitHub's runners have Docker); locally they need
    Docker or Podman.

Resources after the reboot of 2026-11-12 (2026-11-13):

92. **Probes and memory limits on meloes.** After meloes rebooted, every pod started at once on 4 CPUs and the
    apps were killed by their startup probe (3 minutes, exit 143) before they were ready; they recovered on the
    second start. The apps' startup probe now allows **5 minutes** (60 × 5 s) and all their probes have a
    **3 s timeout** (was 1 s). **Grafana** stopped answering near its 512 Mi limit and was killed (exit 137): it
    now asks for 256 Mi, may use **1 Gi**, and `GOMEMLIMIT=800MiB` makes Go's garbage collector stop below the
    limit. The **Pulsar Manager**, little used, had no limit and reached 1.6 GiB (its one Java 8 JVM took ¼ of the
    node): it asks for 10m CPU and 384 Mi and may use **1 Gi**. Its Java 8 does not read cgroup v2 limits (only
    from 8u372), so a percentage would be of the node's 15 GiB (`MaxHeapSize` measured at 7.5 GiB):
    `JAVA_TOOL_OPTIONS` fixes the heap at `-Xmx512m` and direct memory at 256 MiB, with exit on
    `OutOfMemoryError`. The apps run Java 21 (25 since decision 194), which reads the limit (decision 89).
    Requests are always written out: with limits
    only, Kubernetes copies them into the requests and the node's CPU, 97 % requested, would run out.

UI smoke test (2026-11-13, G-11):

93. **Playwright for Java 1.63.0** in Catapulsar's `mvn verify`: `CatapulsarUiIT`, run by failsafe like the other
    `*IT`, opens the UI in the **installed Google Chrome** (`channel=chrome`), headless, and in no other browser: a
    smoke test does not need several. Playwright **no longer ships browsers for macOS 13** (no Chromium since 1.62,
    none at all in 1.63; necromancer is an Intel Mac on macOS 13), but Google's Chrome still runs there, and
    GitHub's runners have it at `/opt/google/chrome`; so **nothing is downloaded**
    (`PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1`, without which `Playwright.create()` would fetch every browser), and the
    Chrome version is whatever the machine has. **No server runs**: `context.route()` answers every request, the
    page and its assets from `static/` on the classpath, **Alpine** from the `org.webjars.npm:alpinejs` webjar in
    place of cdnjs (the test reads the version from `index.html` and fails, naming both, if `alpinejs.version` in
    the pom differs), and each `/api/**` call from a **JSON file** in `src/test/resources/ui-smoke/`, mapped in
    `mockApi()`. A call **without a fixture** is answered 501 and fails the test, as do **console errors and
    warnings**, **uncaught exceptions** and **failed requests**. Auto-refresh is off during the test, so what the
    page asks for depends only on the steps. Elements are found by **`data-testid`** (kebab-case, by zone), so a
    label can change without breaking the test. On failure it keeps a **Playwright trace**, a screenshot and the
    list of problems in `target/ui-smoke/`; the CI keeps them with the reports.

UI conventions (2026-11-14, G-17, G-18, G-20):

94. **Linters for the static UI** in `apps/catapulsar`, dev-only (`package.json`, exact versions, lock file):
    **ESLint 10** (`recommended`, browser globals, `Alpine`, JS-1 with `== null` allowed, and
    **eslint-plugin-jsdoc**: every function and component method has a summary, `@param` and `@returns`),
    **Stylelint 18** with `stylelint-config-standard` as it is (modern colour notation; every table-cell rule
    in the Table section, by specificity), **html-validate 11** (`recommended` + `a11y` +
    `input-missing-label`, with the local Alpine plugin) and **Prettier 3** (width 120, single quotes) on
    `index.html`, `catapulsar.js` and `catapulsar.css`. `mvn verify` runs them through **frontend-maven-plugin
    2.0** with **Node 26** (Active LTS) in `apps/catapulsar/node/`, so they run in the CI too. The markup now
    follows HTML-1, -2 and -4: **one class per element** for every former `style=""` (component-prefixed, in
    the section of its component); every `<button>` has a `type`; every form control a label; every dialog
    `role="dialog"`, `aria-modal` and a title; decorative icons `aria-hidden`. Clickable elements: the
    **sidebar tree's name is a `<button>`** (the topic's ✕ stays beside it, never inside), the **topic pickers'
    items** keep their `<div>` with `role="button"`, `tabindex` and Enter/Space (`aria-pressed` shows the
    choice), the **expandable table rows** keep their row role with `tabindex`, Enter/Space and
    `aria-expanded`; the overview rows already open through the name's button. The **breadcrumb** has a row of
    its own under the top bar (at 1280 px the top bar left it 82 px). The change was checked by comparing, before
    and after, screenshots of 20 views and the computed style of every element (templates expanded): only the
    tree rows' inner structure and the breadcrumb moved.

Phones (2026-11-14):

95. **Catapulsar on phones** (UI-11), below **768 px**; above, phones in landscape and tablets get the computer's
    layout. The sidebar becomes a **drawer** (☰ in the top bar, `drawerOpen` in the component) that closes when a
    tenant, namespace or topic is chosen (opening or closing a tree node keeps it open), on a tap outside or with
    Esc. The top bar's view buttons move to a **bottom tab bar** (Overview, Bridges, Alerts with its badge, Audit,
    Consumers), with the safe-area insets of phones with a notch; the connection pill, Auto and Refresh keep only
    their dot or arrow. The eight data tables (overview, subscriptions and their consumers, alerts open and
    archived, audit, consumers' replicas, peeked messages) get `class="card-table"` and a `data-label` per cell:
    on a phone each row is a card of "label: value" lines, the first cell its title, and an expanded detail
    (alert, audit entry, a subscription's consumers or history) opens inside the same card; the small key/value
    tables inside details stay tables. Dialogs fill the screen, with Save/Cancel always visible at the bottom.
    Buttons, tree rows, picker items, tabs and fields are at least 44 px tall (WCAG 2.5.5), and fields use 16 px
    text so that phones do not zoom in. Every rule is in one CSS section at the end of `catapulsar.css`, inside
    `@media (width < 768px)` (plus `display: none` for the drawer's backdrop, ☰ and the tab bar on a computer);
    the computer's screenshots and computed styles were compared before and after and do not change.
    `CatapulsarUiIT` runs its flow a second time at 390 × 844 with touch, through the drawer and the bottom tabs.

Login, HTTPS and requests (2026-11-15, SEC-2; [ADR 0016](docs/adr/0016-login-and-https.md)):

96. **CPU requests trimmed a little** on meloes, whose requests were at 3.9 of its 4 CPUs while the pods used about
    0.2: the MongoDB members' `mongod` 250m → 200m and `mongodb-agent` 500m → 400m (set in `mongodb-cluster.yaml`,
    with the agent's other values as the operator's defaults), the MongoDB operator 500m → 250m (chart values in
    `microshift/argocd/mongodb.yaml`) and Pulsar 500m → 400m. Limits and memory are unchanged. The new pods
    (cert-manager ×3, trust-manager, Dex) ask 10m CPU and 32–64 Mi each.
97. **HTTPS on every Route** of meloes (SEC-8). **cert-manager** (Application `cert-manager`, chart `*`, automated)
    keeps our own **CA** (`catacumbas69 CA`, ECDSA P-256, 10 years, its key never rotated) in the Secret
    `cert-manager/catacumbas69-ca`, and from it a **wildcard** for `*.catacumbas69.com` and
    `*.microshift.catacumbas69.com` (90 days, renewed 30 days before) in `openshift-ingress/router-certs-custom`
    (Application `tls`, `microshift/apps/tls`). MicroShift serves it as the router's **default certificate**
    (`/etc/microshift/config.d/10-ingress.yaml`: `ingress.certificateSecret: router-certs-custom`, set once by hand
    on meloes), and the router reloads it on its own when cert-manager renews it. Each Route only has
    `termination: edge` and `insecureEdgeTerminationPolicy: Redirect`; the **registry** keeps `Allow`, so Podman
    and CRI-O go on pushing and pulling over HTTP. **trust-manager** (Application `trust-manager`) writes the CA,
    with the public CAs, into the ConfigMap `catacumbas69-ca` (`ca.crt` and a Java `truststore.p12`) in
    `catacumbas69-apps` and `monitoring`. The CA's certificate is installed on the Mac and the iPhone;
    `microshift/apps/tls/ca.sh` fetches it and keeps a backup of the CA (with its key) on the Mac. Chosen over Let's
    Encrypt (the names resolve only at home) and over one certificate per Route (four more controllers and
    `ignoreDifferences`).
98. **Dex** (`auth.catacumbas69.com`, Application `dex`, chart `*`, automated) is the login of **Catapulsar,
    Grafana and ArgoCD**, with **one session for all three** (Auth Sessions, Dex 2.46+: 30 days, 7 days without use,
    "remember me" checked) and its state in custom resources (no database). One local user, **`peewee69`**, admin
    of all three (Grafana `role_attribute_path`, ArgoCD `g, peewee69, role:admin`, both on `preferred_username`);
    anyone else Dex knew would be refused. Its configuration holds the email, the password hash and the client
    secrets, so it is **not in git**: `microshift/apps/dex/dex-secret.sh`, run on the Mac against meloes over ssh,
    renders `config.yaml.tmpl` into the Secret `dex/dex-config` and writes the client secrets into each app's
    namespace; the password is generated and shown once. Grafana keeps anonymous Viewer access and its local
    `admin` (at `/login?disableAutoLogin=true`); its Sign in goes straight to Dex. Chosen over Keycloak or Authentik
    (a database and about 1 GB on meloes) and over Authelia or Pocket ID (HTTPS-only, passkeys).
99. **ArgoCD's own configuration in git** (`microshift/apps/argocd-config`, Application `argocd-config`, automated):
    `argocd-cm` (the upstream keys as they were, plus `url`, the login through Dex, the local `admin` kept for
    emergencies), `argocd-rbac-cm`, `argocd-cmd-params-cm` (`server.insecure: "true"`) and the Route, now `edge`
    with the wildcard instead of `passthrough` to ArgoCD's self-signed certificate (the `argocd` CLI needs
    `--grpc-web`). ArgoCD only takes a CA as text in its `oidc.config`, so it skips the check of Dex's certificate
    (`oidc.tls.insecure.skip.verify`). ArgoCD itself stays installed by hand.
100. **Login in Catapulsar** (SEC-2): Spring Security with the OpenID Connect client (`SecurityConfig`); Dex's
     endpoints are written out instead of discovered, so Catapulsar starts with Dex down (RES-1), and the ID
     token's issuer is still checked. Open without login: `/actuator/health/**`, `/actuator/prometheus`, the API
     docs. `/api/**` answers `401` (the page reloads and goes through Dex); pages redirect to Dex. **CSRF**: the
     token in the readable cookie `XSRF-TOKEN`, sent back by `api()` in `X-XSRF-TOKEN` (and by the Sign out form
     as `_csrf`), checked as it is. The session is in memory (one replica), **24 h** without use. The top bar shows
     the user and **Sign out** (on a phone, at the foot of the drawer); Sign out ends Dex's session too
     (RP-initiated logout). `GET /api/v1/session` gives the user. The **actor** of Catapulsar's events is the user
     (`preferred_username`), and every call to another app names them in **`X-Catacumbas69-User`**; Cataponte,
     Catametricas and Catavigia take the actor from that header, else from `X-Forwarded-For`, else the caller's
     address (`catacommons` `Actor`). The truststore for Dex's certificate comes from trust-manager's ConfigMap
     (`JAVA_TOOL_OPTIONS`). The profile **`no-auth`** (`application-no-auth.properties`) turns all of it off: for
     IntelliJ (`SPRING_PROFILES_ACTIVE=no-auth`) and for every Spring test (`src/test/resources/config/`), except
     `SecurityConfigTests`, which runs with the login on.

MongoDB admin (2026-11-17):

101. **The MongoDB admin `peewee69` without secrets in git.** Its password had been written in clear, in the
     connection strings of three web UIs, in this public repository; it was **rotated**, and the old one stays in
     the history (decision 102). The password is chosen by
     hand with `microshift/apps/mongodb/mongo-admin.sh peewee69` (run on the Mac over ssh, asked twice with
     `read -s`, at least 16 characters, none of `: @ / ? # [ ] %` or spaces since it goes into a URI) into the
     Secret `mongodb/mongodb-password`; the operator applies it and writes the user's connection string into
     `mongodb/peewee69-connection` (`connectionStringSecretName`). Only **mongo-express** stays as the UI: it reads
     that connection string, and its basic-auth login from `mongodb/mongo-express-auth` (`mongo-admin.sh express`).
     **DbGate and mongui are removed** (the Application `mongodb-cluster` prunes them), and so is the unused
     `microshift/apps/pulsar-client`.

Exposed passwords (2026-11-17):

102. **The git history is not rewritten; the exposed password is treated as burned.** One password, reused, was
     written in clear in this public repository: the old one of MongoDB's `peewee69`, mongo-express's basic-auth,
     mongui's `ADMIN_PASSWORD` (with mongui's `SESSION_SECRET`), the Pulsar Manager's superuser and, on K3s, the
     Grafana admin and slskd. Rewriting the history would only hide it from past commits, so it is **rotated
     wherever it still opens something** instead. On meloes that is done: MongoDB and mongo-express (decision 101),
     mongui removed, and the Pulsar Manager's user replaced by a new one (in v0.4.0 a user's password cannot be
     changed: a new user is added at `/#/users`, a page the sidebar hides, and the old one deleted). **On K3s**
     the Grafana admin and slskd still use it, and it is still in `main` (left as it is, decision 103).

Scope (2026-11-17):

103. **Dropped: phase 6, external notifications and the K3s passwords.** Catametricas gets no Prometheus source
     (phase 6, ADR 0013): every range keeps coming from MongoDB. Catavigia sends no external notifications
     (Telegram, email; decision 49, ADR 0015): its alerts stay in Catapulsar's alerts panel. The K3s side of
     decision 102 (the Grafana admin and slskd) is left as it is.

Logs and traces (2026-11-17):

104. **Loki, Tempo and Alloy** on meloes, in the namespace `observability` (`microshift/apps/observability/README.md`),
     each an ArgoCD Application with automated sync and the newest chart (`*`): `loki` and `tempo` from
     grafana-community/helm-charts (where the Loki chart moved on 2026-03-16), `alloy` from grafana/helm-charts, and
     `observability` (SCC bindings, Alloy's configuration, Routes). **Alloy** (DaemonSet, privileged) ships every
     container's log (`/var/log/pods`, all namespaces) and **meloes' whole journal** (volatile, `/run/log/journal`)
     to **Loki**: one pod, filesystem on a 20 Gi PVC, **30 days**. The five apps run the **OpenTelemetry Java
     agent** (OBS-11), copied by an init container from `autoinstrumentation-java:2` (the newest 2.x, so the apps'
     images do not change and no operator is needed); it sends **every** trace (no sampling, to be reviewed) over
     OTLP to Alloy, which forwards them to **Tempo**: one pod, 20 Gi PVC, **14 days**. Metrics stay with Prometheus.
     Grafana gets the datasources Loki and Tempo (values of `monitoring`): a log line's `trace_id` opens its trace,
     a span opens its app's logs. Loki and Tempo have Routes (`loki.` and `tempo.microshift.catacumbas69.com`),
     without authentication, home network only. Memory: each app container asks for 64 Mi more and may use 128 Mi
     more (448 Mi / 896 Mi) for the agent; Loki and Tempo 256 Mi / 1 Gi, Alloy 128 Mi / 512 Mi.

105. **Only the instrumentations the apps use** (OBS-11). The first rollout of decision 104 restarted the nine app
     pods together: with the agent's 100+ instrumentations each JVM needed about 330 s on meloes' 4 CPUs (load 37),
     more than the startup probe's 300 s, so they were killed and restarted in a loop until the apps with two
     replicas were scaled down to one. `OTEL_INSTRUMENTATION_COMMON_DEFAULT_ENABLED=false` turns them all off, and each Deployment
     turns on only `tomcat`, `servlet`, `spring-webmvc` (server), `http-url-connection`, `java-http-client`
     (RestClient), `async-http-client` (Pulsar admin), `mongo`, `pulsar`, `executors` (the trace across our
     executors and `CompletableFuture`s) and `logback-mdc` (`trace_id` and `span_id` in the log line). The startup
     probe stays at 5 minutes. Alloy also drops the label `filename`, which changes with each restart of a
     container.

Pulsar storage (2026-11-19):

106. **The `consumers` topics keep 7 days.** Every replica of Catavigia, Cataudit and Catametricas publishes its
     consumers' status every 10 s on its compacted `catacumbas69/<app>/consumers` topic (decision 67), and compacted
     topics had infinite retention, so the whole history stayed: on 2026-11-19 each held about 80 MB (34 000
     messages) for less than 1 MB of current state, growing towards the 10 Gi of Pulsar's PVC. They now keep 7 days
     (`catacommons.provisioning.consumers-retention-time`, like the events); the compacted view, which is what the
     TableViews of Catapulsar and Catavigia read first, is never removed by retention. The settings topic keeps
     infinite retention: it changes rarely and its history is the history of the settings. The new policy is set
     by `PulsarProvisioner` when each app starts; Pulsar removes the old ledgers on its own afterwards. The
     sawtooth of these topics' backlog in the Pulsar dashboards is the `__compaction` cursor, which only moves when
     a compaction runs (every 1 MB): not messages left unread.

Logs (2026-11-20):

107. **No more refused batches; logs read like a terminal.** Loki's schema started on 2026-11-17, the day it was
     installed. Alloy, reading the existing log files of long-lived pods (ArgoCD, LVMS) from the start, kept sending
     lines from before that date: Loki answered `500 no schema config found` for the **whole batch**, Alloy retried
     it before dropping it, and the recent lines in the same and following batches (the apps' start-up among them)
     never arrived. The first schema period now starts on **2024-01-01** (same store, schema and index: only its
     start moved), and Alloy drops lines older than 167 h before sending them (`stage.drop`), just under Loki's
     `reject_old_samples_max_age` of 7 days. The dashboards **pods · logs** and **meloes · journal** lose their
     *error lines* panel; their log panel lists lines oldest first and opens at the newest one, like `tail`
     (scrolling up loads older lines), without wrapping (the panel's controls turn it on), and shows our apps' ECS
     JSON as `[thread] [Class] message`, with the stack trace of an error on the next lines; other pods' lines stay
     as written, and the JSON fields stay in each line's details.

108. **Spring's banner is back.** With `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` and no `spring.main.banner-mode`,
     Spring Boot 3.5 turns the banner off, to keep stdout pure JSON. Each Deployment sets
     `SPRING_MAIN_BANNER_MODE=console`, so it is printed at start-up as plain lines, as in a terminal; Alloy and Loki
     keep them as they are (no level), and the log panels show them as written.

Catasonarr (2026-11-21):

109. **Catasonarr**, a sixth app (`apps/catasonarr`, port **8086**, `https://catasonarr.catacumbas69.com`): a TV
     series manager in Spring Boot that does what Sonarr does and **speaks Sonarr's API v3**, so Prowlarr,
     qBittorrent, Transmission, Bazarr, Overseerr, Jellyseerr and Homarr work with it as they do with Sonarr. It runs
     on MicroShift with the other apps, keeps its data in MongoDB (`catasonarr_*`) and, **keeping it simple**, does
     its periodic work (RSS sync, searches, following the downloads, importing) inside its own pod with
     `@Scheduled`, not as tasks on Pulsar; **everything it does is an event on its one topic**,
     `catacumbas69/catasonarr/events`, which Cataudit stores through `audit-catasonarr` and any other app may read.
     **One replica**, 320 Mi / 640 Mi (512 Mi / 1 Gi since decision 148), with the OpenTelemetry agent. **Two ways in**: `/api/v3/**` takes Sonarr's API
     key (`X-Api-Key` or `?apikey=`), **the key of the Sonarr it replaces**, asked by `catasonarr-secret.sh` with
     `read -s`, so the clients only change the address; everything else logs in through **Dex** (client
     `catasonarr`, `dex-secret.sh clients`). `GET /api/v3/system/status` answers with Sonarr's fields, `appName`
     `Catasonarr` (`Sonarr` since decision 169) and as `version` the replaced Sonarr's (`4.0.20.0`), so the clients' version checks pass. Its own
     **UI in Catapulsar's style**. Series data from **TheTVDB and TMDB** (Sonarr's own metadata service is meant
     for Sonarr; decision 112 takes TVmaze instead of TheTVDB). **Torrents only** (Torznab through Prowlarr; qBittorrent and Transmission). Its release-name
     parser is **translated from Sonarr's**, so **the module is GPL-3.0** (`apps/catasonarr/LICENSE`); the rest of
     the repository is not affected. Sonarr keeps running next to it until Catasonarr does what is used, and
     Sonarr's database is imported. First phase: series and episodes, automatic downloads, import and rename,
     Calendar, Wanted and Queue, and those integrations. This change is the **skeleton**: the module, both logins,
     `system/status`, a page with the user and Sign out, the deployment and the scripts.

110. **Restarts delete the pod (Dex first).** Dex reads `dex/dex-config` only when it starts, so `dex-secret.sh`
     restarts it after writing the configuration. `oc rollout restart` adds the `kubectl.kubernetes.io/restartedAt`
     annotation to the Deployment, and the Application `dex` has `selfHeal`: ArgoCD removed it and the new pod was
     killed, so Dex kept the old configuration and refused the new client `catasonarr` ("Invalid client_id
     provided"). The script deletes the pod instead (`-l app.kubernetes.io/name=dex`): the Deployment, unchanged,
     makes a new one and ArgoCD has nothing to undo. The login is down for a few seconds each time, accepted (one
     replica, changes are rare). Teaching ArgoCD to ignore the annotation was the other way, not taken. **The same
     everywhere a pod is restarted by hand or by a script**: mongo-express (`mongo-admin.sh`, `app=mongo-express`),
     argocd-server (`app.kubernetes.io/name=argocd-server`), the Pulsar broker (`app=pulsar`) and the MongoDB
     operator (`name=mongodb-kubernetes-operator`). Catacumbas69's own apps keep `rollout restart` (no downtime):
     their Applications sync by hand, without `selfHeal`, so nothing undoes it.

111. **Catavigia watches Catasonarr.** `service.down` (critical, same debounce) reads Catasonarr's readiness too, as
     for the other four apps. Its URL comes only from `CATASONARR_URL` (default `http://catasonarr:8086`, in
     Catavigia's ConfigMap), like Catapulsar's: it is not in Catapulsar's Settings → Connections. In the list of
     watched apps it comes after Catametricas and before Catapulsar, the start order.

112. **Catasonarr phase 1: series and episodes.** What Sonarr's clients and its own page need to keep series:
     `/api/v3/series` (list, lookup, add, edit, delete), `episode` (list, edit, monitor), `rootfolder`,
     `qualityprofile`, `qualitydefinition`, `customformat`, `tag`, `command`, `language` and `languageprofile`,
     with Sonarr 4's fields and ids (integers, from counters in `catasonarr_sequences`), so Overseerr and Jellyseerr
     add series as they do in Sonarr. Translated from Sonarr's own code (GPL, decision 109): the monitoring rules
     when a series is added (`EpisodeMonitoredService`), the folder names (`FileNameBuilder`), the default
     qualities, sizes and the six default profiles. **Series data from TVmaze** (free, no key; CC BY-SA, credited in
     the page's footer), not TheTVDB, which asks to be paid for: TVmaze finds series by TheTVDB's id, which the
     clients send, and gives episodes, specials (season 0, numbered by air date) and other titles; calls are spaced
     (at most 20 every 10 s, TVmaze's limit). **TMDB helps** when its API Read Access Token is in the Secret
     `catasonarr-tmdb` (`catasonarr-secret.sh tmdb`, asked with `read -s`): the poster, fan art and banner, and the
     summary in pt-PT; without the token, or when TMDB fails, TVmaze's stay. Pictures are TVmaze's and TMDB's URLs,
     not copies. **Refresh every 12 hours** (`@Scheduled`, the first 10 minutes after start, as Sonarr): only the
     series TVmaze changed in the last week, or not refreshed for a week; episodes are replaced, added or removed,
     and the monitoring kept; `RefreshSeries` does it by hand. **The NAS as Sonarr mounts it**: `/data` is
     `192.168.86.50:/volume1/Media` and `/downloads` `192.168.86.50:/volumeUSB4/usbshare`, static NFS volumes
     (Retain), and the pod runs as **user and group 1000**, as Sonarr's PUID/PGID, through its own service account
     with the SCC `nonroot-v2`; so the root folders and the series' paths are the same as Sonarr's. **Root folders
     are configurable** (page and API, with Sonarr's checks). **Delete with `deleteFiles=true` deletes the series'
     folder**, as Sonarr, and only inside a root folder; while Sonarr runs next to it on the same NAS, that is
     Sonarr's folder too. **Everything about quality comes from Sonarr's database**: `catasonarr-import-sonarr.sh`
     runs on the Mac on a copy of `sonarr.db` (only read, with macOS's `sqlite3`), and sends the definitions,
     custom formats, profiles and the folder naming to `POST /api/v3/catasonarr/import/sonarr-quality` (not part of
     Sonarr's API) with the API key; Sonarr's ids are kept, so the series imported later point at the same
     profiles. **Commands** are kept 7 days and run one at a time on a virtual thread; until phase 2, the searches
     (`SeriesSearch`, `SeasonSearch`, `EpisodeSearch`, `MissingEpisodeSearch`) and `RescanSeries` are accepted,
     recorded and end *unsuccessful* ("Catasonarr does not search yet"), so adding a series with "search on add"
     works for the clients. The **page** (series, add, detail with seasons and episodes, settings) calls the same
     `/api/v3` with the Dex session: `/api/v3` takes the API key when a request carries one (`X-Api-Key` or
     `?apikey=`), and the session, with CSRF, when it does not. Every change is an event
     (`com.catacumbas69.catasonarr.<series|episode|rootfolder|qualityprofile|qualitydefinition|customformat|tag|command|import>.<action>.v1`).
     The page's HTML, CSS and JavaScript are linted and formatted in `mvn verify` as Catapulsar's (G-22 closed).

113. **The alert brings the app's page.** A `service.down` alert's details carry `pageUrl`, the public address of
     the app's own page, when Catavigia has one for that app (`catavigia.apps.page-urls.<app>`; Catasonarr's is
     `CATASONARR_PAGE_URL`, default `https://catasonarr.catacumbas69.com`, in Catavigia's ConfigMap). Catapulsar's
     action button then reads **Open <app>** and opens that address in a new tab (`noopener`), instead of Settings →
     Connections, where Catasonarr is not. **Catapulsar knows no app by name**: a new app gets the button with one
     line of Catavigia's configuration, and none in Catapulsar. Catavigia keeps the address, not the app, because
     a down app may not answer. Only `http://` and `https://` count, in both. The other apps have none for now:
     their button still opens Connections, where their URL is changed.

114. **Browse for folders.** Catasonarr answers Sonarr's `GET /api/v3/filesystem` (`path`, `includeFiles`,
     `allowFoldersWithoutTrailingSlashes`) and `GET /api/v3/filesystem/type`, translated from Sonarr's
     `FileSystemLookupService`: what is typed up to its last `/` is the folder listed, folders end with `/`, and
     **the whole file system of the pod** can be browsed, as in Sonarr (reads only; behind the API key or the Dex
     session like the rest of `/api/v3`). **Hidden**: Sonarr's list of system folders (Synology's `#recycle` and
     `@eaDir`, QNAP's, macOS' and Windows') and every name that starts with a dot; the same names are left out of a
     root folder's unmapped folders. The page's root folder field has **both**: a **Browse…** button that opens a
     window of folders (click to go in, `..` to go up, Select puts the folder in the field) and suggestions of the
     folders below what is typed. Sonarr's `/filesystem/mediafiles` comes with the import of downloads (phase 3).

115. **Import library, and Catasonarr's own look.** **Import library** (`#/import`) does what Sonarr's Library
     Import does: a root folder's folders that are no series yet are listed at once and matched in TVmaze one after
     another, through `series/lookup`, which now reads a folder's name (`FolderTerm`): an id in it wins
     (`{tvdb-79168}`, `[tvdbid-…]`, `{imdb-tt…}`), otherwise the title, with the year at its end (`The Office
     (2005)`) putting that year's series first. Each row can take another result or search again; a bar sets the
     monitoring and the quality profile of every row, and each row can change them. Ticked rows are added one by one
     with `POST /api/v3/series` and the folder's own path, without searching. Searches stop when the page changes.
     **Refresh** reads the folders on the NAS again: folders imported since (here or by a client) leave, new ones
     come in and are searched, and the rows already listed keep their match and choices without asking TVmaze again.
     **The look**: lavender greys, light grey rounded cards with soft shadows, pills in the top bar and one deep
     violet accent (buttons, progress, the word in the top bar), different from Catapulsar's dark one; only the
     **logo** keeps its colours (cyan, violet, pink, amber) on light lavender. The logo joins the three ideas asked
     for: Catapulsar's pulse runs into an old TV whose screen is a sonar, its echo a play button, with sonar waves
     above and episodes stacked behind; the word **catasonarr**, "cata" light and "sonarr" in the colours, has a
     sonar for its "o".
     `catasonarr-icon.svg` (top bar, tab; `favicon.png` and `apple-touch-icon.png` from it) and `catasonarr-logo.svg`
     (an empty library), letters as outlines of Poppins (OFL), so they look the same everywhere. *The look and the
     symbol were replaced by decision 125.*

116. **Seerr on meloes, talking to Catasonarr.** Seerr (the merge of Overseerr and Jellyseerr, official image
     `ghcr.io/seerr-team/seerr`, pinned) takes the requests, with its **own login through Plex accounts** (no Dex in
     front, so the family signs in as always), at `https://seerr.catacumbas69.com`. **Plain manifests with
     kustomize** (`microshift/apps/media/seerr`), ArgoCD Application `seerr` with manual Sync, in a **shared
     namespace `media`** for the media apps that leave K3s. One replica, `Recreate`; **SQLite in `/app/config` on a
     5 Gi volume on meloes' disk** (topolvm; SQLite on NFS can corrupt). It runs as the image's `node` user (UID
     1000) through its own service account with the SCC `nonroot-v2`. It reaches Catasonarr **through its Route**
     (`https://catasonarr.catacumbas69.com`, port 443, SSL) with Sonarr's API key, trusting our CA through
     `NODE_EXTRA_CA_CERTS` and the ConfigMap `catacumbas69-ca`, which trust-manager now also writes in `media`.

117. **Catasonarr's paths ignore case, as Sonarr's.** Sonarr's routes are ASP.NET's, which match a path in any case,
     and its clients count on it: Seerr asks for `/api/v3/qualityProfile`, which Spring, matching case, answered
     with 404, so Seerr's *Test* said "Failed to connect to Sonarr". Spring MVC's path patterns are made
     case-insensitive for the whole app (`WebConfig`), and the two security chains match `/api/v3/` and `/api/` in
     any case too, so a path in another case never skips the API key.

118. **Catasonarr's pages update themselves.** A change shows at once on every open page, made there, by a client
     (Seerr) or by Catasonarr itself. Catasonarr's events are copied by a **system bridge `pages-catasonarr`**
     (registered by Catasonarr at start-up as it registers `audit-catasonarr`; subscription
     `cataponte-pages-catasonarr`) to its own topic **`catacumbas69/catasonarr/pages`**, which has a **message TTL
     of 1 hour** (a topic policy: Pulsar has no subscription expiration per topic, and one for the namespace would
     also reach the bridges' subscriptions on `events`). **Each replica** reads it with its own durable
     subscription `catasonarr-pages-<pod>` (`Exclusive`, from the newest message), so every replica tells its own
     pages everything; a subscription left behind by an old pod holds at most an hour of changes and stays listed,
     empty. A change older than a minute when read (after a restart) is acknowledged without telling anyone; every
     message is acknowledged. The pages listen on a **WebSocket `/api/v1/updates`** (behind the Dex session; pinged
     every 25 s; the Route keeps a tunnel open up to an hour) and connect again by themselves, drawing the page
     again after a reconnection. Series, a series' detail, Import library and Settings draw themselves again
     (keeping the scroll, the filter and what is being typed), and **every change is told** in a notice, those of
     the same 2 s together ("41 changes: 40 series refreshed, 1 episode monitored"). The subscription has
     **consumer control** (`catacommons.consumers.enabled=true`): it shows in Catapulsar's Consumers panel and can
     be paused there, without a DLQ. **Catapulsar and Catavigia no longer name the apps with consumers**: every
     minute they look for the namespaces with a `consumers` topic (`ConsumerApps` in catacommons), so Catasonarr,
     and any new app, is found on its own.

119. **Catasonarr's Settings show its connections.** At the top of Settings, **Connections**: Pulsar's addresses (admin
     API, broker, listener) and MongoDB's connection string **without its password** (`****`), with what it says (hosts,
     database, user, authentication database, replica set, TLS, direct connection), each with a **health check** that
     runs when the page opens and on *Check*: Pulsar's admin API answers with the broker's version, MongoDB answers
     `ping` and its version, with the time it took, or `DOWN` with why. Read-only: they change in the ConfigMap and the
     Secret `catacumbas69-apps-mongodb`; changing the database from the page was considered and dropped. Each also shows
     **the same from outside the cluster** (IntelliJ, Compass), by name through meloes' NodePorts (decision 87):
     `http://meloes:31080`, `pulsar://meloes:31650` (listener `external`) and
     `mongodb://<user>:****@meloes:32017/<database>?directConnection=true…` (the replica set's members are named for
     inside the cluster); Catasonarr itself keeps the cluster's names, which need no router, TLS or home DNS and carry
     Pulsar's and MongoDB's own protocols, which the Routes do not. Catasonarr's own `GET /api/v1/connections`,
     `/pulsar/health` and `/mongodb/health`, behind the Dex session (Sonarr's API key does not reach them). The section
     shows even with MongoDB down; the rest of the page then says it was not loaded.

120. **Small things around Catasonarr, before phase 2.** (a) **Sonarr's queue, empty**: `GET /api/v3/queue` (an
     empty page, Sonarr's `PagingResource`, sorted by `timeleft` unless asked otherwise), `/queue/details` (an empty
     list) and `/queue/status` (every count zero, no errors or warnings) answer until phase 3 brings the download
     clients; Seerr asked for the queue every minute and logged the 404 as an error. (b) **Seerr's logs in Loki**:
     Alloy takes the colours out of Seerr's lines (namespace `media`, app `seerr`) and makes its level the label
     `level`, **in capitals as our apps'** (`INFO`, `WARN`, `ERROR`, `DEBUG`), so one filter serves both, and what
     is between its second brackets (`Jobs`, `Server`, `Notifications`, …) the label `module`. (c) **The import from
     Sonarr takes only the backup's zip** (System → Backup → Backup Now, downloaded as it is): the script unzips
     just `sonarr.db` into a temporary folder, deleted at the end, and refuses anything that is not a zip with a
     `sonarr.db`; the copy by hand of `sonarr.db` and its WAL is gone.

121. **Every control of Catasonarr's page says what it does.** Every button, button-like link (the top bar, the
     series' cards, the links in empty pages), tick box and menu has a **tooltip** with what it does, in English as
     the page, from its `data-tip` (`tip` in `el()`). One tooltip of Catasonarr's own, in the page's colours: it
     shows half a second after the mouse rests on a control, or when the keyboard reaches it (not after a click),
     above it or below when there is no room, and goes with the mouse, a click, a scroll, Escape or another page;
     it is a popover, in the top layer, so it also shows over the folder browser, and the control points to it with
     `aria-describedby` while it shows. Only Catasonarr; the series' cards lose their browser `title`, as the
     tooltip has the title too.

122. **Catasonarr searches, downloads and imports, as Sonarr (phases 2 and 3 together).**
     (a) **Parser**: all of Sonarr 4.0.20's `Parser`, `QualityParser`, `LanguageParser` and `SceneChecker`,
     translated, with **Sonarr's own test cases** (1409, from its fixtures, in `src/test/resources/sonarr`). Sonarr's
     .NET regexes run on Java's engine through **`NetRegex`**: repeated groups keep every capture, names may repeat
     or hold `_`, look-behinds are bounded, .NET's character-class and Unicode names are translated.
     (b) **Indexers**: Torznab only (torrents), `/api/v3/indexer` as Sonarr's, so **Prowlarr, which stays on K3s,
     adds and updates them** (Prowlarr → Apps → Sonarr with Catasonarr's address and API key; Catasonarr's https
     Route may need Prowlarr's certificate validation off, or our CA). Catasonarr reaches Prowlarr and qBittorrent
     **by name over http** (`http://prowlarr.catacumbas69.com`, `http://qbittorrent.catacumbas69.com`). Capabilities
     cached a day; searches by TheTVDB/IMDb/TVmaze/TMDB ids, then by title; daily by date; anime by absolute number.
     (c) **Decisions**: Sonarr's rules: quality profile, cutoff and **custom format scores** (minimum, cutoff,
     upgrade), **size** from the quality definitions per minute, **minimum seeders**, **minimum age** (Sonarr applies
     it only to usenet; here to torrents too), maximum size, release profiles, **blocklist**, already in the queue,
     grabbed or imported, propers and repacks, delay profiles (held back as pending releases). Releases are ranked
     with Sonarr's comparer. **RSS sync every 15 minutes** (Settings; 0 turns it off, else at least 10); held-back
     releases are looked at again at each sync and dropped after 14 days. Searches: episode, season, series, missing,
     cutoff unmet; **search on add** as Sonarr (the folder is rescanned first, then missing, cutoff or both).
     (d) **Download clients**: **qBittorrent and Transmission**, `/api/v3/downloadclient` as Sonarr's, picked by the
     indexer's own client, then tags, then priority. **Catasonarr has its own category, `catasonarr`**: it only
     reads and touches its own torrents, so it runs next to Sonarr in the same clients. Torrents are added as
     magnets or .torrent files (the hash from the magnet or the `info` dictionary); a redirect to a magnet is caught.
     **Remote path mappings** as Sonarr's.
     (e) **Queue**: every minute each client's torrents in `catasonarr` are read and matched to their grab (or to a
     series by name). A **finished** download is **imported**: each video file is matched to its episodes, read with
     **ffprobe** (in the image: Alpine's `ffmpeg`) and judged by Sonarr's import rules (not a sample by its
     runtime, free space, an upgrade of the file there, not imported before, an episode title for 48 h when the
     format needs one, the same episodes as the file it replaces); accepted files are **moved** (not copied) into the
     series' folder under **Sonarr's file name** (`FileNameBuilder` translated: every token, the six multi-episode
     styles, titles shortened to 255 bytes), with their **subtitles and extras** (`srt,ass,ssa,sub,idx,nfo` by
     default, a subtitle keeping its language and tags); then the **torrent is removed from its client** with its
     data (it stops seeding; the client's *Remove completed*). A file replaced by an upgrade, or deleted from the
     page, goes to the **recycle bin `/data/.recycle`**, kept **7 days**. A **failed** download is recorded,
     **blocklisted**, removed and **searched again** (not when grabbed by hand, unless Settings say so). The queue
     is `/api/v3/queue` as Sonarr's (one item per episode, held-back releases too, remove with *blocklist* and
     *skip redownload*, grab a held-back one now); history (`/api/v3/history`, also *mark as failed*), blocklist and
     episode files (`/api/v3/episodefile`, with MediaInfo, for Bazarr) as Sonarr's.
     (f) **Rescan**: `RescanSeries` reads a series' folder: files that left are forgotten (and their episodes
     unmonitored when Settings say so), changed ones read again, new ones added where they are; nothing is done when
     the root folder is missing or empty, so a NAS not mounted never empties the library. Every series is rescanned
     after the 12-hourly refresh, and after `RefreshSeries`.
     (g) **Plex**: after an import Plex is asked to **scan the series' folder** (its TV libraries holding it, or all
     of them). The address, the switch and a path mapping are in Settings → Plex; the **token** is in the Secret
     `catasonarr-plex` (`catasonarr-secret.sh plex`, asked with `read -s`), never in MongoDB or on the page.
     *The token's place was replaced by decision 126: signed in from the page, kept in MongoDB.*
     (h) **Secrets**: the clients' passwords and the indexers' API keys are kept in MongoDB, as Sonarr keeps them in
     its database, and the API shows them as `********` (sent back unchanged, they are kept); never in events.
     (i) **Import from Sonarr**: the script also brings Sonarr's general settings (not the recycle bin), its
     **qBittorrent and Transmission clients with their passwords** (the category becomes `catasonarr`; a host inside
     K3s becomes its name in `catacumbas69.com`, port 80, http), release and delay profiles, remote path mappings, the
     episode naming and the tags they use (matched by label); `POST /api/v3/catasonarr/import/sonarr`.
     (j) **Page**: **Activity** (Queue, History, Blocklist), the **interactive search** of an episode or a season
     (every release, its score and why it was rejected; any can be grabbed), a series' files with search buttons,
     and Settings in sections: General, Indexers (and RSS), Download clients (and finished/failed downloads),
     Profiles (release, delay, remote path mappings), Media management (naming, recycle bin, extras) and Plex; every
     control with its tooltip (decision 121).

123. **Catasonarr's API key in Settings.** Settings → General has an **API key** section, as Sonarr's: the key of the
     API v3 (the one of the Sonarr it replaces, Secret `catasonarr-api-key`) shown as dots, with **Show** (and *Hide*)
     and **Copy** (to the clipboard, without showing it). The page reads it only when asked, from Catasonarr's own
     `GET /api/v1/apikey`, which answers **only through the Dex session**: under `/api/v1`, the API key itself never
     reaches it (the key's chain covers `/api/v3` only), so a client holding the key cannot read it back. The answer
     is never cached (`Cache-Control: no-store`), and every read is an event `apikey.revealed` with who read it,
     never the key. **Copy** writes to the clipboard during the click itself, with a `ClipboardItem` whose text
     follows when Catasonarr answers: Safari refuses a write made after waiting for the answer ("not allowed by the
     user agent").

124. **Prowlarr's app test.** Prowlarr's *Test* of a Sonarr app reads `GET /api/v3/indexer/schema` and looks up **both**
     a `Newznab` and a `Torznab` entry, then sends a Newznab (usenet) test indexer to `POST /api/v3/indexer/test`;
     with Torznab only, the test failed with "Sequence contains no matching element". So the schema lists **Newznab
     too**, with Sonarr's fields (`baseUrl`, `apiPath`, `apiKey`, `categories`, `animeCategories`,
     `animeStandardFormatSearch`, `additionalParameters`, `multiLanguages`, `failDownloads`; protocol `usenet`), and a
     Newznab indexer sent to `/test` **passes untested** (for now: no usenet indexers are in Prowlarr). Adding or
     changing a Newznab indexer is still refused (`400`, "Catasonarr only takes Torznab indexers"), as Catasonarr is
     torrents only (decision 122); Newznab is not a download client either. The same test then reads Sonarr's
     header **`X-Application-Version`** from the answer ("Failed to fetch Sonarr version" without it), so every
     answer of Catasonarr carries it, with the Sonarr version it reports (`catasonarr.compat.version`, 4.0.20.0).
     An indexer's settings keep Sonarr's field names, some with a dot (`seedCriteria.seedRatio`), which Spring Data
     refuses as a map key in MongoDB: the dot is kept as `．` (U+FF0E, the full-width full stop) and read back as a
     dot (`MongoMapKeysConfig`), so the code and the API keep Sonarr's names.

125. **Catasonarr looks like Seerr.** The page takes **Seerr's look**, so the two read as one family: **dark greys**
     (page `#111827`, side bar, cards and fields in the greys above it) with one **indigo** accent (buttons, the
     selected page, focus), the active page in an indigo-to-violet gradient. **Side bar** on the left with the
     symbol, the word in white (`cata` light, `sonarr` bold) and the pages with their
     icons; on a phone (up to 768 px) it becomes a **bar of icons at the bottom**, and the symbol goes to the top
     bar, which keeps the user (an initial in a circle) and *Sign out*. **Series** are posters as Seerr's title
     cards: *On air* or *Ended* at the top left, a green tick when every episode is on the NAS (amber when some
     are), a thin progress line at the bottom, and on hover (or always, at the bottom, on a touch screen) the
     year, network, title and episodes. **A series' page** sits over its **fanart** (TMDB), fading into the page,
     with the poster, a big title, its facts as pills and the overview. **Inter** (OFL, `fonts/OFL.txt`) is served
     by Catasonarr itself (`fonts/*.woff2`, Latin and Latin Extended), so no request leaves the page. The
     **symbol** is simpler and round: an indigo-to-violet-to-pink circle with a shine at the top left, and the
     three ideas of decision 115 in one drawing: a screen with a play button, in black, in front of a TV with its
     antenna, in dark grey, stacked as episodes. `catasonarr-icon.svg` (side bar, tab, the empty library), with
     `favicon.png` and `apple-touch-icon.png` (on the page's grey) drawn from it; `catasonarr-logo.svg` (Poppins) is
     gone.

126. **Signing in to Plex from the page.** Settings → Plex has **Authenticate with Plex.tv**, as Sonarr's Plex
     connection: Catasonarr asks plex.tv for a **strong PIN** (`POST /api/v2/pins?strong=true`, with its own client
     identifier, made once, and the product `Catasonarr`); the page opens **plex.tv's sign-in** for it in a new
     window (opened during the click, so no pop-up blocker stops it) and asks Catasonarr every 2 s, for up to
     5 minutes, whether it ended; Catasonarr asks plex.tv (`GET /api/v2/pins/{id}`) and, once the PIN carries a token,
     **keeps it in MongoDB** (`catasonarr_plex`, apart from the settings, so no settings answer can carry it), the
     window closes and the page says so. As the clients' passwords and the indexers' keys (decision 122 (h)), the
     token is **never shown, logged or put in events**; signing in is an event `plex.authenticated` with who, without
     it. Its endpoints are Catasonarr's own, `POST /api/v1/plex/auth` and `GET /api/v1/plex/auth/{id}`, **only
     through the Dex session** (under `/api/v1`, the API key never reaches them). This replaces decision 122 (g)'s
     Secret: `catasonarr-plex`, `CATASONARR_PLEX_TOKEN` and `catasonarr-secret.sh plex` are gone. Plex's address is
     best a name in `catacumbas69.com` (`http://plex.catacumbas69.com:32400`): a one-word name does not resolve
     inside the pod.

127. **Small things on Catasonarr's page.** (a) **Not answering**: when a call gets the router's page instead of data
     (Catasonarr restarting after a deploy: 502 to 504, or HTML) or no answer at all, the page shows a **card**
     ("Catasonarr is not answering: it may be restarting after a deploy, or meloes is out of reach") that **tries
     again every 5 s** by itself, with *Try again*; any other error shows its message in the same card, with *Try
     again* only; never a raw "JSON Parse error". (b) **Version**: Catasonarr's own (`0.1.0-SNAPSHOT`, its build time
     in the tooltip) at the **bottom of the side bar**, as Seerr's, and in Settings → General → About on a phone,
     from `GET /api/v1/version` (the jar's `build-info`; `dev` from the IDE). Not Sonarr's version, which
     `/api/v3/system/status` reports to Sonarr's clients. (c) **The filter stays**: the filter of Series, the search
     of Add series, the bar of Import library and the tabs of Settings and Activity stay under the top bar while the
     page scrolls.

128. **A fast Series page.** With 565 series the page was slow for three reasons, each answered: (a) **Pictures**: TMDB's
     posters came at their original size (often 1 to 3 MB each). Catasonarr now **keeps each series' poster
     (500 px wide) and fanart (1280 px)**, as Sonarr's `MediaCover`: downloaded once (TMDB's `w500`/`w1280` size, made
     smaller with Java's ImageIO, JPEG 85%), kept on the **PVC `catasonarr-mediacover`** (10 Gi, `topolvm`, meloes'
     own disk; `CATASONARR_MEDIA_COVER_PATH=/mediacover`) as `<id>/poster.jpg` with the address it came from beside
     it, and served at **`/MediaCover/<id>/poster.jpg`** (Dex session) for a year (`private, immutable`), the page
     adding `?v=` with a mark of the source, so a new picture is a new address. A picture missing is downloaded when
     asked for; when Catasonarr starts the missing ones are downloaded in the background, four at a time. **Refresh
     all** (and a series' refresh) downloads again only the pictures whose address changed; **Force refresh all**
     (`RefreshSeries` with `forceMediaCovers: true`, after asking) also deletes every picture kept and downloads them
     all again. A series deleted takes its pictures with it. Series not in the library (Add series, Import library)
     show TMDB's smaller sizes (`w342`, `w185`). (b) **Statistics**: counted in **one pass** over the episode files
     and one over the episodes, reading only the fields counted, with the episodes that have a file in a hash set (the
     aggregation before compared each episode with a list of every episode with a file). (c) **The list of series is
     kept in memory** (`SeriesListCache`): made when Catasonarr starts, made again in the background after a change to
     series, episodes, their files or an import (every event is also told inside Catasonarr), and every 10 minutes;
     a change while it is made is never lost. **The page keeps the last list in the browser** (`localStorage`, only
     the fields of the cards) and shows it at once, then replaces it with Catasonarr's answer; a change reads again
     only the series it is about and redraws its card, not the whole list; the browser lays out only the cards near
     the screen (`content-visibility`).

129. **Loading and errors on Catasonarr's page.** (a) **Loading**: the Series page shows the **grid's shape** (the
     filter and the cards in grey) with a **shine** passing over it; the other pages show **the symbol beating**
     softly with "Loading…"; no animation when the system asks for reduced motion. (b) **Errors**: every answer of
     Catasonarr carries its **OpenTelemetry trace id** in `X-Trace-Id` (`TraceIdFilter`, the `opentelemetry-api`
     the pod's agent fills; none from the IDE). A page that did not load shows, below the message (decision 127),
     **when** (here and in UTC), the **request** (method and path), the **answer's code** (or none) and the **trace
     id**, with **Copy details** and, when there is a trace id, **Open in Grafana**: Grafana's Explore on that trace
     in Tempo (`catasonarr.grafana-url`, `https://grafana.microshift.catacumbas69.com`, given to the page by
     `GET /api/v1/version`), from where its logs in Loki are one click away. When the router answers instead of
     Catasonarr (restarting) there is no trace id: the time and the request say when to look in the logs.

130. **Catasonarr's calendar.** (a) **API**: Sonarr's `GET /api/v3/calendar?start&end&unmonitored&includeSeries`
     (Homarr's calendar reads it; dates or moments, by default today and the next two days, at most 400 days), only
     monitored episodes of monitored series unless `unmonitored=true`, by air time (index `episodes_air`). (b) **The
     page** `#/calendar` (*Calendar* in the side bar): **Month** (six weeks from a Monday), **Week** (a column a day)
     and **Agenda** (four weeks from the day, the days with episodes); ‹ Today ›; the view and *Unmonitored* kept in
     the browser; a phone starts on the agenda, a computer on the month. Each episode is coloured by its state:
     **downloaded** green, **missing** red, **on air** amber, **upcoming** purple, **unmonitored** grey; a click opens
     its series. (c) **The look**: each day shows its series' **posters** faintly behind it; with the pointer on a day
     the posters light up and pass by slowly, a shine sweeps over it, the day lifts and the others step back, and a
     **hover card** opens beside it where the day's posters **fan out** and its episodes come in one after the other
     (time, network, state); week cards and agenda rows lift and their poster grows. No animation when the system
     asks for reduced motion. The page is drawn again when series, episodes or files change. (d) **iCal feed**:
     `GET /feed/v3/calendar/Catasonarr.ics?token=` (Sonarr's path), RFC 5545 (escaped and folded lines), each episode
     an event at its air time for its runtime, from 7 days ago to 28 ahead (`pastDays`, `futureDays`,
     `unmonitored`). It needs no login (a calendar app cannot sign in to Dex) but its **own token** (`catasonarr_calendar`,
     made the first time, compared in constant time; never the API key). *iCal feed* in the page shows the address
     (`GET /api/v1/calendar/feed`, Dex session) with *Copy*, *Open in calendar app* (`webcal:`) and *Renew*
     (`POST /api/v1/calendar/feed/renew`, an event), which turns the old address off. It answers only on the home
     network, so Google Calendar (which reads it from Google's servers) cannot use it.

131. **Searches that end, and indexers that failed.** (a) **The router waited 30 s** (its default) while the
     interactive search waited for every indexer (up to 100 s a page): with one slow indexer the page never got
     its answer. The Route now waits **5 min** (`haproxy.router.openshift.io/timeout`). (b) **The interactive search
     waits at most 45 s** in all (`catasonarr.search.interactive-limit`), decides on what came by then and, through
     Catasonarr's own `GET /api/v1/release` (the releases as Sonarr's, and `indexers`), says how each indexer
     answered: how many releases, failed and why, did not answer in time, or not asked. The page counts the seconds
     while it waits. An indexer cut off by the limit is not counted as a failure. (c) **An indexer that fails is left
     out** of the searches and the RSS sync for a while that grows with each failure in a row, as Sonarr's
     `IndexerStatus` (1 min, 5, 10, 15, 30 min, 1 h, 2, 4, 8, 12 h, then a day); when Prowlarr answers "Indexer is
     disabled till …" (in its pod's time zone, `catasonarr.indexers.prowlarr-time-zone`), at least that long, at most
     a day. A success, or a test that passes (*Test*, *Test all*), forgets it. Kept in `catasonarr_indexerstatus` and
     in Sonarr's `GET /api/v3/indexerstatus`; Settings → Indexers says which are left out, until when and why. (d)
     **qBittorrent's login**: qBittorrent 5 answers `204` without a body (not `Ok.`) and names its cookie
     `QBT_SID_<port>`, so every login was refused; both are now accepted, and a refusal says why: wrong user or
     password (`Fails.`, or 401 from qBittorrent 5, which also answers 401 to host header validation and CSRF
     protection), or the address banned after failed logins (403), with qBittorrent's own words. The clients' calls
     go as HTTP/1.1, as curl's and the browsers' (no h2c upgrade through Traefik), with the `Referer` only. The session is kept per address
     and user (a client being tested has no id yet), and logged in again once on a 401 or 403. (e) A **toast** is a popover, in the top layer, so it
     shows above a dialog; a provider's dialog also shows its test's answer next to its buttons. (f) On the
     calendar, only a day with episodes makes the others step back. (g) **Test all** tests every indexer at once
     (one after the other took minutes, with no sign of life) and writes each one's answer under its name.

132. **Jackett, read by Catasonarr itself.** Prowlarr's "Jackett all" indexer answered 404 or 500, so Catasonarr
     reads Jackett directly, as Prowlarr's full sync: every indexer configured in Jackett that searches TV is kept as
     a Torznab indexer "<title> (Jackett)" (`{address}/api/v2.0/indexers/<id>/results/torznab`, Jackett's API key,
     its TV categories 5000 to 5999 and anime 5070 from its capabilities, minimum seeders 1, priority 25, marked by
     the setting `jackettId`), read from Jackett's "all" feed (`t=indexers&configured=true`). Those no longer in
     Jackett are deleted and changes made to them here are put back, every hour and on each save; turning it off
     deletes them. Settings → Indexers → **Jackett**: the address (with Jackett's base path; not filled in by
     default), the API key (never shown, `********` keeps it; **Get API key from Jackett** reads it from
     `/api/v2.0/server/config` when Jackett has no admin password, and keeps it at once), **Sync Jackett's indexers**,
     **Test** (how many of Jackett's indexers search TV), **Sync now**, and the last sync's time and result. Kept in
     `catasonarr_jackett`; Catasonarr's own `/api/v1/jackett` (`GET`, `PUT`, `POST /apikey`, `/test`, `/sync`),
     through the Dex session only. The key is never in an answer, a log or an event (an invalid address is not
     echoed, as it may carry the key). Prowlarr's "Jackett all" indexer is to be deleted in Prowlarr.

133. **A search followed while it runs, and the day card.** (a) The page starts the interactive search with
     `POST /api/v1/release/search` (Catasonarr's own; it answers at once with the search's `id`) and reads it every
     0.7 s with `GET /api/v1/release/search/{id}`: each indexer **searching**, answered (how many releases, in how
     many seconds), failed (why) or not asked, the seconds gone, and the releases once done. **Stop waiting**
     (`POST …/{id}/stop`, also sent when the dialog is closed) decides on what came. The searches are kept 30 min.
     Each indexer's answer carries how long it took (`millis`), here and in the summary. (b) **Only the indexers
     that work are asked**: one whose test fails (*Test*, *Test all*) is left out at least an hour, as one that
     failed in a search (decision 131); a test that passes brings it back. (c) **The day card**: a click on a day
     of the month that has episodes (or on its "+N more") opens, beside it and without leaving the month, a card
     with all of them (poster, time, series, number and title, network, state); a click on one opens its series;
     it closes with a click elsewhere, Esc or a scroll, and the hover card is not shown while it is open. (d)
     **qBittorrent 5's session cookie** is `QBT_SID_<port>`: Catasonarr looked for `SID=` in it and found none
     ("accepted the login but gave no session cookie"); a cookie named `SID` or starting with `QBT_SID` is now the
     session.

134. **Each indexer's health.** (a) **A test is kept**: its result, its time, and when the indexer may be asked,
     in `catasonarr_indexerstatus` (`lastTest`, `lastTestPassed`, `lastTestMessage`, `disabledTill`). When it
     passes, at once; when it fails, **when Prowlarr said it disabled it** ("Indexer is disabled till …", exactly
     that), else in an hour (`IndexerHealthService.TEST_FAILED`). Only a new test (*Test*, *Test all*) changes the
     test's result; a search that fails still leaves the indexer out a while (decision 131), and one that answers
     ends that, keeping the test. (b) **A new indexer is tested within a minute** (added by Prowlarr, by the Jackett
     sync or by hand), so its health is known before a search. (c) **Settings → Indexers** shows under each name
     its last test (✓ passed, or ✗ failed and why, with the time; or "Not tested yet") and, while it is left out,
     until when and why; *Test all* draws the list again with the new results. Sonarr's `/api/v3/indexerstatus`
     carries the test's fields. (d) **Jackett's errors**: its controller was outside the package the error handler
     covers, so a refusal (no API key, Jackett unreachable) showed as "500 Internal Server Error"; it is now in
     `controller` and says why. (e) **The release table's headings** stay at the top while its releases scroll.

135. **Why no download client.** A grab picks the client as Sonarr (the indexer's own client if it has one, else
     the enabled clients whose tags fit the series, else those without tags, by priority). When none fits, the
     answer said only "No download client is available"; it now says why: no client is on; the indexer's own
     client is off or gone; or the enabled clients have tags the series does not have (give the series one of
     them, or take the tags off a client).

136. **Only the indexers that passed their test.** The searches (interactive and automatic) and the RSS sync ask
     only the indexers whose **last test passed** and that no failure in a search keeps out
     (`IndexerStatusService.usable`). A new indexer is tested within a minute (decision 134); one whose test failed
     is **tested again when its time comes** (Prowlarr's "disabled till", or an hour), every minute's check, so it
     comes back by itself when it works again. The search dialog lists only the indexers asked; those not asked are
     counted ("N not asked, see Settings → Indexers"), where each one's last test says why.

137. **Downloads where they are, and a release table that sorts.** (a) **The series page** reads the download
     queue (`/api/v3/queue/details?seriesId=`) with its episodes: an episode in it shows, instead of *Missing*, where
     its download stands: *Downloading 45%* with a bar, *Queued* or *Paused in the client*, *Downloaded, to
     import*, *Import pending*, *Importing*, *Download failed*, *Download client unavailable*, or *Held back
     (delay profile)*; an episode with a file being replaced shows both. Every 10 s the badges are updated in place,
     and the page is drawn again when a download starts or ends. (b) **The calendar** reads the queue too: an
     episode in it is **Downloading**, in blue, with the same words in the hover card, the day card, the week and
     the agenda; it is drawn again when a grab or a download changes. (c) **The interactive search's table** sorts by
     any column (a click on its heading, again to reverse: age, release, indexer, size, seeders, quality by the
     profile's order, languages, score) and shows **only the approved releases** by default (the episode searched,
     a quality the profile wants, and every other rule; "Only approved" off shows them all with why they were
     rejected), with "N of M shown · K approved"; both choices are kept in the browser.

138. **One id for each flow** (rule EVT-9). (a) **catacommons**: `CloudEvent` has an optional last field
     `trackingid` (a CloudEvents extension attribute, `null` by default, left out of the JSON when `null`), set by
     `EventPublisher.publish(entity, action, subject, data, trackingId)`; a blank id is none. (b) **Cataudit**
     stores it as `trackingId` (index `trackingId_time`), filters by it exactly and sorts on the server by any
     column (`sort` = `time`, `app`, `event`, `subject`, `actor` or `trackingId`; `direction` = `asc` or `desc`;
     newest first by default, then by time). (c) **Catapulsar's audit** has a *Tracking id* filter and column (its
     first 8 characters; a click shows the whole flow, oldest first; the full id is in the row's details), every
     heading sorts (again to reverse), and the filters and headings stay fixed while the list scrolls. (d)
     **Catasonarr**: a search request starts a flow (`Flow`, kept per thread; every event published inside it
     carries its id): the commands `SeriesSearch`, `SeasonSearch`, `EpisodeSearch`, `MissingEpisodeSearch` and
     `CutoffUnmetEpisodeSearch` (`command.received` … `search.finished`), and each interactive search
     (`search.started` … `search.finished`; a grab from its results goes on in it). The RSS sync is not one
     flow: each release it grabs starts its own at the grab; a release held back keeps the flow it was held in
     and its grab goes on in it (decision 156). The grab
     keeps the id in its history (`trackingId` in the grab's data), so the download's events carry it after a
     restart too; a download added by hand, or grabbed before this, gets one of its own. A season pack is **one
     flow** that ends once for each of its episodes. The flow, in order: `release.grabbed`,
     `download.completed` (once, when the client says so), `download.importStarted` (each attempt),
     `episodefile.imported` (each file), `download.removed` (when the client removes imported downloads),
     `plex.scanRequested` (when Plex is set up; `outcome` `requested` or `failed`, in the background, so it may come
     a moment later), `download.imported`, and last **`episode.downloadFinished`** for each episode (`outcome`
     `imported`, or `notImported` when the release did not have it). A failed download ends with
     `download.failed` and `episode.downloadFinished` (`failed`); a download removed from the queue by hand, with
     `queue.removed` and `episode.downloadFinished` (`removed`). The search again after a failure is a new request,
     so a new flow, whose `search.started` names the failed one (`failedTrackingId`). A search that grabs nothing
     ends with its `search.finished` (no episode events). (e) **The subject** of a download flow's events is the
     series and its episodes (`Animal Control S05E09`, `… S05E09-E10` for several of one season, `… S04-S05` for
     several seasons); the release's title, the `downloadId` and the file's path are in the details.

139. **The activity sorts.** (a) Every column of the **queue** and the **blocklist** sorts in the browser (they come
     whole): a click on its heading, again to reverse; dates, quality and progress start with the highest, the rest
     A to Z (series by their sort title; episode by series, season and number; quality by Sonarr's weight, then the
     revision; time left soonest first). (b) **The history** is paged, so Catasonarr sorts it over every page
     (`GET /api/v3/history?sortKey=&sortDirection=`): MongoDB sorts `date`, `eventType` and `sourceTitle`; the
     series, the episode and the quality are sorted by Catasonarr from what each record keeps (only those fields
     are read), ties newest first; a new order goes back to page 1, whose buttons are now *Previous* and *Next*.
     *Details* and the buttons do not sort. (c) Each list's order is kept in the browser
     (`catasonarr.activity.v1`). (d) The tabs, the buttons and the headings stay under the top bar while a list
     scrolls (their height measured by the page, `--activity-head-h`). The queue waits for one reading at a time.

140. **The indexers in quarantine.** Settings → Indexers lists them in three tabs with their counts: **OK** (the last
     test passed and no failure leaves it out: the searches and the RSS sync ask them, decision 136),
     **Quarantine** (the last test failed, or a failure in a search leaves it out for a while) and **Untested** (new,
     tested within a minute). Each indexer goes by itself to the tab its health says each time the list is drawn
     (after a test, a change, or when the page is opened). In Quarantine each indexer has *Test* and the list has *Test
     quarantined* (each test kept by Catasonarr, `POST /api/v3/indexer/test`); one that passes goes back to OK. The
     page always opens on OK; a test or a change keeps the tab shown.

141. **Search missing.** A series' page has *Search missing* next to *Search monitored*, and in each monitored season
     next to *Search season*: `MissingEpisodeSearch` with `seriesId` and, for a season, Catasonarr's own
     `seasonNumber`. It searches the monitored episodes of monitored seasons already aired and without a file, as
     Sonarr (a season search where two or more of a season are missing, else an episode search), but **only what is
     missing is grabbed**, for every `MissingEpisodeSearch` (also the one after adding a series): a release is taken
     only when every episode in it is missing, so a season pack that would also replace a file on disk (an upgrade)
     is left out, and the missing episodes no approved release covers are then searched one by one. Nothing is
     searched on a schedule: the RSS sync stays the only automatic way in (as Sonarr).

142. **A faster activity, and the indexers' tabs.** (a) **Custom formats**: the formats were read from MongoDB for
     every record of every list (a page of 50 history records was 50 reads, the blocklist up to 500).
     `CustomFormatCalculator` now keeps them: read again after a change to a format (`customformat` events) and at
     most every minute in case one was changed another way (the names' formats are then forgotten if they differ).
     The formats of each name (history and blocklist records: title, quality, revision, languages, size and series)
     are kept too, the last 10 000, forgotten when a format or a series changes. (b) **The history's page** asks for
     `lightSeries=true` (Catasonarr's own): each series as `id`, `title` and `sortTitle` only, not Sonarr's whole
     series; each series' profile is read once per page; sorting by series reads only the series' titles. Sonarr's
     clients get the same answer as before. (c) **Indexes** `history_event` (`eventType`, `date` desc, `_id` desc)
     and `history_source` (`sourceTitle`, …) for those sorts. (d) **The queue and the blocklist** make each row once:
     a new order only moves them; their fixed head keeps the blur of the top bar (the look and the animations stay,
     whatever they cost). In the mock a sort of the queue takes 15–25 ms. (e) **Settings → Indexers** has
     the tabs OK, Quarantine, Untested, **Jackett** and **RSS and releases**; the tabs and the indexers' buttons
     (*Add Torznab*, *Test all*, *Test quarantined* while any is in quarantine, on every indexers' tab) stay under the
     top bar while the page scrolls; Jackett and the RSS settings are read only when their tab is opened.

143. **Each episode's Info.** In a series' page each episode has *Info* (before *Search*), a dialog with: **Episode**
     (number and title, absolute number, air date, run time, monitored, overview); **File**, when there is one (full
     path as Catasonarr sees it, with *Copy*; size, also in bytes; quality and whether it is below the profile's
     cutoff; languages; release group; release (scene) name; original name in the download, now also in
     `/api/v3/episodefile` as Catasonarr's own `originalFilePath`; custom formats with the score; release type; the
     episodes in a multi-episode file; when it was added); **Video** (codec, resolution, bit depth, dynamic range,
     frame rate, bitrate, scan, run time) and **Audio and subtitles** (codec and channels, bitrate, languages,
     streams, subtitles), as ffprobe read them; and **History**, the episode's last 10 events
     (`/api/v3/history?episodeId=`), read when the dialog opens.

144. **The history sorts at once.** (a) **Quality did not sort**: Spring Data keeps a nested record's `id` as `_id`,
     so a history record's quality is `quality.quality._id` in MongoDB; Catasonarr read `quality.quality.id`, found
     nothing, and every record had the same quality (left newest first). It now reads `_id` (and `id`, should it
     be there). (b) **Each sort asked Catasonarr again**, which showed as a hitch. While the history (or the event
     chosen) has **up to 2000 records**, the page reads it once (`pageSize=2000`, newest first) and sorts and pages
     it in the browser, as the queue: by the same keys as Catasonarr (series by sort title; episode by series, season
     and number; quality by Sonarr's weight then revision), ties newest first; in the mock a sort takes 20–30 ms. It
     is read again when the page is opened, the event filter changes, or a grab, an import, a failure or a blocklist
     change is told. (c) Beyond 2000, Catasonarr sorts over every page as before (decision 139), and the arrow moves
     at once while the rows shown fade (`reordering`) until the new order comes. (d) *Previous* and *Next* no longer
     go through the address bar: they draw the page again and go back to the top.

145. **Wanted.** (a) **API**, Sonarr's: `GET /api/v3/wanted/missing` (monitored episodes already aired, without a
     file, of monitored series) and `GET /api/v3/wanted/cutoff` (monitored episodes whose file has not met its
     profile's cutoff, quality or custom formats' score, as `CutoffUnmetEpisodeSearch` sees it; each with its
     `episodeFile`: quality, score, path), paged (`page`, `pageSize`), sorted over the whole list (`sortKey`
     `episodes.airDateUtc` by default, newest first; `series.sortTitle`, `episode`, `title`, `quality`;
     `sortDirection`), `monitored=false` for every episode, `includeSeries` and Catasonarr's own `lightSeries`.
     `WantedService` reads only ids for every episode and file (the files' episode ids; each aired episode's series;
     each file's series, episodes and quality), and the whole episode or file only for those wanted, a thousand at a
     time: reading them all whole overran the 320 Mi heap and the pod fell (503 from the router). A file's custom
     formats are worked out only when its quality met the cutoff and its profile scores formats; they are kept by
     `CustomFormatCalculator` under a small key (id, names, quality, size, series; the last 20 000), forgotten when a
     format or a series changes. (b) **Page**: *Wanted* in the menu, before *Activity*, with the tabs **Missing (N)** and **Cutoff
     unmet (M)**; columns Series, Episode, Title, Aired (and File, with the score in its tip), each sorting as the
     history's (in the browser up to 2000 episodes, else by Catasonarr; the order kept per tab); the tabs and the
     buttons stay in place while the list scrolls. A box on each row and *This page* choose episodes for **Search
     selected** (`EpisodeSearch`); **Search** and **Interactive…** on each; **Search all** (`MissingEpisodeSearch`
     or `CutoffUnmetEpisodeSearch`) asks first, with the count and that every episode is a search on every
     indexer. The other tab's count is read after the list is shown, one list at a time. **Unmonitored too** shows the
     others (quieter); *Search all* still searches only the monitored. The
     list is read again when a file, an episode or a series changes.

146. **A series' names.** (a) **Four names** are kept on each series (`titles`): **TVmaze's**, the **original**
     (TMDB's `original_name`; when it is not in the Latin alphabet, e.g. Japanese or Korean, its romanized form:
     TVmaze's name when Latin, else the English), the **Portuguese** (TMDB's pt-PT translation, else TVmaze's alias
     for Portugal) and the **English** (TMDB's en-US translation, else en-GB, else the original when the series is
     English). They come with the series' metadata (`/tv/{id}?append_to_response=translations`, one call); a name
     TMDB did not give this time (TMDB down) is kept from before, so a title never changes by itself. (b) **The name
     a series goes by** (`titleChoice`: `original`, `portuguese`, `english`, `tvmaze`) is **its title everywhere**:
     the pages, Sonarr's API (Seerr, Prowlarr, Bazarr) and, with a rename (decision 147), its folder and files. A
     **new series goes by its original name** (its folder too); a series added before keeps TVmaze's (`titleChoice`
     `null`) until changed. A name not known falls back to TVmaze's, and the page says so. (c) **The original
     stays visible**: in italics under the title on the series' page and on its card, and in the card's tip
     (`originalTitle`, Catasonarr's own in the series resource, with `titles` and `titleChoice`). The series' page
     has **Goes by**, a list of the four names (each with its value, or *not known*, or *not read yet* before the
     next refresh); choosing one saves it (`PUT /api/v3/series/{id}` with `titleChoice`). (d) **Found by every
     name**: the indexers are asked by title (when their ids find nothing) with the name it goes by, then the
     original, the English and TVmaze's, one after the other until one finds releases; a release's name is
     recognised by any of the four (`Library.byTitle`). **Add series** also asks TMDB (`/search/tv`, which knows the
     original names and the translations) when TMDB is on: up to five series TVmaze's search did not find, each read
     from TVmaze by TheTVDB's id.

147. **Rename, only when asked.** Nothing is renamed by itself; the user chooses when (Sonarr, while it runs on the
     same folders, loses what is renamed). (a) **Preview** (`GET /api/v1/rename?seriesIds=&seasonNumber=&titleChoice=`
     or `all=true`, Catasonarr's own; Sonarr's `GET /api/v3/rename?seriesId=&seasonNumber=` for the files): for each
     series, the name it would go by, warnings (a name not known, the names not read yet, renaming off), its folder
     now and after (from the series folder format with that name), and every file whose path the naming would
     change (season folder and name, as an import makes them). (b) **Rename…** on a series' page: the four names to
     choose from (**Read its names** refreshes the series when they are not known yet), *Move it* for the folder,
     every file with its old name struck through above the new one, each chosen or not; **Rename…** on each season:
     its files only. **Series → Rename…**: every series the naming (or one name chosen for all) would rename, each
     opened to see its folder and files, each chosen or not. **After the naming changes** in Settings → Media
     management (formats, folders, rename episodes, multi-episode style, illegal characters, colons) the page
     offers to show that list; it renames nothing. (c) **Commands** on the worker that touches the NAS (one at a
     time, never next to a rescan): Catasonarr's own `Rename` (`seriesId`, `titleChoice`, `moveFolder`, `files`),
     Sonarr's `RenameFiles` (`seriesId`, `files`) and `RenameSeries` (`seriesIds`). (d) **What it does**: moves the
     folder (refused when the new one exists; moved back if the series cannot be saved), keeps the name chosen and
     the new path on the series, renames each file (refused when it would leave the folder or overwrite another) and
     its **extras**, the files named as the video with something after (`name.en.srt`, Bazarr's subtitles, `.nfo`),
     removes season folders left empty, and keeps the new path on the file; the **release's name and the name in the
     download stay** (`sceneName`, `originalFilePath`), shown on the file's badge and in the episode's *Info*. A
     file that fails is logged and the others go on. (e) **Events**, one flow (rule EVT-9): `rename.started`,
     `series.updated`, `series.folderMoved`, `episodefile.renamed` (from, to, extras, release) for each file,
     `rename.finished` (renamed, failed, folder moved); Plex is asked to scan the folder before and after a move, or
     the folder after a rename.

148. **More memory for Catasonarr.** Opening Wanted ended the pod (`OutOfMemoryError: Java heap space`, 320 Mi heap
     of a 640 Mi limit, `-XX:+ExitOnOutOfMemoryError`), the router answering 503. Besides the lighter reads of
     decision 145, its memory goes to **512 Mi requested, 1 Gi limit**; the heap stays 50 % of the limit (~512 Mi).

149. **The Wanted from what is stored.** Decision 145 still worked every list out on each request (every file's
     custom formats, every episode's id): slow, and heavy on the heap. Now (a) **each episode keeps its file's id**
     (`episodeFileId`, 0 for none, as Sonarr's `EpisodeFileId`), and **each file its grade**: `cutoffNotMet` (below
     its series' profile's cutoff, by quality or by the custom formats' score, Sonarr's `CutoffNotMet`) and
     `customFormatScore`. (b) **Kept by the writes**: every save of a file (import, upgrade, rescan, rename) grades it
     (`FileGrades`) and points its episodes at it, those it no longer holds at none; deleting a file (or a series'
     files) leaves its episodes without one; a refresh from TVmaze updates only TVmaze's fields, never the
     monitoring or the file. (c) **Recalculated in the background** (`WantedRecalculator`, one thread, one series at
     a time) only for the series a change touches: a quality profile whose grading changed (not its name), a custom
     format a profile scores (its specifications changed, or it was deleted), a series given another profile, an
     import of profiles from Sonarr (every series). Only the files whose grade changed are written; **one event**
     `wanted.recalculated` per change (reason, series, files, how many changed and are below the cutoff, and those
     counts for each series), in the change's flow (rule EVT-9); imports and deletes keep their own events.
     (d) **Backfill at start**, when episodes or files lack the fields (the first start with this version): in the
     background, series by series, between `wanted.backfillStarted` (series, episodes, files) and
     `wanted.backfillFinished` (files, below the cutoff, episodes linked, seconds), or `wanted.backfillFailed`
     (tried again at the next start). Meanwhile the Wanted page says it is calculating, with the series done, and
     looks again every 4 s; an episode or a file written before this version reads as no file, not below the cutoff
     and a score of 0 until the backfill reaches it (the records take the missing fields as those, never `null`). (e) **Queries**: Missing is `episodeFileId = 0` and aired (index `episodes_wanted`:
     `episodeFileId`, `airDateUtc` descending); Cutoff unmet is the episodes of the files with `cutoffNotMet`
     (index `episodefiles_cutoff`: `cutoffNotMet`, `seriesId`); monitored only adds the episode's flag and the
     monitored series' ids. Sorted, skipped and limited by MongoDB by air date and by title; by series, episode or
     quality only the matching episodes' ids, numbers and dates are read and sorted in Catasonarr; then only the
     page's 50 episodes, series and files are read whole. (f) **Counts**: Catasonarr's own
     `GET /api/v3/wanted/count?monitored=` (missing, cutoff unmet, calculating, series done and in all) for the
     tabs' badges, two counts on the indexes. (g) **The page** pages only on the server, 50 at a time; the mode
     that read 2000 into the browser is gone.

150. **The settings in sub-tabs, and a quality profile editor.** (a) **Sub-tabs**, as Indexers' (decision 142):
     General → Connections | API key | About | Root folders | Tags; Download clients → Clients | Finished and failed;
     Profiles → Release profiles | Delay profiles | Remote path mappings; Media management → Episode naming |
     Importing | Quality profiles (the quality profiles leave General). Plex stays one page. The tabs, the sub-tabs
     and the section's buttons (Add…, Save) stay under the top bar while the page scrolls. Each page opens on the
     **sub-tab last used in that browser** (`localStorage`, `catasonarr.settings.v1`); Indexers still opens on OK
     (decision 140). About is no longer only for phones. (b) **Quality profiles**: each with its cutoff ("Upgrades
     until WEB 1080p" or "No upgrades"), the qualities it allows and how many series use it; **Add profile** (from
     Sonarr's schema), **Edit**, **Clone** ("… (copy)") and **Delete**, off while a series uses it (Catasonarr
     refuses it too). (c) **The editor**: name; *Upgrades allowed* and *Upgrade until* (the cutoff, among the
     qualities and groups allowed); the qualities **best first**, each ticked or not, moved with ▲▼, **grouped with
     the one below** (a Sonarr group, its qualities equal; its name editable) or **ungrouped**; the custom formats'
     *Minimum score*, *Upgrade until score*, *Minimum score increment* and each format's score. Saved through
     Sonarr's API (`PUT`/`POST /api/v3/qualityprofile`), which sends `qualityprofile.*`, and the Wanted's
     recalculation sends `wanted.recalculated` (decision 149). (d) **The series page** shows the profile with its
     cutoff: "HD-1080p · until WEB 1080p", or "· no upgrades".

151. **Custom formats, scores and the default profile.** Catasonarr must do all that Sonarr does without Sonarr; its
     import is only a start, to behave the same. (a) **An audit**, Sonarr screen by screen against Catasonarr, is a
     Sheet ("Catasonarr vs Sonarr — auditoria") with a state for each row (Tem, Parcial, Falta, Em curso, Por
     verificar, Não se aplica) and a priority Hugo chooses; what is missing is done in that order. (b) **Custom
     formats** in Media management → Custom formats, as Sonarr's Settings → Custom Formats: each with its conditions
     in a few words, whether it goes into file names and the points each profile gives it; **Add**, **Import
     JSON…** (Sonarr's Export or the TRaSH Guides, `fields` as an object or a list), and on each **Edit**,
     **Clone**, **Export** (the same JSON) and **Delete** (its points leave every profile). The editor: name,
     *Include in file names*, and the conditions, each with its kind, name, value, *Negate* and *Required*: Release
     Title and Release Group (a .NET regular expression), Language (with *Except*), Source, Resolution, Size (GB),
     Indexer Flag and Release Type, the selects with Sonarr's choices (`selectOptions` in each field). Catasonarr
     checks them as Sonarr does: a name, at least one condition, a known kind, each condition named, an
     expression that compiles, a size whose maximum is above its minimum. Through Sonarr's API
     (`/api/v3/customformat`), which sends `customformat.added`, `.updated` or `.deleted`; one a profile scores
     grades those profiles' files again (decision 149). (c) **Scores**: a file's score is the sum of the points its
     custom formats have in its series' profile; a **series' score** is its files' **lowest** and **average**, with
     a tooltip of how it comes about (the files by score, and the points the profile gives each format). Catasonarr's
     own `GET /api/v1/series/scores?seriesId=&profileId=&qualityId=` counts them in MongoDB (one group per series,
     score, quality and grade), with each series' files by quality and how many are below the cutoff. (d) **Series
     by profile and by quality**: in Quality profiles, a profile's *N series* opens its series with their scores and
     qualities; Media management → **Qualities** lists each quality with its files and series, and opens the series
     with files of it. Each list sorts by title, lowest score, lowest average or most below the cutoff. (e) **The
     series page** shows *On disk*: its score and its files by quality; each episode's file has its score beside its
     quality, with its custom formats and their points in the tooltip. (f) **The default profile** (★ in Quality
     profiles; `GET`/`PUT /api/v1/qualityprofile/default`, kept in `catasonarr_config`, `qualityprofile.defaultChanged`):
     the first profile until one is chosen; Add series and the library import start on it (another can be chosen); a
     series added through the API with no profile, or one that does not exist (Seerr), gets it; it cannot be deleted
     while it is the default. **Apply the default…** gives the series chosen on other profiles the default, after
     asking, through Sonarr's series editor (`PUT /api/v3/series/editor`: `seriesIds` with `qualityProfileId`,
     `monitored`, `seasonFolder`, `seriesType`, `monitorNewItems`; moving to another root folder, tags and deleting
     are refused until they are done): one `series.updated` per series, and their files graded again together, with
     one `wanted.recalculated`.

152. **The series profile, recyclarr.yml and catasonarr.yml.** Hugo's profile for series, from Plex on the Apple TV
     (direct play; the Denon passes Dolby Digital Plus Atmos, the Apple TV does not send TrueHD or DTS-HD) and a NAS
     short of space; films (Radarr) and a 4K favourites profile come later. (a) **"Séries 1080p"**: WEBDL-1080p,
     WEBRip-1080p and Bluray-1080p in **one group, the cutoff** (no upgrade between them; the own custom format
     **WEB**, Source Web or WebRip, gives WEB **+10**, so WEB wins when both are there); then HDTV-1080p; then
     WEBDL-720p, WEBRip-720p and Bluray-720p in one group; no Remux, no 2160p, no SD. Upgrades until the cutoff
     (score 0: a Bluray-1080p file meets it), not after. It is the default profile, applied to every series with
     *Apply the default…*. (b) **The wait**: the default delay profile waits **24 hours from the release's
     publication** (as Sonarr counts, not from the episode's air time), except the profile's best (*bypass if
     highest quality*: the 1080p group), so HDTV-1080p and 720p come only when no WEB or Bluray 1080p showed up.
     (c) **Sizes**: **45 MB per minute**, preferred and most, for every quality the profile allows (a 60-minute
     episode up to ~2.6 GB); the TRaSH Guides' minimums (10–17.1) but **15 for Bluray-1080p** (the guides' 50.4 is
     above 45); the qualities the profile does not use keep the guides' sizes, and those the guides do not size stay
     as they are. Media management → **Qualities** edits them now (minimum, preferred, maximum; empty is unlimited),
     through Sonarr's `PUT /api/v3/qualitydefinition/update` (`qualitydefinition.updated`). (d) **The cap on each
     episode**, Catasonarr's own (Sonarr has none; its *Maximum Size* weighs the whole release and stops season
     packs): **2 GB for episodes up to 45 minutes**, both editable in the profile's editor (*Size*), kept apart
     from Sonarr's profile in `catasonarr_profilelimits` so a client that replaces the profile (Recyclarr) keeps it
     (`GET`/`PUT /api/v1/qualityprofile/{id}/limits`, `qualityprofile.limitsChanged`). A release passes when its
     size divided by its episodes fits; specials and episodes of unknown length get the cap too; longer episodes
     have only the MB per minute. Rejection `episodeSizeCapExceeded`. (e) **recyclarr.yml**, Recyclarr's own
     format: `quality_definition` (the 14 qualities the guides size), `custom_formats` by `trash_id` with
     `assign_scores_to`, `quality_profiles` (every quality listed best first, `enabled: false` for those not
     wanted; `reset_unmatched_scores` except the own formats). **catasonarr.yml**, what Recyclarr does not cover:
     each profile's cap and whether it is the default, the delay profiles (tags by label), the sizes the guides do
     not have, and the own custom formats (no `trash_id`) with their conditions and scores. Export and import in
     Quality profiles (**Export YAML**, **Import YAML…**: pasted or from files, recyclarr.yml first) and in the
     API (`GET`/`POST /api/v1/profiles/recyclarr.yml` and `/catasonarr.yml`), with `profiles.exported`,
     `profiles.imported` (what changed and what was left out). **The export holds only what is Recyclarr's**: the
     profiles and custom formats marked so (*Recyclarr* / *local* in Quality profiles and Custom formats, a click
     changes it; `GET /api/v1/recyclarr/managed`, `PUT /api/v1/qualityprofile/{id}/recyclarr` and
     `/customformat/{id}/recyclarr`, kept by id in `catasonarr_config`, `recyclarr.marked` / `.unmarked`). A
     profile or format is marked by itself when Recyclarr creates or changes it through `/recyclarr`, or an import of
     recyclarr.yml does. recyclarr.yml takes the marked profiles, their custom formats with a `trash_id` and the
     marked formats; catasonarr.yml those profiles' own settings, their own custom formats, the delay profiles and the
     sizes the guides do not have. The profiles from Sonarr's import stay Catasonarr's only. The import does what Recyclarr's sync would for what
     Catasonarr supports: profiles by name, formats by `trash_id` or name; TRaSH Guides profiles by `trash_id`,
     `include`, `score_set` and `preferred_ratio` are left out with a warning. (f) **TRaSH Guides' ids**: each
     custom format may keep its `trash_id` (`trashId` in Sonarr's resource, Catasonarr's own; absent keeps it,
     empty clears it). **Match with TRaSH** (`POST /api/v1/customformat/trash/match`, `customformat.trashMatched`)
     gives one to each format without it whose name the guides have, case ignored; the full export does the same
     first. The guides' formats are read from GitHub (one call of the API lists the files, then each raw file) and
     kept a day in `catasonarr_trashformats` (`trash.fetched`, `trash.fetchFailed`). (g) **In the repository**: recyclarr.yml
     in Recyclarr's own app, `microshift/apps/media/recyclarr/`, with only "Séries 1080p" (Recyclarr leaves the
     other profiles as they are); catasonarr.yml in `microshift/apps/catacumbas69-apps/catasonarr/profiles/`. Each
     is a ConfigMap of its app, hashed, so a commit restarts that app: `catasonarr-profiles` mounted in Catasonarr
     (`CATASONARR_PROFILES_FILE`), `recyclarr-configs` in Recyclarr. Catasonarr does not mount recyclarr.yml
     (`CATASONARR_RECYCLARR_FILE` stays empty). Catasonarr **applies catasonarr.yml at start** when it changed since it was last
     applied whole (its hash in `catasonarr_config`); a profile it names that does not exist yet is applied as
     soon as one is added. (h) **Recyclarr 9**, a server since 9.0 (2026-11-27): **an app of its own**, ArgoCD
     Application `recyclarr`, in the namespace `media` beside Seerr (`ghcr.io/recyclarr/recyclarr:9`, state on a
     1 Gi PVC, the guides' clones in an emptyDir; `recyclarr-secret.sh` makes its API key and copies Catasonarr's
     into `media`), reaching Catasonarr at `catasonarr.catacumbas69-apps.svc.cluster.local:8086`, syncing **every
     Sunday at 04:17** (Lisbon) and by hand with `oc -n media exec deploy/recyclarr -- recyclarr sync`; its metrics
     through its own PodMonitor. Recyclarr refuses a
     service whose `system/status` does not say Sonarr, so it goes through **`/recyclarr/api/v3/...`**, Sonarr's
     API with the same key, where `appName` is `Sonarr`; every other client still sees Catasonarr (until decision
     169: `Sonarr` everywhere; the path stays, for System → Tasks). (i) **After
     each change in Settings** that a mounted file holds (on meloes only catasonarr.yml: the cap, the default, delay
     profiles, own custom formats), the page asks `GET /api/v1/profiles/changes`: each mounted file is compared,
     as YAML (comments and quotes do not count; named entries by name, their order counting), with the same file
     written again from Catasonarr for the profiles, formats, parts and entries it has; one that differs is shown
     with what differs and the new text to copy or download and commit (`profiles.repoFileDiffers`). Without the
     commit, Recyclarr's next sync, or Catasonarr's next start, undoes the change. A change recyclarr.yml holds
     (profiles, sizes, the guides' custom formats) is taken from **Export YAML**, whose recyclarr.yml replaces the
     one in Recyclarr's folder whole. (j) **`NetRegex` refuses unbalanced parentheses**, as .NET does: a group never
     closed (`(x265`) or a `)` without its `(` (`x265)`) was closed at the end, or cut the pattern there, without a
     word; now it is "Not enough )'s" / "Too many )'s", so a custom format with one is refused (decision 151's test
     expected it). Every pattern of the parser and every TRaSH Guides custom format still compiles. (k) **Edit…**
     on a series' page, as Sonarr's Edit: its quality profile (★ the default first), new seasons monitored or not,
     series type and season folders, through `PUT /api/v3/series/editor` (`series.updated`, and a new profile grades
     its files again: Wanted → Cutoff unmet). Nothing is searched for; the folder and tags stay as they are.
     (l) **What a file's score is made of**: a click on an episode file's score opens it
     (`GET /api/v1/episodefile/{id}/score`): the quality against the profile's cutoff (without upgrades, the worst
     quality allowed), the score against the one aimed for (*Upgrade until* score; without upgrades the minimum),
     the points it lacks, and the most in theory (every custom format with points above 0, though not all can come
     together); then each custom format it has, with its points and each condition ✓/✗ (Sonarr's rule: per kind,
     no required one fails and one holds), the ones with points it lacks, and the penalties it avoids; and the
     name the release titles were checked against (the release's, else the file's).

153. **What runs in the background: the badge and System → Tasks.** Hugo wants to see, always, when something runs
     in the background, what waits, what was done and what comes next; downloads stay in Activity. (a) **A run**
     (`catasonarr_taskruns`, kept 7 days like the commands, `catasonarr.commands.keep`, by a TTL index on
     `queuedAt`): the task (`rss-sync`, `command:seriessearch`…), its name, its **kind** (*scheduled*, *command*,
     *internal*: Catasonarr's own work, *recyclarr*), why (*schedule*, *manual*, *event*, *start*, *recyclarr*), who,
     its status (queued, running, completed, failed, cancelled, interrupted), when it was queued, started and ended,
     how long it took, what it did (a short message; *Nothing to do* when it says nothing) and the command's id.
     `TaskTracker` keeps them; a run left open when Catasonarr stopped is *interrupted* at the next start. Keeping a
     run or telling it never stops the work: a failure there is only logged. (b) **Every run is told**, also those
     that found nothing to do (Hugo's choice; a filter may come later): `task.queued`, `task.started`,
     `task.completed`, `task.failed`, `task.cancelled`, with runId, task, kind, trigger, status, durationMs, message
     and commandId; and `task.enabled` / `task.disabled` / `task.runNow`. The page shows no notice for them: the
     badge is their notice. (c) **The scheduled tasks** leave Spring's `@Scheduled` for Catasonarr's own scheduler
     (`ScheduledTasks`), as `@Scheduled` ran them: **one at a time, on one thread**, each again its time after its
     run ended. Check downloads (every minute), RSS sync (every minute), Test indexers (every minute), Refresh series
     (`catasonarr.metadata.refresh-interval`), Series list (10 minutes), Jackett sync (every hour), Clean the recycle
     bin (every day). Each returns what it did and throws when it fails, so the history says so. **Run now** queues a
     run at once (shown waiting) behind the one running, and the next run is counted from its end; **switched off**,
     a task is skipped on its schedule, its time still counted, and Run now still runs it (`catasonarr_config`,
     document `scheduledTasks`). (d) **Commands** (`POST /api/v3/command`) are runs of kind *command*; one still
     queued can be **cancelled** (`DELETE /api/v3/command/{id}`, status *cancelled*, `command.cancelled`), never one
     that started. **Catasonarr's own work** is kept too: Wanted's first grading at start, Wanted graded again after
     a change (queued at once, so it shows waiting), the TRaSH Guides read, catasonarr.yml applied. (e)
     **Recyclarr**: its syncs reach Catasonarr through `/recyclarr`; the first request opens a run of kind
     *recyclarr* and 30 seconds without one end it (*N requests, M changes*). Its schedule is read from its API
     (`GET /api/v1/sync/schedule`, a Service `recyclarr` on port 7982 in `media`), shown with the scheduled tasks
     but switched only in its settings.yml; Run now asks Recyclarr for a sync (`POST /api/v1/sync/jobs`). The key is
     a copy of Recyclarr's (`catacumbas69-apps/recyclarr-api-key`, made by `recyclarr-secret.sh`, which now also
     restarts Catasonarr), in `CATASONARR_RECYCLARR_URL` and `CATASONARR_RECYCLARR_API_KEY`; without them the row is
     not shown. (f) **The badge**, in the top bar while something runs or waits (hidden when nothing does): how
     many, a ring that turns while something runs; a click opens a panel under it with each run (status, kind, name,
     who, for how long or since when, *Cancel* on a queued command) and a link to System → Tasks. It is read again a
     moment after each task or command event, and every 30 seconds. (g) **System → Tasks** (side bar *System*,
     `#/system`): **Now** (what runs and waits, and the next six scheduled runs), **Scheduled** (each task: on/off,
     its schedule, its last run with what it did and how long it took, its next run, Run now), **History** (the runs
     that ended, newest first, 50 a page, by kind, outcome and task) and **Dashboard** (runs and failures in 24 hours
     and 7 days; runs by hour and by day, stacked by kind, drawn in SVG without a library, a tooltip on each bar; each
     task's runs, failures, mean and longest time). Hours and days are UTC's. (h) **API** (`/api/v1/tasks`): `GET
     /now`, `GET /scheduled`, `POST /scheduled/{key}/run`, `PUT /scheduled/{key}` `{enabled}`, `GET
     /history?kind&status&task&page&pageSize`, `GET /names`, `GET /stats`. (i) **The dashboard's charts, three
     pairs** (by hour and by day; Hugo's choice), each in a **sub-tab** as Settings' (*Every run*, *Failures*,
     *Without frequent*; the last one used is kept in the browser); the four figures (with *Times in UTC hours and
     days*) and the sub-tabs, under them, stay fixed under the top bar while the charts scroll; the table of the tasks
     under the charts in every one: every run; **only the failures**, by kind; and **without the
     frequent scheduled tasks** (every 10 minutes or more often: Check downloads, RSS sync, Test indexers, Series
     list), which, about 180 runs an hour, hid the commands, Catasonarr's work and the failures. A logarithmic scale
     was set aside: stacked bars mean nothing on it, and it hides how much more a bar is. (j) **The catasonarr.yml
     dialog** (decision 152): a profile in the repository's file that Catasonarr does not have yet (before
     Recyclarr's first sync, say) is marked *Not in Catasonarr yet* on its line, in yellow, instead of reading as one
     to remove (`notYet` in `GET /api/v1/profiles/changes` and in the event `profiles.repoFileDiffers`). The text
     shown still leaves it out: keep it in the repository's file.

154. **Kill overkill apps: Catametricas and Catavigia removed.** Hugo found them too much for a homelab, with no
     advantage over what meloes already runs: Prometheus collects Pulsar's and the apps' metrics (30 days), and
     Grafana draws them. (a) **Overviews** (Catapulsar, cluster, tenant, namespace): only the **state now**, read
     from Pulsar's admin API on every refresh: backlog, rates, throughput, storage, topics, subscriptions, producers,
     consumers, summed per row, partitions into their topic, Pulsar's own topics (`__…`) left out, at most 8 calls
     in flight, what cannot be read named in `unread` and left out. Each row, and each topic, links (📈 ↗) to its
     history in **Grafana**: the Messaging dashboard for a tenant or a namespace, the Topic dashboard for a topic,
     with their `namespace` and `topic` variables. Gone: the period, the chart and sparklines, the all-time totals,
     topics that no longer exist, Collect now, Live, the history of a subscription (decision 78). (b) **Alerts**:
     Prometheus' rules in `microshift/apps/monitoring/catacumbas69-alerts.yaml`, with Catavigia's limits and
     severities, each firing after **2 minutes** in a row (about its 2 rounds of 30 s and the scrape):
     `PulsarDeadLetters` (a `-DLQ` topic with messages on `dlq`), `PulsarBacklog` (a subscription above 10 000,
     partitions summed, `dlq` and `__*` left out; the limits per subscription are gone), `CataponteBridgeFailed`
     (FAILED or BLOCKED where no replica runs it), `CatacumbasConsumerPaused`, all warning;
     `CatacumbasServiceDown` (a Deployment of `catacumbas69-apps` with no replica ready), `PulsarBrokerDown`,
     `PulsarStorageFailing` (`pulsar_ml_AddEntryErrors`), `MongoDBNoMajority`, all critical. Tested with promtool.
     Two new metrics feed them: Cataponte's `cataponte_bridge_state{bridge, state}` and catacommons'
     `catacumbas69_consumer_paused{app, consumer}`. **Alertmanager** is on in kube-prometheus-stack, with no receiver
     (Hugo's choice: no notification, they are seen in **Grafana**, Alerting → Alert rules). Gone: the alert history
     kept for ever, *seen*, the Alerts panel and Settings → Alerts. (c) **Catapulsar's 🔔** counts the alerts firing
     in Alertmanager (`GET /api/v1/alerts/summary`, every 30 s), of severity critical or warning (so also the
     chart's own rules; `Watchdog`, `InfoInhibitor` and `info` do not count): red with a critical one, orange
     otherwise, grey `?` when Alertmanager does not answer; a click opens Grafana's alerts in a new tab. (d)
     **Settings**: Connections has the **Alertmanager** and **Grafana** URLs (editable, checked, audited, published
     like the others; `ALERTMANAGER_URL`, `GRAFANA_URL`) instead of Catametricas' and Catavigia's; *Refresh &
     collection* is *Refresh*; *Alerts* is *Dead letters*. The settings of the two apps
     (`catapulsar.catametricas-url`, `catapulsar.catavigia-url`, `catametricas.collect-interval-seconds`,
     `alerts.*`) are published as tombstones when Catapulsar starts. catacommons loses `AlertSetting`. (e) **Their
     data is deleted, no copy** (Hugo's choice): `microshift/apps/catacumbas69-apps/kill-overkill.sh` deletes the two
     ArgoCD Applications with their resources, the bridges `audit-catametricas` and `audit-catavigia`, the Pulsar
     namespaces `catacumbas69/catametricas` and `catacumbas69/catavigia` (with their topics and DLQs), the
     collections `catametricas_*` and `catavigia_*`, and their documents in `catapulsar_settings`, after listing
     them and a "yes". The code, the manifests, the Applications and ADRs 0007, 0013 and 0015 go to `to_delete/`
     (git keeps them). (f) **Dead letters** (from ADR 0015, which leaves; decisions 42, 43, 66–72): after
     `dlq.max-deliveries` deliveries (shared setting, default 10, 2–100, Settings → Dead letters) Pulsar moves a
     message to `<topic>-<subscription>-DLQ`, in the topic's namespace, created with the subscription `dlq`, which
     keeps it until someone acts (Catapulsar → Consumers → Dead letters). It applies to every app with consumer
     control (Cataudit, Catasonarr) and to Cataponte's **unordered** `Shared`/`Key_Shared` bridges; ordered and
     `Failover` bridges have none (a `Failover` bridge stuck on a message offers *Skip this message*). Only a
     message can be poison, never an outage: an app **pauses its consumer** while MongoDB or Pulsar's admin API is
     down and resumes it by itself, so the delivery count does not grow; a bridge whose destination fails for every
     message goes FAILED and stops consuming. Each consumer can be paused, resumed and checked by hand, per replica
     or for all (`catacumbas69/<app>/consumer-commands`); a manual pause is resumed only by hand; each replica
     publishes its consumers' state every 10 s on the compacted `catacumbas69/<app>/consumers`; every change is an
     event `consumer.paused|resumed|checked`.
155. **The registry pruned.** Every `push.sh` leaves a new tag in the registry on meloes and none is ever removed,
     so it held about 9 GB (Catasonarr alone near 40 images). `apps/build/prune-registry.sh`, run on the Mac:
     (a) of every image in the registry it keeps the **newest 5 tags** (Hugo's choice; `KEEP=n` changes it), newest
     by the date the image was built (its `created`), and **every tag in use**: each app's `newTag` in
     `microshift/apps/catacumbas69-apps/*/kustomization.yaml` and every image of the pods and Deployments running
     in `catacumbas69-apps`; a tag that shares its image with a kept tag stays with it. (b) It lists per image
     what stays and what goes, and asks for "yes". (c) It deletes the rest through the registry API (by digest;
     `REGISTRY_STORAGE_DELETE_ENABLED=true`), runs `registry garbage-collect` in the registry's pod and restarts
     it, since its in-memory cache of layers could otherwise make a later push of a collected layer fail with
     *blob unknown*. A tag whose image is already gone is shown and left alone. No `push.sh` may run meanwhile.
     Before it, by hand, the images `catametricas` and `catavigia` were deleted and collected (decision 154).
156. **The queue in batches, and the torrents' own events.** Hugo wants to remove what the Activity's queue holds,
     several at a time, and to see in the audit each torrent added to, finished in and removed from a download
     client, with its files, indexer and release, in the right flow. (a) **Batch** (Hugo's choice: ticks, *Grab
     selected*, a series at a time): each queue item has a tick, the heading one for all, and *Select a series…*
     ticks every item of a series; **Grab selected** grabs the ticked held-back releases now
     (`POST /api/v3/queue/grab/bulk`), **Remove selected…** asks once (remove from the client, ticked by default;
     blocklist; do not search again) and removes them all (`DELETE /api/v3/queue/bulk`). A download goes whole, with
     all its episodes, its torrent and files from the client (`removeFromClient`). The ticks stay while the queue is
     read again. (b) **`torrent.added`, `torrent.completed`, `torrent.removed`** (Hugo's choice: new events, the
     others stay, as they tell what Catasonarr decided): told by `TorrentEvents`, with the torrent's name and
     **files** (path and size: from the .torrent file at the grab, from the client once a magnet link has its
     metadata), the client, the category, the size, `source` (`catasonarr`, or `outside` when put in the category
     by hand), and the release, indexer, quality, custom format score, series and episodes; `torrent.completed`
     adds where it is and its ratio; `torrent.removed` adds `reason` (`imported`, `failed`, `manual`, or
     **`removedOutside`** when deleted in the client by hand) and whether its files went. Each is told once: the
     torrents are kept in **`catasonarr_torrents`** (one document per client and hash) until they leave their
     client, so a restart neither repeats nor misses one. A torrent added by hand gets a flow of its own when first
     seen, kept there across restarts; one already there from a grab when this began is kept without being told.
     A torrent given to its client is not taken for deleted during its first 5 minutes (the client may not list it
     yet), nor one Catasonarr removed for 10 minutes. (c) **Held-back releases** (`pendingrelease.added` and
     `pendingrelease.removed`, with `reason` `grabbed`, `removed`, `expired`, `notHeldAgain` or `seriesDeleted`)
     keep the flow they were held in (`trackingId` in `catasonarr_pendingreleases`; one held before has none and
     gets one when told), and their grab, by the RSS sync or *Grab now*, goes on in it. The RSS sync looks at every
     held release again: it now carries them meanwhile, so one held again keeps its flow and **when it was first
     held** (before, the time was reset at each sync, so the queue's *time left* never went down) and is not told
     again.
157. **Catasonarr in Grafana, Replace…, and no torrent left behind.** Hugo, new to Grafana's alerting, accepted the
     proposal. (a) **Rules in git only**: Grafana-managed rules (its *New alert rule*) live in Grafana's database,
     outside git and ArgoCD, so they are not used; every alert is a Prometheus rule in
     `catacumbas69-alerts.yaml`. (b) **Metrics** (`CatasonarrMetrics`, read every 30 s):
     `catasonarr_downloadclient_available{client}`, `catasonarr_indexer_usable{indexer}`,
     `catasonarr_queue_items{state}` (and `held`), `catasonarr_download_problem{download_id,release,problem}`
     (`importBlocked`; `stalled`, qBittorrent's `stalledDL`), `catasonarr_task_failures_consecutive{task}`,
     `catasonarr_task_duration_seconds{task,status}` and `catasonarr_events_total{entity,action}` (every event told,
     through a new local `CatasonarrEvents.Told`). (c) **Alerts** (the times are the proposal Hugo accepted):
     `CatasonarrDownloadClientDown` (critical, 10 min), `CatasonarrIndexersFailing` (none usable, 30 min),
     `CatasonarrImportBlocked` (1 h), `CatasonarrTaskFailing` (3 failed runs in a row), `CatasonarrTorrentStalled`
     (6 h), with promtool tests. (d) **Dashboard** *catacumbas69 · Catasonarr* (`dashboards/catasonarr.json`):
     clients, indexers, problems, the queue by state, grabs, imports and failures per day, torrents and held-back
     releases per hour, the tasks and the API v3. (e) **Replace…** (Hugo's choice) on a stalled download in the
     queue: its torrent and files go from the client and another release is searched for its episodes; *Blocklist
     the release* is ticked by default (Hugo: only in this dialog), and unticked the search is asked by the page.
     (f) **Torrent leftovers**: an import moves the video out of its torrent, so a torrent still in its client
     keeps only what was left. Each file's torrent is found from the import that made it (`data.fileId` of its
     `downloadFolderImported` record); deleting a file, a season's files (*Delete files…*, each ticked) or a series
     with its folder (Hugo's choice: all three) asks to remove those torrents with their files, ticked and shown
     only when they are still in their client (`removeTorrents`, Catasonarr's own parameter, false by default so
     Sonarr's clients are unchanged); each is `torrent.removed` (`episodeFileDeleted`, `seriesDeleted`).
158. **Wanted by series, By task, Catapulsar's icon in Safari, and the pages' subscriptions.** Hugo's list of
     2026-12-08. (a) **Wanted by series** (Hugo: a box that suggests the names and may pick several): the series
     box in Missing and Cutoff unmet keeps the series whose name or original name has what it holds (lower case,
     without accents), suggests every name as it is typed, and narrows the lists, their counts and *Search all*;
     `seriesIds` is Catasonarr's own parameter of `/api/v3/wanted/missing`, `/cutoff` and `/count`, and of the
     commands `MissingEpisodeSearch` and `CutoffUnmetEpisodeSearch`, so Sonarr's clients are unchanged. (b) **By
     task** (Hugo's choice): the Dashboard's table of the tasks, the same in every sub-tab, is its own last sub-tab.
     (c) **Catapulsar's icon in Safari**: Safari does not use the SVG, so the page names the 32×32 PNG and an
     `apple-touch-icon.png` (180×180, drawn from the SVG), as Catasonarr's. (d) **The pages' subscriptions**: each
     start of Catasonarr made a durable subscription `catasonarr-pages-<pod>-<suffix>` that no one deleted; with
     no consumer it kept an hour of changes (the topic's TTL), so 79 held 40 595 messages no one would read. It is
     non-durable now (Hugo agreed): Pulsar forgets it when its consumer goes; the pages lose nothing, as they only
     want what is new. The ones left behind go with Catapulsar's subscription housekeeping (to come).
159. **The audit in Grafana, and MongoDBNoMajority fixed.** (a) Hugo wanted the audit put to use, with views per app
     and the flow of each app's operations, read from MongoDB in Grafana. Grafana's own MongoDB plugin is
     Enterprise only; of the three ways offered (a community plugin reading the collection; metrics from Cataudit;
     the events as lines in Loki) Hugo chose the **community plugin** `haohanyang-mongodb-datasource` (Apache-2.0,
     unsigned), the only one with the whole history and each flow step by step. Installed by
     `GF_PLUGINS_PREINSTALL_SYNC` (0.5.0, from its GitHub release), allowed alone by
     `allow_loading_unsigned_plugins`; the data source *Audit* (uid `catacumbas69-audit`) is provisioned from the
     values, as MongoDB's user `grafana-audit` with the custom role `catacumbas69-audit-reader` (`find`,
     `listIndexes`, `collStats` on `cataudit_events`; `dbStats`, `listCollections` on the database), reading from a
     secondary when one answers. Its password is made on meloes by `grafana-audit-secret.sh` (never shown) before
     the push, as `mongodb-cluster` syncs by itself. (b) The dashboard `dashboards/audit.json`: overview (events,
     flows, actors, failures; events per app; most frequent actions; recent failures), flows (started per app; the
     period's flows with duration, steps, apps and failures; a flow's steps in order, opened from its trackingId),
     actors, and one row per app chosen. Grafana replaces `$name` in a query when a variable has that name, so its
     variables (`apps`, `bucket`, `flow`) are named unlike any field of the collection. (c) **MongoDBNoMajority**
     fired for `catacumbas69-arb`, the StatefulSet the operator keeps for arbiters, with 0 replicas here (0 ready
     ≤ 0): only StatefulSets with members count now (Hugo agreed).
160. **Rescan all, and the files put there by someone else.** Hugo asked for a scan from disk of every series, for
     episodes a third party adds, with audit events holding all that is known and the flow when there is one;
     with his answers: (a) **Rescan all** on the Series page, beside Refresh all (`RescanSeries` without a series:
     the folders only, without TVmaze; no confirmation, as Refresh all). (b) **History** (Hugo: yes): each file
     found is Sonarr's `seriesFolderImported`, shown as *File found on disk* (`data.reason` `FoundOnDisk`, its
     path, file id, release group, score, size), with its own filter. (c) **Events**: `episodefile.added` with
     `source: rescan`, the path, episodes, quality, size, release group, scene name, languages, custom formats and
     score and ffprobe's reading; `series.rescanned` also lists what was not added and why. (d) **Flow** (Hugo
     agreed): a file goes in the flow of the torrent it came from when Catasonarr saw it (`catasonarr_torrents`,
     same file name and size, the newest); the others of a rescan share one flow, the rescan's, with
     `series.rescanned`. (e) **Alert** (Hugo: both the events and an alert; the proposal accepted):
     `catasonarr_files_found_recent{series}` counts each series' files found in the last hour, read from the
     history so a restart keeps it; `CatasonarrFilesFoundOnDisk` (warning) fires at once and goes by itself an hour
     later.
161. **Upgrades only where asked.** With the profile's *Upgrades allowed* on, the RSS sync grabbed a better release for
     any monitored episode below the cutoff (16 089 of them) without anyone asking; Hugo turned it off in the
     profile and asked for it per series. (a) `Series.autoUpgrades` (`Boolean`, `null` is off, so every series
     stored before is off; new series, Seerr's too, start off); `SeriesResource.autoUpgrades`, the series editor's
     `autoUpgrades` and `GET /api/v1/series/upgrades` are Catasonarr's own. (b) The decision maker's new spec
     `upgradeOnRequest`: when nobody asked for the search (RSS sync, `userInvokedSearch` false) and the series is
     off, a release that would replace a file is rejected (`upgradesOnRequest`); the releases held back before are
     let through (Hugo: let them go on). The profile keeps saying how far upgrades go: Hugo is to turn *Upgrades
     allowed* on again once this is deployed, as without it the cutoff is the first quality allowed and not even a
     search asked for upgrades. (c) Asked-for searches upgrade: Cutoff unmet's (now `userInvokedSearch`), an
     episode's, the interactive one. In Cutoff unmet each search asks first with **Keep upgrading these series**,
     unticked (Hugo's choice), which turns the series on (`keepUpgrading` of `CutoffUnmetEpisodeSearch`: the series
     given, else every monitored one with a file below the cutoff; the editor for the episodes chosen). (d) A
     series' or season's search asks (Hugo): only what is missing, the default, or the upgrades too (`upgrades` of
     `SeriesSearch`/`SeasonSearch`; without it only what is missing, Seerr's included; a series added with both
     searches asked gets `upgrades`). (e) Where it is turned on and off (Hugo agreed): the series' page, its Edit…,
     the Series page's *Upgrades…* and Wanted's new **Upgrading** tab; *auto* marks them in Cutoff unmet. Each change
     is a `series.updated` (`autoUpgrades` in `describe`).
162. **The subscriptions left behind, and two of meloes' alerts.** (a) With the pages' subscription non-durable
     (decision 158) no new one is left behind; for the 79 already there and any other, Catapulsar's Consumers panel
     has a **Housekeeping** tab (Hugo: by hand and automatic): a durable subscription with no consumer and no read,
     flow or acknowledgement for 7 days (Hugo's choice; changed there) is *left behind*; Pulsar's own, the
     non-durable, Pulsar's system namespaces and the DLQs' `dlq` never are. By hand: tick and *Delete selected…*.
     Automatic: every hour, and with *Run now*, those whose name matches a pattern Hugo chose (his idea: a list of
     patterns, `*` any text; `catasonarr-pages-*` at first, as `*-pages-*` would also take Cataponte's bridge
     subscription `cataponte-pages-catasonarr`). Each is checked again before it is deleted, and every deletion,
     by hand or not, is a `subscription.deleted` (`reason: housekeeping`, `automatic`, days, last activity, backlog),
     every change of the settings a `setting.changed` (Hugo: always audited). Settings and last run in
     `catapulsar_housekeeping`. (b) `NodeFilesystemAlmostOutOfSpace` was real: meloes' `/boot` (536 MB) at 98 %, two
     kernels and the rescue image; Hugo removed the old kernel (`dnf remove --oldinstallonly kernel`) and set
     `installonly_limit=2`, and kept the rescue image. (c) `KubeDeploymentReplicasMismatch` and
     `KubeDeploymentRolloutStuck` were ArgoCD's own Dex, refused by MicroShift's SCC since it was installed and never
     used (ArgoCD logs in through our Dex): scaled to 0 replicas by Hugo, noted in `microshift/apps/dex/README.md`.
163. **Only the future episodes.** A monitored series grabbed every aired episode it had no file of (Las Azules'
     second season); Hugo wanted, for some series, only what is still to come. With his answers: (a) the Add's
     monitor options (Sonarr's) can be applied to series already in the library, from **Monitor…** on a series'
     page and from **Monitoring…** on the Series page for many at once (every series, filtered by name and by how it
     is monitored, ticked; Hugo's choice of a dialog). (b) *Future episodes* unmonitors every aired episode, even
     with a file (Hugo: as Sonarr), monitors what has not aired, and the seasons to come (`monitorNewItems` all;
     Hugo: yes). *Missing* and *Existing* now look at the files, as Sonarr's help says (without a file / with one,
     and those not aired); at the Add, with no file yet, *Existing* now monitors what has not aired (it monitored
     nothing). (c) Downloads already queued are left alone (Hugo removes them himself). (d) The option is kept on
     the series (`Series.monitoring`, `SeriesResource.monitoring`, both Catasonarr's own; until one is applied, the
     one it was added with, else *Not set*: Hugo's choice) and shown on its page; each application is a
     `series.updated` with `episodesMonitored` and `episodesUnmonitored`. `POST /api/v1/series/monitoring`
     (`{seriesIds, monitor}`) applies it; `GET /api/v1/series/upgrades` also gives `monitored` and `monitoring`.
     (e) The Series page filters by monitoring, Monitored, Upgrade automatically and quality profile, with *Show
     all* (Hugo's list); the list kept in the browser is `catasonarr.series.v2`, with those fields. (f) The Add
     still asks, *All episodes* by default (Hugo).
164. **Search and actions apart.** The Series page's toolbar had grown (decision 163's filters) and mixed the search
     with the actions; Hugo: one row for each. With his answers: (a) two rows without a title, a thin line between
     them (`.toolbar-rows`, the second `.toolbar.actions`); both stay under the top bar, as before. (b) The Series
     page's actions by kind: those that read again (*Refresh all*, *Force refresh all*, *Rescan all*), then those that
     change series (*Upgrades…*, *Monitoring…*, *Rename…*). (c) The same in Wanted → Missing and Cutoff unmet: the
     **Series** box, *Unmonitored too* and the pages on the first row; *This page*, *Search selected* and *Search
     all* on the second. (d) Activity's lists have only one of the two (History and Tasks' runs only search, the
     Queue and the Blocklist only act), so they stay as they are.
165. **The page's code by area.** `catasonarr.js` (9 683 lines, 216 functions) and `catasonarr.css` (3 140 lines) had
     grown past reading; Hugo wanted them structured. With his answers: (a) classic scripts, not ES modules or a
     bundler (Hugo's choice): 46 files listed in order in `index.html`; each only declares, `main.js`, last, starts
     the page. ESLint is told, for each file, the names the others declare (a `let` writable, the rest read-only),
     so `no-undef` still catches a name declared nowhere; a name declared in two files stops the lint; the
     top-level names are not checked for being unused (`vars: local`), as the others use them. (b) One folder per
     area, scripts and styles side by side (Hugo's choice): `core/`, `series/`, `add/`, `import/`, `calendar/`,
     `wanted/`, `activity/`, `search/`, `settings/`, `system/`; `main.css` imports the 16 style sheets in order.
     (c) Only moved (Hugo): no function changed; the comments go with what they describe, each file starts with
     what it holds. Checked in the page's simulator, wide and on a phone: the same pages, dialogs and computed
     styles, element by element, as before. (d) Catapulsar next, the same way (Hugo: both).
166. **The user at the right again.** Hugo saw the user and *Sign out* at the left of the top bar. The badge of what
     runs (decision 153) pushes them to the right while it shows, and a rule took their own push away whenever the
     badge came before them, shown or not; with nothing running the badge is empty and hidden, and they went left.
     The rule now holds only while the badge shows (`.tasks-indicator:not(:empty) + .topbar-user`).
167. **Catapulsar's page by area.** The same for Catapulsar (Hugo: both apps), whose `catapulsar.js` (3 056 lines,
     one Alpine component of 181 methods), `catapulsar.css` (3 208) and `index.html` (2 949) were as hard to read.
     With his answers: (a) the component in parts, one per area (Hugo's choice): each area's script declares a
     function giving its state and methods (`bridgesPart()`, `auditPart()`, …); `app()` in `main.js` joins them in
     one object, as before, and stops the page if a name is in two parts. Classic scripts as Catasonarr's, the
     same ESLint check. (b) The markup in pieces (Hugo's choice, over keeping it whole): `index.html` keeps the
     frame and names 12 pieces with `data-include` (`settings/settings.html`, `bridges/bridge-form.html`,
     `topics/topic.html`, …); `core/include.js` fetches them, puts each in its place, and only then adds Alpine's
     script, which starts by itself once loaded (its address stays in `index.html`, as a preload, for
     `CatapulsarUiIT` and so it downloads meanwhile). A piece that does not load leaves a line saying so; one that
     comes back from the login page reloads the page. (c) Styles: 15 sheets imported in order by `main.css`; the
     phones' rules stay together in `core/phone.css`, near the end as they were, and housekeeping's after them.
     Every file keeps `?v=` (UI-2): the scripts' and `main.css`'s in `index.html`, the sheets' in `main.css`, the
     pieces' from the page's own. (d) Only moved, checked in a simulator with the UI test's data, on a computer and
     on a phone: the same pages, dialogs, computed styles and console messages, element by element.
168. **The audit dashboard's flows.** Hugo: clicking a trackingId in the audit dashboard (decision 159) did nothing.
     Grafana 11.5+ changes the address on a link to the same dashboard in the same tab but does not read its
     variables again, so `flow` stayed as it was. With his answer, the links open in a new tab (`targetBlank`),
     which loads the dashboard with the flow; the box at the top still takes a trackingId typed in. The App filter
     lists only the apps with events in the period (Hugo's choice), so the retired ones (catavigia, catametricas)
     leave it and come back for a period when they had events.
169. **Ruddarr sees a Sonarr.** Hugo added Catasonarr to Ruddarr (the iPhone's client for Sonarr and Radarr), which
     refused it: *Wrong Instance Type, URL identified itself as a Catasonarr instance*. Ruddarr, like Recyclarr
     (decision 152), checks `appName` in `system/status`. With his answer (over a path of its own, `/sonarr` or
     `/ruddarr`, as Recyclarr's), `system/status` now says `appName` `Sonarr` on every path, as a real Sonarr does;
     `instanceName` still says `Catasonarr` (`CATASONARR_INSTANCE_NAME`). `/recyclarr/api/v3/...` stays, so System →
     Tasks still tells Recyclarr's syncs apart (decision 153). Before this, the iPhone refused the router's
     certificate: the catacumbas69 CA was not installed there (an app has no Safari exception);
     `microshift/apps/tls/README.md` says so in its troubleshooting.
170. **The backup of meloes.** Hugo: a way to put everything back with its configuration if meloes breaks. With his
     answers: (a) **what**: MongoDB whole (`mongodump`, from a secondary, as the new user `catacumbas69-backup`, role
     `backup`; its password made on meloes by `backup-secret.sh` before the push, never shown), every Secret of every
     namespace (not encrypted: Hugo's choice; without service-account tokens and Helm releases), the volumes with
     settings (Seerr, Recyclarr, Pulsar Manager; not Pulsar's broker nor the registry: Hugo), meloes' own files
     (`/etc/microshift`, the pull secret, firewalld, NetworkManager, `dnf.conf`… read by a privileged step from the
     host mounted read-only) and Catasonarr's own backup (decision 171). (b) **Where**: 192.168.86.50:
     `/volume1/Backups/meloes` (Hugo), `runs/<start in UTC>/` with a `run.json`. (c) **How**: a CronJob in the new
     namespace `backup`, in GitOps (Application `backup`, manual Sync), every day at **04:00** Lisbon (Hugo); its
     steps are containers of one pod run one after the other (`steps/*.sh` in a ConfigMap): one that fails records it
     and the next runs, and the last says the outcome, so one broken piece never leaves the rest without a backup.
     The volumes are read through their running pods (`tar` by `exec`), as a pod cannot mount another namespace's
     volume. (d) **Retention** (Hugo): the newest 20 runs and the first completed one of each of the last 6 months.
     (e) **By hand** (Hugo: three ways): Catapulsar's **Backup now**, ArgoCD's *Create Job* on the CronJob, and
     `backup-now.sh` from the Mac; each says who asked (`catacumbas69.com/requested-by`). (f) **Recorded by
     Catapulsar** (Hugo's choice): it mounts the folder read-only and reads the `run.json`s every minute (so the
     backup needs no credentials of Catapulsar, and runs made while it was down are seen later), keeps them in
     `catapulsar_backups`, records `backup.completed`, `backup.failed` (also a run *running* for 3 h, whose Job
     stopped), `backup.pruned` and `backup.requested`, and shows them in a **Backups** panel (💾, top bar and a
     bottom tab on a phone). Backup now goes through Kubernetes' API with Catapulsar's own service account, allowed
     only to read that CronJob and make Jobs in `backup`. With the new button the top bar no longer fitted beside the
     sidebar at 1280 px: below 1440 px the panels' buttons show only their icon (the name in the tooltip and
     aria-label). (g) **Alerts**: `BackupFailed` (the newest run failed, Catapulsar's metric) and `BackupTooOld` (no
     scheduled run completed in 26 h, kube-state-metrics, so it fires with Catapulsar down). (h) **Restore** and
     **meloes from scratch** (Hugo: both a copy and Git): `microshift/apps/backup/README.md` restores each piece;
     `microshift/host/README.md` reinstalls RHEL, MicroShift and ArgoCD and puts the backup back in order;
     `collect-host-config.sh` copies the host's files without secrets into `microshift/host/files` for Git.
     Catapulsar and the backup depend on the NAS: without the share, their pods do not start.
171. **Catasonarr's backups.** Hugo: a backups zone in Catasonarr, loading idempotent (loaded again it duplicates and
     breaks nothing), keeping what is newer and making what is older the backup's, with a way to force it exactly as
     the backup. With his answers: (a) **what**: the settings, the library and the history (Hugo: all three): 21
     collections and the ids' counters; not the queue of commands, held releases, indexers' health, tasks' runs nor
     TRaSH Guides' copy, which come again by themselves (my choice). One gzipped line of MongoDB's extended JSON per
     document, a first line saying what the file is and a last one with the counts, so a file cut short is refused.
     (b) **When a record changed**: `updatedAt` (Hugo's choice over asking Cataudit), set on every write in one place:
     a MongoDB template that adds it to every update, and the save events for every save and insert; the records do
     not carry it. Those written before have none and count as older than any backup. (c) **Merge** (the default):
     only in the backup → created; the same → left; changed here after the backup → kept; older → the backup's;
     only here → left (Hugo); the counters only grow, so no new record takes an old id. Loaded again, nothing more
     changes. **Force** (asked twice): every collection exactly the backup's, the rest deleted, the counters as they
     were. Before every load Catasonarr makes a backup of how things are (my choice: a way back), and after it the
     lists kept in memory and the Wanted are made again. (d) **Where from** (Hugo: all four): the daily backup of
     meloes asks for one with the API key (`POST /api/v1/backups` is the only one of Catasonarr's own calls the key
     opens), **Backup now**, **Load a file…** from the computer (up to 512 MB), and **Download**, which keeps every
     password, API key and Plex's token as they are (Hugo's choice, an exception to the rule that the API never
     returns them; it asks first and is audited). (e) In **System → Backups** (my choice of place), in
     `/volume1/Backups/meloes/catasonarr` (mounted with `subPath`, made the first time), with the retention of the
     backup of meloes (newest 20, first of each of 6 months). Every backup, load, force, download and removal is an
     event, a load with its counts per collection.

172. **How far a backup is.** Hugo, after trying the backups: no Refresh in Catasonarr's System → Backups, and after a
     backup by hand he wanted to see what it is doing, with a percentage. With his answers: (a) **both backups**:
     the backup of meloes and Catasonarr's own. (b) **The percentage** (Hugo: parts and size): each part weighs as
     much as it did before and moves inside by what it has written. For meloes, each step writes
     `runs/<id>/progress.json` (the part running, the file it writes and its size, every 2 s, and the results of the
     parts done; `steps/common.sh`): nine parts (preparing, MongoDB, the Secrets, the three volumes, Catasonarr's
     backup, the host's files, the end), weighed by their sizes in the last completed run, with 1 % for preparing and
     for the end, none below 1 %, equal when no run completed before (my choices); a part never reaches its whole
     before it ends, nor the run 100 %. Catapulsar reads it (`GET /api/v1/backups/progress`), lists a run as soon as
     it begins and audits it as soon as it ends, without waiting for the minute; between Backup now and the first
     step it says that the Job starts. Its NAS volume is mounted with `actimeo=2`, so it sees what is written within
     2 s (my choice). For Catasonarr, each collection weighs its records (MongoDB's estimate, counted first): 1 %
     counting, 97 % writing, the rest checking the file and the retention. (c) **Where** (Hugo: all three): in the
     run's row (Catapulsar's Backups, with each part done, failed, running or waiting; above the list while it has no
     row) and in Catasonarr's System → Backups; in a dialog that Backup now opens, which can be closed while the
     backup goes on and says at the end how it went; and, in Catasonarr, in the badge of what runs: a backup is now a
     background run (`backup`, in System → Tasks too), and a run may say how far it is (`TaskTracker.progress`,
     `percent` and `detail` in `GET /api/v1/tasks/now`). (d) **Refresh** (Hugo: the button, and by itself while a
     backup is made): every 1.5 s then. One Catasonarr backup is made at a time: another waits for it (my choice).

173. **The Series page's order.** Hugo: order the series by year, category, date added to Catasonarr and date of the
     newest episodes, and others that make sense. With his answers: (a) **the orders**: title, year, genre, added to
     Catasonarr, newest episode added (the newest episode file's date, `statistics.lastFileAdded`, Catasonarr's own
     field in Sonarr's series resource, left out without a file), next episode, size on disk, episodes missing (the
     share of the counted episodes without a file) and rating (Hugo chose the last four from my list). (b) **Genre**:
     a section per genre with its count, each series in its first genre (Hugo); without one, *No genre*, last.
     (c) Title A-Z at first, and the choice **kept in this browser** (Hugo). (d) **↑/↓** beside it (Hugo): each order
     starts the natural way (dates and sizes from the newest or biggest, the next episode from the soonest, title and
     genre from A); series without the value go last either way, and equal ones by title (my choice). On hover a card
     says what the order reads of it (my choice), e.g. *Added 3/12/2026*, *12.4 GB*, *★ 7.9*. The list kept in the
     browser is now `catasonarr.series.v3`, with what the orders read; v2 is taken away.

174. **How far a load is.** Hugo: loading a backup should say how far it is and what it loads at each moment. With his
     answers: (a) **where** (Hugo: all three): the Load dialog (after choosing merge or force it shows the progress,
     can be closed while the load goes on, and ends with what it did), a card in System → Backups (read every 1.5 s
     while it loads), and the tasks' badge: a load is a background run (`backup-load`), as the backup of how things
     are made inside it is its own (`backup`). (b) **The percentage** (Hugo: by time): three phases, reading and
     checking the file, the backup of how things are, and loading the records, each weighing as long as it took in
     the last load (kept in `catasonarr_loadtimes`, not backed up; equal the first time; without the folder there is
     no backup and it weighs nothing, and such a load's times are not kept: my choices); inside, by the file read
     (its gzipped bytes), that backup's own percentage, and the records loaded against those the file's end counts.
     Never 100 % before it ends. (c) **What it loads** (Hugo: counts live): the collection and its records so far,
     and per collection what has been created, updated, kept, left and deleted. (d) **Load a file…** (Hugo: the
     sending first): the browser's bar of the file sent to Catasonarr (MB of MB), before Catasonarr's phases; outside
     the percentage, which only Catasonarr's phases make (my choice). `GET /api/v1/backups` gives `loading`.

175. **The folders' formats.** Hugo, putting the three One Pieces apart (1999's anime, 2023's live action, 2027's new
     anime), did not find the series folder format, a text among the episode formats, and wanted to choose with the
     year or not. With his answers: (a) a sub-tab **Folders** in Media management (Hugo), with the series, season and
     specials folders, out of Episode naming. (b) The series folder chosen from a list, *Title*, *Title (Year)*,
     *Title (Year) {tvdb-id}*, or *Custom…* with the tokens (Hugo: option A), each with an example, and the note that
     the formats name the series added from now on (Hugo). (c) A preview with series of the library (Hugo): those
     sharing a name first, then some whose folder would change; how many would change, the names two series would
     share (the rename refuses those) and, with `{tvdb-…}`, the series without TheTVDB's id, whose folder would say 0
     (my choice: TVmaze gives no id to a new series such as 2027's). (d) After a save that changes folders, the
     rename with only those series and only their folder (Hugo: Rename… filtered), chosen; nothing by itself.
     `GET /api/v1/rename/folders`.

176. **Fix match.** Hugo: the 2023 One Piece had the anime's folder and the anime the live action's: a way to fix
     the match. With his answers: (a) **as Plex's** (Hugo): for a folder, the series is chosen from TVmaze, each with
     where it is in the library (poster, year, network); on the series' page, on each suspect and per folder in
     Import library (Hugo: the three). (b) **The series chosen is in the library** with another folder: the two swap
     folders (Hugo). **It is not**: it is added with this folder, the profile, season folders, tags and monitoring of
     the one that had it, which leaves the library without its files being deleted (Hugo); a series TVmaze knows no
     TheTVDB id for cannot be added. In Import library, a series of the library chosen for a folder no series has
     takes it, its old folder left unlinked, to import (my choice). (c) **The files** (Hugo: linked again, not
     moved): nothing moves on the NAS; each file of the folder is linked to the episodes its name says of the series
     that now has it, keeping its quality, date, MediaInfo and original name; those of the folder not linked before
     are added as a rescan adds them but not as *found on disk* (no history, no alert, an event with
     `source: fixmatch`: my choice, they were always there); what fits none stays unlinked and is listed (in the
     event, up to 50). Its history stays with each series (my choice). It is the command `FixMatch`, so it runs in the
     background and in System → Tasks; each series is a `series.matchfixed`. Afterwards each series offers its files
     (decision 177). (d) **Suspects** (Hugo: on the card and the series' page, a list, and System → Health): each
     rescan looks at the folder, a season folder (Season #22, Season 01, Temporada 2, S03, Specials) the series has
     no season for, or files fitting none of its episodes (at least 3, and a fifth of the folder's: my thresholds),
     keep it in `catasonarr_matchsuspects` until a rescan finds it right; the card has ⚠, the series' page a banner
     with *Fix match…*, the Series page a filter, and **System → Health** (new) the list with why, *Fix match…* and
     *Rescan*; Sonarr's `GET /api/v3/health` says how many (Homarr and Ruddarr show it).

177. **Files after a change, and their original names.** Hugo: when a series gets another type (anime), ask whether
     to move its files to the right folders and whether to rename them; the original name must be kept and shown.
     With his answers: (a) **when** (Hugo: the three): a new series type, season folders on or off, and after a Fix
     match. (b) **Move** means only the season folders (Hugo): each file to its season's folder by the season folder
     format, its name kept (`keepNames` in the rename's preview and command; the series' folder is not moved). Rename
     is asked apart; each shows first what it would change and is chosen file by file; never by itself. (c) **The
     original name** (Hugo: the name before the first rename): kept once in `originalFilePath` and never changed;
     downloads already had it, a file found on the NAS now keeps the name it was found with, and the first rename of
     an older file keeps its name then. Shown in the file's details (*Original name*, and *Came from* with its path)
     and in the rename's preview (Hugo).

178. **The Series filters on one row.** Hugo: the filters were taking a second line, which looks bad. With his answers:
     (a) the five filters (Monitoring, Monitored, Upgrades, Profile, Folder) move into a **Filters ▾** button whose
     panel holds them, with a badge of how many are on; the panel closes on a click outside or Escape. (b) **Order** and
     ↑/↓ stay in the row (Hugo). (c) The filters on are shown in the row as **chips** (`Profile: HD-1080p ×`); × turns
     that one off (Hugo). From 900 px wide the row never wraps: the search narrows and chips that do not fit fade out at
     the end; narrower, it may wrap as before.

179. **No tooltip on the series' cards.** Hugo: the series do not need a tooltip. The Series page's cards lose theirs
     (the title, the original name and "its seasons and episodes", from decisions 121 and 146): the card already
     shows the title, the original name and the rest, and on hover what the order reads of it (decision 173). The ⚠
     of a folder that may be another series' keeps its tooltip with why (Hugo).

180. **catarr: what Catasonarr and Cataradarr share.** Hugo: a Radarr replacement comes after Catasonarr; one app for
     series and films, or two? Two (Hugo: what convinced him is that each stays compatible with its original's clients,
     as Sonarr and Radarr are two), with what they share in a library and a thin layer of what differs in each. With his
     answers: (a) **`apps/catarr`** (Hugo), a Maven module of the reactor, built before Catasonarr, package
     `com.catacumbas69.catarr`, **GPL-3.0** (its parser pieces are Sonarr's); Catasonarr scans it (`scanBasePackages`,
     `@ConfigurationPropertiesScan`). (b) **The library first** (Hugo), Catasonarr's behaviour unchanged, then
     Cataradarr; the old Sonarr's cutover **after** the extraction (Hugo), as a safety net meanwhile. (c) **Part A only
     for now** (Hugo): what is already not about series, 135 classes (129 from Catasonarr, 6 new) and 28 tests:
     configuration (login, API key, filters, OpenAPI, MongoDB and Pulsar clients, `updatedAt`), qualities, the generic
     parser pieces (qualities, languages, .NET regex), quality profiles, definitions and custom formats
     (`QualityService`), delay and release profiles, tags' and languages' documents, indexers (Torznab, health,
     Prowlarr's status, Jackett), download clients (qBittorrent, Transmission), remote path mappings, the file system,
     background tasks (`TaskTracker`, `ScheduledTasks`, stats), TRaSH Guides and Recyclarr, Plex sign-in, ffprobe's
     reader, events (`CatarrEvents`, `Flow`), ids (`Sequences`), the pages' topic and bridge, and their controllers
     (indexers, download clients, profiles, languages, file system, status, session, version, tasks, connections, API
     key, Jackett, Plex). Part B (the decision engine, downloads followed, queue, history, blocklist, commands, backups,
     Sonarr's API mapping, Sonarr's own fields such as `tvCategory`) is made common when Cataradarr starts, with both
     cases in view. (d) **Each app its own collections** (Hugo): catarr's documents are named
     `#{@catarrCollections.prefix}…` and `catarr.collection-prefix` is `catasonarr_`, so nothing moved in MongoDB;
     Cataradarr will have `cataradarr_*`. (e) **Each app its own settings** (Hugo): indexers, download clients and
     profiles as Sonarr and Radarr keep theirs (Prowlarr syncs both). (f) **`catarr.*` properties** (Hugo): auth,
     pulsar, mongo, outside, compat, trash, profiles, recyclarr, plex, grafana-url, indexers, plus
     `catarr.collection-prefix`, `catarr.app-name` and `catarr.tasks.keep` (7 days, what `catasonarr.commands.keep` gave
     the runs); filled from **Catasonarr's own `CATASONARR_*` variables** (Hugo), so the deployment did not change.
     `catasonarr.*` keeps metadata, media-cover, search, commands and backups. (g) **Names** (Hugo): `CatasonarrEvents`
     → `CatarrEvents`, the generic part of `CatasonarrProperties` → `CatarrProperties`; the app's name and id from
     properties (`CatarrApp`: `catarr.app-name`, `catacommons.app`) in User-Agents, messages, Plex's product, threads,
     OpenAPI and the actor of what it does by itself (Catasonarr's code keeps the constant `CatasonarrActor.SELF`). (h)
     **Five small cuts** (Hugo): the Wanted's notice became a generic `tell()`; `Flow.subject` (series and episodes) is
     Catasonarr's `FlowSubjects`; each app makes its `Jobs` of its tasks and catarr's; `QualityService` asks the app
     (`ProfileRules`: profile in use, known conditions, grading changed; Catasonarr's `SonarrProfileRules`); ffprobe's
     reader went, its formatter (episodes' parser) stayed. The YAML files (catasonarr.yml, recyclarr.yml), the pages'
     consumer (`seriesId`) and `PagesConfig` stay in Catasonarr. (i) **The common page** inside catarr's jar (Hugo),
     under **`/catarr/`** (Hugo, `META-INF/resources/catarr`): only the generic core for now (Hugo): `core/` state, api,
     dom, session, live, tooltip, dialogs, folders, base, layout, tables, `system/badge.js` and the Inter fonts.
     Settings, System → Tasks, scores, dates and the problem card mix in series and come with part B. The app's name
     comes from the app (Hugo): Catasonarr's `app.js`, first, declares `APP` (id, name, icon); catarr's scripts call
     back `route()`, `onApiWrite(path)` (the YAML check), `dateTime()` and `openRows()`. (j) **catarr's own lint**
     (Hugo): ESLint, Stylelint and Prettier in `apps/catarr` (frontend-maven-plugin); Catasonarr's ESLint reads catarr's
     scripts' names and checks it declares what they call back. (k) catarr's error handler answers for every controller
     under `com.catacumbas69` (catarr's and the app's), as Sonarr does, not for Actuator's or springdoc's; the apps'
     integration tests give Pulsar's settings as `catarr.*`.

181. **The interactive search: a filter, and a search of one's own.** Hugo: the interactive search should have a field
     to find releases in the list, or to change the search itself. With his answers: (a) **A filter over the list**:
     every word written must be in some column (name, indexer, size, quality, languages, custom formats, why rejected)
     (Hugo: all columns); *Only approved* (decision 137) stays, and is the *hide rejected* asked. (b) **The search
     itself, as free text** (Hugo): above the results, a field with what is searched (the series' title, without marks,
     and `S01`, `S01E02`, the date of a daily show, the absolute number of an anime, or the special's title); left as it
     came, *Search* runs the usual search (ids, then every title); changed, the text is sent to the indexers **as
     written** (Torznab `q=`), with no ids and nothing added, in the same window, the earlier search stopped. (c)
     **The series' titles to pick** (Hugo: all of them): *Titles ▾* lists the saved ones first, then goes by, original,
     pt-PT, English, TVmaze and the alternates, once each; picking one puts it in the field with the season or episode.
     (d) **Saved for the series** (Hugo): *Save for the series* keeps what was searched, without a season or episode at
     its end (`S01`, `S01E02`, `1x02`, `Season 1`), in the series' `searchTerms`; every search after, automatic or
     not, asks for the saved titles **first**, then the others. **Only to search** (Hugo): they never recognise a
     release's series. (e) **Forgotten in both places** (Hugo): × in *Titles ▾*, at once; and in *Edit* (*Search
     titles*), where × marks it and *Save* forgets it. Saving and forgetting are audited (`series` `updated`).
     `GET /api/v1/release/terms`, `GET/POST/DELETE /api/v1/series/{id}/search-terms` and `term` on
     `POST /api/v1/release/search` are Catasonarr's own.


182. **catarr stays a library, for now.** Hugo: what if catarr were a Spring Boot app of its own, answering Catasonarr
     and, later, Cataradarr, with both apps as light as possible and everything they share in one backend? Weighed:
     **for** it, one place for what both share for real (one indexer quarantine, one download client poller seeing
     series and films, one TRaSH cache, one Plex sign-in), a fix deployed once, lighter apps, and it fits the cata*
     services on Pulsar; **against** it, the clients' compatibility that decided 180 (Prowlarr, Overseerr and the
     others call `/api/v3/indexer`, `/qualityprofile`, `/downloadclient` on each app, with Sonarr's and Radarr's own
     fields, so each app would become a gateway), each app's own settings (every call and collection would need the
     app), calls both ways (`ProfileRules`, the tasks; the decision engine in part B grades hundreds of releases a
     search), one point of failure for both, deployments no longer atomic (catarr's API must accept old and new
     apps), and one more pod, JVM, image, ArgoCD app, dashboard and alerts. **For now catarr stays a library**
     (Hugo); once **both apps are stable**, this is looked at again (Hugo), first for what needs state shared for
     real (indexers' health, the download clients followed, Plex), for instance over Pulsar topics. Decision 180's
     boundary (`ProfileRules`, `Jobs`, `CatarrEvents`, the collection prefix) is the one a service would have.

183. **Choosing what a release is before grabbing it.** Hugo: a release the interactive search could not tie to the
     series (*Sailor Moon - A Navegante da Lua - S01*, *Unknown Series*) could not be grabbed: *Unable to parse
     episodes in the release, will need to be manually provided*, and nothing went to the download client. Of three
     ways (choose by hand as Sonarr v4's *Override and grab*, assume what was searched, leave it) Hugo chose the first,
     with his answers: (a) **only when the grab would fail** (Hugo): *Grab* on a release with no series or episodes
     (`downloadAllowed` false) opens the choice instead of the error; (b) **only the series searched** (Hugo): shown,
     not chosen; the season (the one its name says, else the one searched) and its episodes, *Every episode* for a
     season pack; (c) also its **quality, languages and download client** (Hugo): the quality from Sonarr's
     definitions, the languages as chips (one added replaces *Unknown*), the client *As usual (tags and indexer)* or
     one of those on, for this grab only; (d) **the rules asked again, and a rejection confirmed** (Hugo):
     `POST /api/v1/release/check` (Catasonarr's own) decides on the release as chosen (custom formats, score, every
     rule); if rejected, *Grab it anyway?* with why; then `POST /api/v3/release` with Sonarr v4's `shouldOverride`,
     `seriesId`, `episodeIds`, `quality`, `languages` and `downloadClientId`, which grabs without asking the rules
     again, as Sonarr. The release found is left as it was (`ReleaseChoice` makes a copy); the grab's event and
     history carry `chosen`. The interactive search's `terms` also answer `seriesTitle`.

184. **Grabbing a release of an unknown series from a client (Ruddarr).** Hugo: grabbing a release the search could not
     tie to its series (*James Corden 2023 04 27 The Last Last Late Late Show…*, *Unknown Series*) from Ruddarr
     answered *Server returned 400 status code*: Ruddarr asks first (*may not import automatically*) and then sends
     only the grab. With his answers: (a) **as Sonarr, and then by the search** (Hugo): `POST /api/v3/release`
     without `shouldOverride` takes the series from the `episodeId` or `seriesId` the client sends, as Sonarr does;
     if it sends none, from the series the interactive search was for; its episodes are read from its name with that
     series (season, episodes, air date). (b) **If the name still does not say them, what was searched** (Hugo): the
     `episodeId` sent, else the episode searched, or the whole season searched. With no series or no episodes it
     answers 404 with Sonarr's messages (*Unable to find matching series and episodes, will need to be manually
     provided*; *Unable to parse episodes in the release, will need to be manually provided*), no longer 400. The
     rules are not asked again (the client asked); the grab's event and history carry `matchedById`. The page keeps
     decision 183's choice.

185. **A Grafana dashboard with the detail of Pulsar.** Hugo: a dashboard like one he showed (a detailed overview of
     topics, producers, subscriptions and consumers). Built as our own, for meloes' Pulsar, with his answers:
     (a) **every section, and whatever else is relevant** (Hugo): summary, topics, producers, subscriptions, consumers,
     storage; added: messages out per topic, messages in the period per topic, a table of subscriptions, acks,
     redeliveries and delayed messages per subscription, redeliveries per consumer, dead-letters left to look at
     (`<topic>-<subscription>-DLQ`, subscription `dlq`, decision 154) and the broker's connections. (b) **The broker
     publishes per producer and per consumer metrics** (Hugo): `exposeProducerLevelMetricsInPrometheus` and
     `exposeConsumerLevelMetricsInPrometheus` set to true in `standalone.conf` by the init script (the broker must
     restart). (c) **Folder Pulsar, "Pulsar · detalhe"** (Hugo), uid `pulsar-detalhe`, in its own ConfigMap
     `dashboards-pulsar-detalhe` (with `dashboards-pulsar` it would pass the 256 KiB a client-side apply keeps).
     (d) **Every namespace and topic by default, without the system topics** (`__change_events` and the other `/__`
     ones) (Hugo). Nothing of the dashboard he showed (its environments, data sources, namespaces or topics) is in
     the repo.

186. **The queue's filter.** Hugo: Activity → Queue should have a way to filter what is shown. With his answers:
     (a) **only the queue** (Hugo); (b) **free text** (Hugo): *Filter* keeps the items with every word written, in
     any column (series, episode and its title, release, quality, state and its messages, *stalled*, client,
     indexer), as decision 181's filter; *N of M items* says how many are shown, and *Nothing has "…"* when none;
     (c) **not kept** (Hugo): it stays while the queue is read again (every 20 s, on a change, after an action) and
     is empty once another page or tab is opened. While someone types, a new reading keeps the field's focus and
     caret. The tick for all, *Select a series…*, *Grab selected* and *Remove selected…* act only on the items shown.

187. **The consumers' state: non-persistent, checked at start and every hour, gone replicas cleared.** Hugo, on the
     `__compaction` backlog of the `consumers` topics (743 in Catasonarr, 778 in Cataudit) and the *gone* replicas
     piling up in the Consumers panel: the panel stays (decision 67), but (a) **the bug is fixed**: a replica that
     shuts down leaves the panel. The tombstone was written on shutdown, but a status sent every 10 s could still be
     sent after it (nothing stopped the periodic publishing), bringing the replica back; now no status is sent once
     the shutdown starts, the tombstone waits up to 3 s to be sent, and a failure is a warning, not a debug line.
     (b) **The topic is non-persistent** (Hugo, once it was clear the latest state is not needed at start: each
     replica says it every 10 s, and the state lives in the replica): no compaction, no `__compaction` cursor, no
     retention, no ~65 MB per app (143.5 B/s for 7 days); `consumers-retention-time` is gone. The persistent
     compacted `consumers` topics of before are deleted once, by hand, after the deploy (Hugo: a one-off, not
     something each app does when it starts); the apps are now found by their `consumer-commands` topic. (c) **Gone replicas are not shown** (Hugo): one that stops leaves at once (its
     tombstone), one that dies without a word when it stops answering (decision 188). (d) **Catapulsar reads under its own name** (Hugo: the
     reader must say which app reads): subscription and reader `catapulsar-consumers-<instance>`, no longer
     `reader-<random>` and a random consumer name; the apps' status producer is `<app>@<instance>` and their
     command reader `<app>-commands-<instance>`. (e) **The connections are checked when the app is ready and at
     every full hour** (Hugo), besides when asked; the actor is the app. (f) **A check where a dependency does not
     answer pauses automatically** the gates that need it (Hugo), so at start no message is delivered to fail
     while MongoDB is down; the 5 s pings resume them. (g) **A pause by hand is still lost when the pod restarts**
     (Hugo). Questions answered along the way: *Pause* stops the Pulsar consumer fetching (nothing is lost, the
     subscription's backlog grows; messages already received come back); *Check* pings MongoDB and Pulsar's admin
     API then, the 10 s status only repeats the last check; Cataudit notices MongoDB down when a write fails with a
     connection error.

188. **No more status every 10 s: on change, at start, every hour, and when asked.** Hugo: the 10 s status makes no
     sense if MongoDB problems are guaranteed to send an event and the status goes out at start and at every full
     hour. A replica now publishes its consumers' status when it is ready, at every check (at start, at every full
     hour, when asked), on every change (a pause by hand, MongoDB not answering, which is also the
     `consumer.paused` event, a resume) and when asked. With his answers: (a) **Catapulsar asks the replicas**
     (Hugo): a `report` command on `consumer-commands`, when it finds an app and while the Consumers panel is open,
     at most every 10 s, and the request for the panel waits 1.5 s for the answers; a `report` is not audited (it
     changes nothing). (b) **A replica is alive while it answers** (Hugo): one that answered neither the last report
     nor the one before is gone and not shown; one that stops sends its tombstone and leaves at once.
     `catacommons.consumers.status-interval` (10 s) stays only as the wait before trying again to open the topics.

189. **What each topic is, in Catapulsar and in Grafana.** Hugo asked to see each topic's kind (persistent,
     non-persistent, …). With his answers: (a) **Where**: Catapulsar's namespace topic list, its tree, and the
     topics table of Grafana's *Pulsar · detalhe*. (b) **What**: persistent / non-persistent, partitioned (and how
     many partitions), compacted, retention and TTL. (c) **Non-persistent topics are listed too** (before, the API
     dropped the scheme and treated every topic as persistent). (d) **Partitioned topics**: the topic, then its
     partitions under it. (e) **A non-persistent topic** can be seen, written to and deleted (audited). (f)
     **Compacted** = the compaction threshold that applies is above zero. (g) **Retention and TTL in the list and the
     tree** too (two calls per topic each time a namespace opens; with the compaction threshold, three, all at once,
     waited for at most 5 s). (h) **Grafana**: only persistent / non-persistent, a *Tipo* column read from the topic's
     name (`label_replace`); retention and TTL are not in the metrics. (i) **Creating a topic**: persistent or not,
     and its number of partitions. (j) **Short labels**: P / NP, ×3, C, R 7d, T 1h in the tree; *persistent*,
     *3 part.*, *compact*, *ret 7d*, *TTL 1h* in the list and the topic view. (k) **API**: a non-persistent topic is
     under `/api/v1/topics/non-persistent/{tenant}/{ns}/{topic}`; the persistent paths are unchanged. Decided on my
     own, to be confirmed: at most 32 partitions; a partitioned topic opens with its figures summed over its
     partitions (`getPartitionedStats`) and without the Backlog tab, and is deleted with its partitions; a partition
     has no delete button of its own; the retention and TTL shown are the applied ones (topic, else namespace, else
     broker); the bridge form's topic picker now lists non-persistent topics (by their real name) and partitioned
     topics too; a tenant named `non-persistent` cannot be reached by the persistent paths; the Housekeeping tab
     looks only at persistent topics (a non-persistent topic's subscriptions go with their consumers), without
     asking for the policies; the TTL is read with the admin API's blocking call (Pulsar 4.0 has no asynchronous
     one with `applied`), on virtual threads.

190. **A topic's full name, to copy.** Hugo: to use a topic he had to build its full name by hand. With his
     answers: the full name (`persistent://…` or `non-persistent://…`) is shown with a 📋 button that copies it
     (the full name only) in the topic view, in the breadcrumb and under each topic of the namespace's list.
     Decided on my own, to be confirmed: Catapulsar is served over plain http, where the browser has no clipboard
     API, so the copy falls back to a hidden text box and the copy command; a failed copy says so in the toast;
     one click on the name selects it whole. Asked along the way: Catapulsar and Cataponte have no `consumers`
     topic, neither the old persistent one nor the non-persistent one, because only Cataudit and Catasonarr turn
     consumer control on (`catacommons.consumers.enabled=true`); Catapulsar processes no messages, and Cataponte's
     bridges have their own control in the Bridges panel. Hugo wants **each Cataponte bridge as a consumer** in
     the Consumers panel: to be designed next.

191. **Each replica's connections, in a tab of their own.** Hugo: Catapulsar and Cataponte talk to Pulsar and
     MongoDB too, so their connections should show, even without consumers. With his answers: (a) a tab
     **Connections** in Catapulsar's Consumers panel; (b) every replica checks Pulsar's broker (the client),
     Pulsar's admin API, MongoDB and **the services outside** of each app: Catasonarr's download clients, indexers,
     Jackett and Plex; Catapulsar's Cataponte, Cataudit, Grafana and Alertmanager; (c) **when**: at start, at every
     full hour and when asked (no check every minute); (d) **between checks, a failure seen while working marks the
     connection down** (and an operation that works marks it up again); (e) a connection that goes down or comes
     back is an **audited event** (`connection.lost`, `connection.restored`) and a **Grafana alert**
     (`CatacumbasConnectionDown`, down for 15 min); (f) **Check all** checks every app; (g) a connection outside
     the platform **pauses nothing**; (h) **one commands topic per app**, `commands`, in every app, for the
     consumers and the connections (it replaces `consumer-commands`, deleted once, by hand, after the deploy);
     (i) the state goes on a **non-persistent `connections` topic** of its own. Decided on my own, to be
     confirmed: the checks of the services outside use the Test button of each (Catasonarr: the download clients
     that are on, the indexers with RSS or a search on, Jackett and Plex when on; the result is not kept, so an
     indexer's own health is untouched); Catapulsar's use its health indicators and Grafana's `/api/health`; the
     MongoDB probe is a class in each app (catacommons does not depend on Spring Data MongoDB); the Pulsar probe
     names are now `pulsar-admin` and `pulsar-broker` (the broker probe looks the app's events topic up through
     the client, 5 s at most); a check is now `connection.checked`, no longer `consumer.checked`; error messages
     are masked (`apikey=`, `token=`, `X-Plex-Token=`, `password=`, `user:password@`) before they go on the topic
     or in an event; one alert for every connection (`warning`, labels `app`, `connection`, `external`); the
     failures seen while working come from the exception handlers that already answer `503` when MongoDB is down
     (Catapulsar, Cataponte, Catasonarr) and from Cataudit's consumer (whose writes also mark MongoDB up again).
     Answers along the way: Cataponte's consumers are its bridges (one per bridge and replica), controlled so far
     in the Bridges panel; that is why it never had a `consumers` topic. **Decision 192, to do next**: each bridge
     (the `audit-<app>` ones too) as a consumer in the Consumers panel, Pause/Resume/Check as the others (a pause is
     not stored and the Bridges panel shows it); it pauses by itself while MongoDB is down (it stops delivering, the
     source's backlog grows) and while its destination refuses (today's hold-and-retry kept, the gate shows it).

193. **Import anyway, and the queue by series.** Hugo, on a Sailor Moon Crystal download blocked with *Not an upgrade*:
     there should be a button to import it even if it does not meet the criteria, and selecting series should also
     filter by them. With his answers: (a) **every rejection can be passed over**, *Not an upgrade* and *Invalid
     season or episode* included (Hugo); (b) a file already in the library for the same episode **goes to the
     recycle bin**, as for an upgrade (Hugo); (c) **one window per download, a row per file** (Hugo): **Import…** on
     an `importBlocked` item lists each video file with its size, quality, episode and why it was rejected; the
     files rejected are ticked (samples not), each with *As matched (S02E05)* or another episode of the series to
     choose, required when the import could not tell it; **Import** imports the ticked ones; (d) the queue filters
     **by series** (Hugo): a list next to *Filter* (*All series* or one), a **click on a series' name** shows only
     it, **Only these series** shows only the series of the ticked items; the **↗** beside the name opens the
     series' page (Hugo); (e) **not kept** (Hugo): like *Filter*, it stays while the queue is read again and is
     cleared once another page is opened. Decided on my own, to be confirmed: the API is Catasonarr's own `GET` and
     `POST /api/v1/queue/import/{downloadId}` (`{"files": [{"file", "episodeIds"}]}`; a file is named by its path
     inside the download); it waits for a refresh that is running, so a file is never imported twice; the `POST`
     answers `202` at once and the import runs in the background, one at a time per download (Hugo saw *Import*
     do nothing: twelve 630 MB files moved between the NAS's volumes take minutes, beyond the route's 5 min; the
     button now says *Importing N files…* until Catasonarr accepts, the queue shows how it went, and the log has
     `Import anyway of … asked by …` and `… done: N imported, M not`); the import runs in the grab's flow, as an
     automatic one, and is audited: `download.importStarted` by who chose, with
     `anyway: true` and the files, `episodefile.imported` with `importedAnyway` (the rejection passed over), then
     `download.imported` by who chose when every episode is in; a file that cannot be read is never imported;
     one episode per file can be chosen (a multi-episode file keeps its match); the files not ticked stay in the
     download and their rejection is not added to the queue's messages; *Import…* shows only on `importBlocked`
     items of a known series, as Sonarr's *Manual Import* (the API also takes a finished download in another
     state).

194. **Java 25.** Hugo, after Catapulsar stopped answering with the Consumers panel open (a virtual thread waiting
     inside `synchronized` kept the only carrier thread of its one CPU): what would moving to Java 25 take? Then:
     go ahead. Every app moves from Java 21 to **Java 25** (Temurin, LTS): `java.version` in each `pom.xml`, the
     build and run images of each `Dockerfile` (`maven:3.9-eclipse-temurin-25-alpine`,
     `eclipse-temurin:25-jre-alpine`) and the CI (`setup-java` 25). Spring Boot goes from 3.5.0 to **3.5.16**, its
     last release, the first able to read Java 25 classes being 3.5.5 (its OSS support ended in June 2026; Spring
     Boot 4 is another, larger step). Since Java 23 javac runs no annotation processor it is not told about, so
     catacommons and catarr (`spring-boot-configuration-processor`) and Cataponte (Lombok) say
     `maven.compiler.proc=full`. What it brings: JEP 491 (Java 24), a virtual thread blocked inside
     `synchronized` no longer keeps its carrier thread, the cause of the freezes. So `synchronized` stays (Hugo):
     the `ReentrantLock`s tried meanwhile in `UrlSetting`, `BackupRuns` and `ConsumerStatusService` went back to
     `synchronized` (the latter still waits for the answers outside it, so a request never waits for another's
     1.5 s), and the 9 other classes that wait for MongoDB or HTTP inside `synchronized` (Cataponte's
     `BridgeService` and `TrafficRecorder`, catarr's `JackettService` and others, Catasonarr's `CatasonarrFile`
     and others) stay as they are. Unchanged: Byte Buddy 1.17.5 (Mockito) already reads Java 25;
     Pulsar's client stays 4.0.3; the OpenTelemetry agent's `2` tag is its newest 2.x.

195. **Compact object headers.** Hugo, on what Java 25 really brings: yes to the one that can save memory. Every
     app's `JAVA_TOOL_OPTIONS` (their Deployments) adds `-XX:+UseCompactObjectHeaders` (JEP 519, a product option
     since Java 25): an object's header goes from 12 to 8 bytes, so objects are smaller, typically 10 to 20 % less
     heap where there are many small ones. A Java 21 image does not start with it, so it goes live only after the
     Java 25 images (decision 194) and is committed in a commit of its own. Measured in Grafana's JVM dashboard,
     before and after, per app: `jvm_memory_used_bytes{area="heap"}` and the live data after a full GC
     (`jvm_gc_live_data_size_bytes`), and the container's working set. Decided on my own, to be confirmed: the four
     apps at once, not one first.

196. **Imports: a bar, a safe order, never blocking; the queue's toolbar on one line.** Hugo: *Import* did nothing,
     then Catasonarr died; and while it imports there should be a bar with its percentage; and the queue's toolbar
     took two lines. What most likely happened: twelve 630 MB files were moved from `/downloads` to `/data`, two NFS volumes of
     the NAS, so each move is a copy of the whole file in one native call (`Files.move`), on a virtual thread,
     which kept Catasonarr's only carrier thread (one CPU) until it ended; the request waited (no sign on the
     page), and the pod stopped answering. With his answers: (a) **a bar in the queue's row** of a download being
     imported, in the Progress column: its percentage of the bytes of all its files and *Importing · file 3 of 12*;
     the queue is read every 3 s while one is; (b) **for every import**, automatic ones too; (c) **the three
     fixes**: the copy runs on a **platform thread** of its own (`catasonarr-copy`), the import only waits for it;
     it is **made in 8 MiB chunks** (`FileMover`, telling `ImportProgress` how far it got); and **in a safe order**:
     the new file is copied next to its place under a hidden name (`.<name>.partial`), only then do the files it
     replaces go to the recycle bin, then the new one is renamed to its place, then the original is deleted from
     the download; a failure or a restart half-way leaves the library as it was (before, the old file went to the
     bin first); the same volume is a rename, as before; the recycle bin moves through `FileMover` too, in case
     it is on another volume; (d) the toolbar: *Select a series…* is gone (filter the series and tick all), the
     buttons are **icons** with their words as tooltip (refresh, RSS, only these series, grab, remove, clear), and
     *Filter* and the series list are narrower: one line from 1280 px. Decided on my own, to be confirmed: one
     copy at a time (imports already are); *Import anyway* runs on a platform thread too and answers `202`
     (decision 193); the bar is the shared `progressBar` (decision 172); a copy keeps the file's modification
     time.

197. **Activity → Needs attention and Stalled.** Hugo: there should be a section only for the downloads that are not
     fine yet. With his answers: (a) **tabs of their own** in Activity: *Queue · Needs attention (n) · Stalled (n) ·
     History · Blocklist*; (b) **Needs attention** holds the downloads whose import is blocked or failed, that their
     client or Catasonarr warns about (an error, missing files, the content path, …) and those of an unknown
     series, **each with why and which files exactly** (the queue's messages, file by file), *Import…* when blocked
     and *Remove…*; (c) **Stalled in a tab of its own**, with why it is still: **each file and how much of it is
     there** (skipped files marked), **seeds and peers** connected and in the swarm, when someone last had it all,
     **each tracker's status and message** (e.g. *unregistered torrent*; DHT, PeX and LSD left out) and **since
     when** no data came (the client's last activity) and its speed; and **Force resume** (qBittorrent's *Force
     resume*, Transmission's *Start now*; audited, `download.forceResumed`) or **Replace…** (removes the torrent and
     its files, blocklists the release, searches for another, decision 157); (d) **the number beside Activity** in
     the sidebar counts only *Needs attention*; (e) **alerts after 12 hours**, for both:
     `CatasonarrDownloadNeedsAttention` (in place of `CatasonarrImportBlocked`, 1 h) and `CatasonarrTorrentStalled`
     (was 6 h), from `catasonarr_download_problem{problem}`, which now says `importBlocked`, `failed`, `warning`,
     `unknownSeries` or `stalled`. The API: Catasonarr's `GET /api/v1/queue/attention` (the two counts), `GET
     /api/v1/queue/{downloadId}/health` (files, seeds, peers, trackers, last activity, as `TorrentHealth`, read from
     qBittorrent's `torrents/files`, `properties`, `info` and `trackers`, or Transmission's `torrent-get`) and `POST
     /api/v1/queue/{downloadId}/force-resume`; each queue row says its `problem`. Decided on my own, to be
     confirmed: the downloads stay in *Queue* too; a blocked import whose series is unknown counts as blocked (its
     message says the series); the tabs are read again every 30 s, the sidebar's number too; the health of a
     stalled torrent is asked of its client each time the tab is drawn.

198. **Which notices are shown.** Hugo: the notice at the bottom right for *RefreshMonitoredDownloads* (Seerr's
     command, with the API key, every minute) is too frequent and says too little; which notices appear should be
     a choice. With his answers: (a) **a list in Settings → General → Notices**: every kind of change seen
     (`<entity>.<action>`, e.g. *command received*, *series updated*) by **who made it**, a column each: *People*
     (signed in), *API keys* (Prowlarr, Bazarr, Seerr, Homarr) and the app itself; ticked is told, **Save** keeps it;
     (b) **Don't show again** on each notice, which stops telling its kinds by that maker; (c) **kept in MongoDB**
     (`catasonarr_notices`, one document `notices`: the kinds hidden, `<entity>.<action>@<user|apiKey|app>`, and the
     kinds seen), so it holds in every browser, it is in the backups with the settings, and each change is
     audited (`notices.changed`, before and after); (d) **hidden from the start**: the commands sent with an API key
     (`command.received@apiKey`, `command.cancelled@apiKey`), until changed; (e) in **catarr**, for Catasonarr and
     Cataradarr: `NoticeService`, `GET`/`PUT /api/v1/notices` (Dex session only), the filter in `live.js` and the
     section in `system/notices.js`. Decided on my own, to be confirmed: the kinds listed are those seen since
     (catarr's `CatarrEvents`), so a kind appears in the list after it first happens; the app's own background runs
     (`rss`, `recyclebin`, `command` by the app, `task`), never told since decision 153, are shown greyed out; a
     notice with a button stays 10 s instead of 6; a change of the rules is not itself told in a notice (the button
     or Save says it).

199. **Search for missing on the calendar.** Hugo: the calendar should have Sonarr's *Search for missing*. With his
     answers: (a) **as Sonarr's**: the episodes shown (the month's six weeks, the week or the agenda's four weeks)
     that **aired, have no file, are monitored and are not in the download queue** (the calendar's *missing*, red);
     (b) **asks first with how many** (*Search for 7 missing episodes?*), then one `EpisodeSearch` with them; (c) in
     **the calendar's toolbar**, beside *iCal feed*, with the count: *Search for missing (7)*, off when there are
     none. Decided on my own, to be confirmed: with *Unmonitored* on, the unmonitored episodes shown are still left
     out; an episode on air now (amber) is not missing yet.

200. **IMDb as the second source.** Hugo: IMDb is updated more often than TVmaze, so it should be a second source
     for everything Catasonarr takes from TVmaze; he liked both IMDb's daily files and OMDb, with a cache on disk and
     in MongoDB. TheTVDB (Sonarr's source, through Sonarr's own proxy, Skyhook) was weighed: its API v4 asks each
     user for a paid subscription (a PIN), so it is left out (Hugo: paying is out of the question); Skyhook is
     Sonarr's service, not a public API. With his answers: (a) **IMDb's daily files** (non-commercial datasets,
     personal use): `title.episode`, `title.basics`, `title.ratings`, `title.akas`, checked every 6 hours (task
     *IMDb's files*), downloaded with `If-Modified-Since` to **a PVC on meloes** (`catasonarr-imdb`, 3 Gi,
     topolvm) only when changed, and read line by line on a platform thread of their own (task *Read IMDb's
     files*, with its progress) into `catasonarr_imdb_titles`: every series (for searching), and only the
     library's series in full (episodes, ratings, names in other countries); read again too when a series was
     added; (b) **OMDb** for what the files lack, the day each episode aired: its key in **Settings → General →
     IMDb, as Jackett's** (tested on save, never shown, logged nor in an event; audited `omdb.saved`), at most 900
     requests a day (`catarr.imdb.omdb-daily-budget`; its free key allows 1,000), every answer kept in
     `catasonarr_omdb_cache` (a season airing asked again daily, the others once); (c) **IMDb wins** where it says
     something: the series' rating, year, runtime, genres and end; each episode's title, runtime and day of airing
     (OMDb's day, **TVmaze's time of day and zone**); **a placeholder title** ("Episode #3.1", "TBA") **never
     replaces one**; (d) **the numbering stays TVmaze's** (TheTVDB's in most series, which the indexers search by):
     IMDb joins a season only when it has as many episodes or more under the same numbers, adding the ones TVmaze
     lacks; a season IMDb numbers otherwise keeps TVmaze's and the series' page names it, with **Number as IMDb…**
     (per series, asks first, audited `series.numberingChanged`, then refreshed: TVmaze's episodes take IMDb's
     seasons and numbers in order, keeping their files); (e) the page shows **IMDb's rating and votes** of the
     series and **of each episode** (linking to IMDb), marks **each value that came from IMDb**, and the Series list
     **orders and filters by rating**; Add series' search also finds, by IMDb's names (the original included), the
     series TVmaze's and TMDB's did not (the five most voted, read from TVmaze by their IMDb id); (f) **not backed
     up**: IMDb's files and OMDb's answers come again; OMDb's key
     (`catasonarr_omdb`) and what came from IMDb per series (`catasonarr_imdbseries`, with the numbering chosen)
     are; (g) **in catarr** (`com.catacumbas69.catarr.imdb`, `system/imdb.js`), for Cataradarr too; the join is
     Catasonarr's (`ImdbMerge`, `ImdbSource`). Decided on my own, to be confirmed: the series' names (decision 146),
     summary and pictures stay TVmaze's and TMDB's; IMDb's adult titles are left out; an episode only IMDb has gets
     a TVmaze id of its own, minus its IMDb number, and stays the same episode (with its file) once TVmaze has it;
     the refresh also reads a series when IMDb's files changed it (votes aside, as they change daily) or OMDb is due
     for a season airing (an episode aired in the last 30 days or to come); *Check now* in Settings checks the
     files at once (it reads them only when changed or a series was added); numbered as IMDb, TVmaze's episodes past
     IMDb's last go on from it; the footer credits IMDb and OMDb.

201. **Smaller buttons, a Notify switch, the Queue without the troubled.** Hugo: the buttons could be smaller; a
     notice needs no button, but a small switch that, on, means notify; the downloads in Needs attention or Stalled
     need not stay in the Queue. With his answers: (a) **every button** of the application is 30 px high (was 38),
     13 px type; (b) **the notice's *Don't show again*** (decision 198) **is a small switch, *Notify***, on as it
     comes: off stops telling those kinds of change by who made them, on again tells them again (the same as
     Settings → General → Notices; audited `notices.changed`); `toggleSwitch()` in catarr's `dom.js`; (c) **the Queue
     page** leaves out the downloads Needs attention or Stalled show, its count too; **Sonarr's API**
     (`/api/v3/queue`) keeps them all, as Seerr, Homarr and Bazarr expect. Decided on my own, to be confirmed: the
     fields (inputs, selects) are 30 px too, to line up with the buttons; the icon buttons (Queue's toolbar, the
     calendar's arrows) 30 px square; the switch is 28 × 16 px, the accent when on; the notice stays 10 s.

202. **Series → Library check.** Hugo: System → Health, which shows the series' "health", has the wrong name and
     place: he had forgotten it and would never look for it under System. With his answers: (a) it moves **into
     Series**, a tab beside the list: **Series | Library check (n)**, n being the series that may be in another
     series' folder; (b) its name is **Library check**; (c) the Series list says it in a line above when there are
     some (*⚠ 34 series may be in another series' folder: Library check*); (d) **Sonarr's `/api/v3/health`** keeps
     its warning, as Homarr reads it. Decided on my own, to be confirmed: the old address `#/system/health` opens
     the Library check; System keeps Now, Scheduled, History, Dashboard and Backups; the page is the same as
     before (Sonarr's checks that warn, then the series with why, *Fix match…* and *Rescan*; the files that fit no
     episode are in the tooltip of *Why*), now `series/check.js` (`system/health.js` goes).

203. **Compare numbering.** Hugo: 'Allo 'Allo! (23 of 86 files fit none of its episodes) may be right with IMDb's
     numbering; he wants to see it before changing it. With his answers: (a) **both** a button of its own on the
     series' page, **Compare numbering…** (whenever IMDb has its episodes), and **Number as IMDb…** / **Number as
     TVmaze…** open the preview, the change being made from it (*Number as IMDb* / *Cancel*); (b) **every
     episode** in a row: as numbered now (season and number, title, day), as it would be (IMDb's season and number,
     title), **its file** and whether its name fits now and would (✓ → ✗); the episodes only IMDb has; (c) **the
     folder's files that fit no episode now**, with those that would fit; changing nothing (`GET
     /api/v1/series/{id}/imdb/preview`, `ImdbPreview`). Decided on my own, to be confirmed: numbered as IMDb, the
     preview shows the way back to TVmaze's numbering (TVmaze read again); the rows that change are tinted; the
     files that would fit are listed first; a file's name is read by the parser, as an import reads it.

204. **One Refresh, ▾ Only rescan.** Hugo: Refresh and Rescan side by side are a strange mix (a refresh rescans the
     folder at its end, so a rescan is part of it). With his answers: (a) **one button, Refresh**, which does both as
     before, with **▾** beside it for **Only rescan the folder** (files new, changed or gone, without the internet);
     (b) **the same on the Series list**: *Refresh all* ▾ *Force refresh all* (the pictures again too) and *Only
     rescan the folders* (was *Rescan all*, decision 160); (c) **and in the Library check**: each series' *Rescan*
     becomes *Refresh* ▾ *Only rescan the folder*; `splitButton()` in catarr's `dom.js`. Decided on my own, to be
     confirmed: *Force refresh all* went behind the ▾ too; the choices close on a click elsewhere, Escape, or once
     chosen; the tooltips now name IMDb among what a refresh reads.

205. **Names Catasonarr did not read.** 'Allo 'Allo!'s 23 files that fit no episode were neither another series'
     nor numbered otherwise: their names are `Season #1/Allo Allo - 101 - The Fallen Madonna.avi` (season and
     episode written together after the series' name; Sonarr's parser reads such a number only at the start of the
     name, and a season folder only without `#`) and specials with their title only. The preview also showed that
     pairing TVmaze's and IMDb's episodes by order goes one off when one side has an episode more. With Hugo's
     answers: (a) **`Season #1` is a season folder** and, in one, **a number of three digits after the series'
     name whose first is the folder's season** is that season's episode (`101` is S01E01) — in Catasonarr's own
     fallback (`NameFallback`), so Sonarr's parser and its tests stay as they are; (b) else **the episode's title in
     the name** (specials included; the folder's season first, the longest title, one episode only); (c) **TVmaze's
     and IMDb's episodes are paired by title, then by day of airing (OMDb), then by order in a season** only when as
     many are left on each side, for the join and for *Number as IMDb*; (d) **files not recognised are said apart**:
     when most of those files bear the series' own name or its folder's, the series is no other's, its line says
     *N of M files not recognised*, with *Compare numbering…* (each episode beside its file, and the files that fit
     none) instead of *Fix match…*, and Sonarr's health check says it apart (`SeriesFilesNotRecognisedCheck`).
     Decided on my own, to be confirmed: a title shorter than 5 letters is not looked for in a name; a season
     paired otherwise is the only *numbered otherwise* (one with fewer episodes on IMDb is not); numbered as IMDb, an
     episode IMDb does not know follows the one before it; the manual choice of files (an *Import…* for them) is
     not made yet.

206. **Import files….** For the files a rescan still does not recognise (decision 205). With Hugo's answers: (a)
     **Import files…** on the series' line of files not recognised, in the Library check and in *Compare
     numbering…*: each file of the folder no episode has, with its size and **its episode guessed** (its name read,
     the "101" in a season folder, the episode's title in it; changeable in a list by season), ticked when guessed;
     the ticked ones are **imported where they are** with their episodes, in the background, an episode's file
     already there going to the recycle bin as for an upgrade (`EpisodeImporter.importInFolderChosen`, audited as
     any import, `importedAnyway: Chosen by hand`); (b) **renamed to the series' format once imported** when
     *Rename to the series' format* is ticked (it is at first), as Rename… does; (c) **Ignore**: a file that is no
     episode (an extra, a trailer) is left alone by a rescan and counts in no Library check; the window lists those
     ignored with *Not ignored* (`catasonarr_ignoredfiles`, backed up, audited `series.filesIgnored`). Decided on my
     own, to be confirmed: one episode a file chosen in the list (a guess of two, e.g. S01E01-E02, is kept as is);
     an episode that has a file says so in the list; Ignore and Not ignored apply at once and the window opens
     again.

207. **What stays while a list scrolls.** Hugo: in Interactive search the filter should not scroll away with the
     releases. With his answers: (a) **Interactive search** keeps at the top, while its releases scroll, **the
     indexers' line** (*200 releases from 31 of 33 indexers…*, open or not), **the filter with Only approved** and
     **the table's headings** (which sort), these under the other two; (b) **Import files…, Compare numbering… and
     Import anyway** keep their headings at the top while their rows scroll. Decided on my own, to be confirmed: the
     headings follow the height of what is above them (the indexers' line opened makes it taller).

208. **The Activity badge at once.** Hugo: the number beside Activity was not updated after a download was removed;
     it was read only every 30 s (the tabs' numbers were, the page being drawn again). With his answers: (a) it is
     **read again at each live change of a download** (`queue` or `download` events: removed, failed, completed,
     imported, here, in another browser or by Catasonarr itself), a burst reading it once; the 30 s stay for what
     tells no event, such as a torrent that stalls; (b) it **counts Needs attention and Stalled together**, its
     tooltip saying how many of each. `core/live.js` gets `liveWatchers`, what an application's pages follow in every
     change whatever page is shown; Catasonarr's `main.js` adds the badge there (`attentionBadgeSoon()`). Decided on
     my own, to be confirmed: read 400 ms after the last change of a burst, as the badge of what runs.

209. **File name formats.** Hugo: files such as `Carnivale - 2x19 - Damascus.avi` are not linked; there should be a way
     to see, add and manage such formats. Sonarr's parser already read `2x19`, as S02E19; what it means here is
     season 2 and the 19th episode of the whole series (S02E07: season 1 has 12), so the number is the problem, not the
     form. With his answers: (a) **formats per series and a general list**, a series' tried before the general ones;
     (b) **written as a model with tags**, with a place to see the tags available: `{series}`, `{year}`, `{season}`,
     `{episode}`, `{lastepisode}`, `{absolute}` (the number in the whole series), `{lastabsolute}`, `{date}`,
     `{airyear}`, `{airmonth}`, `{airday}`, `{title}`, `{quality}`, `{group}` and `{any}`; the numbers mean the episode
     in its season, in the whole series, or its air date; the text between the tags matches in any case, a run of
     spaces, dots, underscores and dashes matches any such run, the video extension is left out, anything may follow
     the last number after a separator, and a format ending in a text tag reads to the end; a format is refused with
     why when it cannot find an episode or is written wrong (`NameTemplate`, `NameTags`); (c) **Sonarr's built-in
     formats are shown, not changed**, each with what Sonarr's source says it is for and a name it reads, taken from
     Sonarr's own tests (`formats/builtin-formats.tsv`, 89 of 98; `BuiltInFormatsTest` checks each is read by its own
     expression first), and a series can turn each off; (d) **in Settings → Media → File name formats** (the general
     ones, the tags, the test of a name, the built-in ones) and **a series' Edit… → File name formats…** (its own,
     the general ones it uses, the built-in ones it uses); (e) **they read the files on disk (rescan, Import files…,
     Library check, Compare numbering…), the files that come from the downloads and the releases' titles**; (f)
     **Hugo's formats always win**: the series', then the general ones, then the built-in ones, the first that reads a
     name deciding; (g) **trying a format**: a name to test it on, and on a series the preview of what it would read in
     its files no episode has, and how many would then have one. `NameFormats` keeps them in `catasonarr_nameformats`
     and each series' choices in `catasonarr_seriesformats` (both backed up; audited `nameformat.added`, `.updated`,
     `.deleted`, `.reordered`, `series.nameFormatsChosen`); API under `/api/v1/nameformats` and
     `/api/v1/series/{id}/nameformats`. Decided on my own, to be confirmed: a release's title is read only by a format
     with `{series}` (and a series' format only when the title it reads is that series'), so a search never takes
     another series' release for this one; a format without `{season}` takes a file's season from its folder (`Season
     #2`); a date read by his format finds the episode in any series, not only a daily one; `{episode}` and
     `{absolute}` are not both in one format; formats are read again from MongoDB at most every 30 s; the formats'
     order is set with ↑ ↓; a format can be turned off and kept; Import files… says *one of your file name formats*
     when one guessed the episode; the built-in list is folded, with a filter; the formats' window opens over Edit…,
     which keeps what is not saved.
     Then, by Hugo's choice, the pages say *Built-in formats*, not Sonarr's: Catasonarr runs them itself, and a small
     note there says that they come from Sonarr's source.

210. **Compare numbering… in one window.** Hugo: the window scrolled as a whole besides its episodes and files, which
     is awkward to use. Now the window itself never scrolls: the episodes take the room left and scroll inside it,
     the files that fit no episode scroll in theirs below, and the buttons are always in sight. Decided on my own, to
     be confirmed: the window takes at most 92% of the screen's height; the files' list keeps at most a fifth of it.

211. **A click closes a notice.** Hugo: the notices at the bottom right cover what he is doing; a click on one should
     close it, except on its *Notify* switch. So it is for every message shown there (changes, results and errors), in
     catarr's `core/dom.js` (`closeToastOnClick`), also while a dialog is open, when the browser would let the click
     through to what is under it. Decided on my own, to be confirmed: the click does nothing to what is under the
     message; selecting its text, to copy an error, does not close it; the times stay (10 s with the switch, 6 s
     without).

212. **A general format that would misread other series.** The form to add a general format gave as its example
     `{series} - {season}x{absolute} - {title}`, right for Carnivàle only: as a general format it would win over the
     built-in ones and read every series' 2x16 as the 16th episode of the whole series. By Hugo's choice the general
     form's example is now by date (`{series} - {date} - {title}`; a series' form keeps Carnivàle's), and a general
     format with `{season}` and `{absolute}` shows a warning, which sends to the series' Edit…. Decided on my own, to be
     confirmed: it warns while the format is written and beside it in the list while it is used, but does not refuse it.

213. **Everything that happened.** Hugo asked where the notices ("18 changes: 17 episodefile added, 1 series rescanned")
     can be looked up, and for a list with the whole history. With his answers: (a) it is **read from Cataudit**, which
     already keeps every event for good: nothing is stored twice, and what happened before is there too; (b) it is
     **inside Activity → History**, a choice between *Downloads and files* (Sonarr's, as before) and *Everything*; (c) it
     can be **filtered** (kind, who, text, days), each change **opened** (before and after, a rescan's files not added
     with why), and narrowed to **all that came with it** (its tracking id) or **one series**, also from the series' page
     (*All changes*); (d) a notice's **See…** opens it on the changes that notice told, by their kinds and times.
     Catasonarr asks for its own events only (`ChangesService` in catarr, `GET /api/v1/changes` and `/kinds`, Dex
     session), and the page builds it in `activity/changes.js`; catarr's notices find the list through `APP.changes`.
     Cataudit's search gets `kind`, `without`, `text`, `seriesId` and `who`, and `GET /api/v1/audit/kinds`: it is
     deployed with, or before, Catasonarr. Decided on my own, to be confirmed: the scheduled tasks and the commands of
     API keys are left out until asked for (*All, background runs too*), as Seerr's alone come every minute; newest
     first, 50 a page, not sortable; the filters are in the address, so a reload or a copied link keeps them; See… opens
     another tab when a dialog is open; when Cataudit does not answer the page says so (`424`, as a 5xx would say that
     Catasonarr is down).

214. **A Refresh in the History.** Hugo: the list of everything that happened should have a refresh button. It reads the
     list again, with the same filters and page. Decided on my own, to be confirmed: *Downloads and files* has it too;
     both lists still update by themselves on the first page.

215. **Pages that do not shift.** The pages of everything that happened are counted from the newest change, so changes
     made while Hugo went from one page to the next pushed the list down and showed some twice. He asked to avoid it:
     the pages after the first stop just after the newest change the first one showed (`to` in the search, `until` in
     the address, so a reload or a copied link keeps it). The first page is always the newest; *Refresh* on a later page
     takes the newest change's instant again. Decided on my own, to be confirmed: the later pages say *as of* when; a
     change that Cataudit stores late, with an earlier time, can still shift them.

216. **Far pages as quick as the first.** Hugo asked for this list to be optimized and, of what was offered, chose the
     paging and to count only with the first page; every detail still comes with the list, the kinds' filter and the
     text search stay as they were (text always searches everything). Each page counted every change of Catasonarr
     and then passed over the pages before (`skip`). Now *Next* asks what is older than the last change shown
     (`olderThan=<time>_<id>`) and *Previous* what is newer than the first (`newerThan`), and the pages after the first
     ask not to count (`count=false`, `total` `-1`), keeping the first's total. Cataudit gets the index `app_time_id`:
     the order is by time and then id, and without the id in the index MongoDB sorted every change of the app for each
     page, the first included. The place is in the address, so a reload counts once and shows the same page; a link
     without it, and *Refresh* on a later page, still use `page`. Nor can a change stored late shift the pages any more
     (what decision 215 left). Decided on my own, to be confirmed: the index, which is made when Cataudit starts; `page`
     stays in Cataudit's API, as Catapulsar's audit uses it. Not measured with Hugo's data.
217. **Statistics, with Tautulli.** Hugo asked for a zone of statistics, with charts; Tracearr was set aside, since
     Tautulli already runs. He chose the four pages, the data per person, and that the menu only shows with Tautulli's
     key set and validated, always with audit events. (a) **Tautulli** (catarr's `tautulli`): the address and the key
     are kept only once Tautulli accepts them (Settings → Tautulli) and shown as `********`; the menu comes at once,
     in every browser, and goes when the key is removed. If Tautulli stops answering or refuses the key later, the menu
     stays and the pages say so and how old the figures are. The key goes in the body and a header of a POST, never in
     the address: the traces in Tempo keep addresses. The key kept is not sent to another address; redirects are not
     followed. (b) **Read every hour** (System → Tasks → *Read Tautulli*): everything the first time, then the last 7
     days again, since an episode left halfway may have been finished; each viewing has Tautulli's id (`reference_id`),
     so reading twice keeps it once. Only what Tautulli marks watched to its end counts, for the hours too. Kept in
     `catasonarr_viewings`: the person's name, the episode, when and for how long; never the address nor the device.
     Not backed up (Tautulli has it); the address and the key are. (c) **Space**: the largest series, by quality, by
     codec, and how the library grew. Its size is kept once a day from now on (`catasonarr_space`, backed up); before
     that, the growth is of the files still here, by when they arrived. (d) **Watched**: hours over the time, the most
     watched series, by person; a click on a series says who and when. (e) **Unwatched**: the series with files no one
     watched for 6, 12 or 24 months, counted from the last viewing or, when there is none, from the last file; it only
     shows, nothing is deleted. A series is found by the title Plex gives it, the library's title or its other names;
     titles that match none are listed, and one that can be two series counts as watched for both. (f) **Downloads**:
     grabbed and failed, by week, and the indexers that give and fail the most, from the history; a season pack is one
     download. (g) **Events**: `tautulli.updated`, `.removed`, `.tested`, `.lost`, `.restored`, `.synced` (each hour,
     with how many), `statistics.recorded` (each day); names and titles are in none. `.synced` and `statistics` are
     background: left out of *Everything* until asked for, and never told in a notice. Decided on my own, to be
     confirmed: Settings → Tautulli as a tab of its own; the viewings read stay when the key is removed; Tautulli among
     Catapulsar's connections, with their alert; the size's day is UTC; on a phone the menu's icons slide, since they no
     longer fit. Not measured with Hugo's data.
218. **A summary of what happened.** Hugo asked for a summary of the events by kind, and how many viewings in all, in the
     history. *Summary*, in History → *Everything*, keeps the list's filters and shows the total, the events by day and
     how many of each kind, the most frequent first; a click on one opens the list on it. Cataudit counts them, in one
     reading, only when it is opened (`GET /api/v1/audit/summary`), with the days of the browser's time zone. Without
     days chosen it is of the last 30. The viewings are counted from those kept, by the day they were watched, not from
     the hourly events; they follow only the days and the series, which the page says when there are other filters, and
     are not there without Tautulli's key. A click on them opens Statistics → Watched on the same days. Decided on my
     own, to be confirmed: past 92 days the chart is by month; the summary does not change by itself while it is open.
219. **Recyclarr's web UI.** Hugo wanted Recyclarr's own page, which it has since 9.1. Route
     `recyclarr.catacumbas69.com`, login only through Dex (its fifth client, secret `media/recyclarr-oidc`, by
     `dex-secret.sh clients`), straight there with no page in between. Recyclarr lets in whoever Dex does, and Dex has
     one user; with a second one, `RECYCLARR_AUTH_OIDC_ALLOWED_SUBJECT` is needed. It trusts our CA through
     `SSL_CERT_FILE`. The image is pinned, 9.3.0 (it was `:9`): Hugo is to choose when each app is updated, with
     Renovate, next. 9.3.0 brings the login's new callback, `/auth/oidc/callback`, and a security fix. The profiles are
     still changed in the repository: `recyclarr.yml` is mounted read-only.
220. **When a file arrived.** In the first chart with Hugo's data the library grew from nothing to 12.6 TB in November,
     when Catasonarr read it: a file found on the disk was given the day it was found. The growth before that was false
     and, worse, a series no one ever watched would not have been *Unwatched* until a year after. Of the file's date,
     the old Sonarr's database, or both, Hugo chose the file's date on the NAS. A file found by a rescan or matched
     again has it from now on; one imported from a download keeps the day it was imported. Those already there are
     corrected once, at the first start that reads the NAS (System → Tasks → *Correct the files' dates*; event
     `episodefile.datesCorrected`, with how many). A date before 2000, or later than when the file was found, is not
     believed. The *Added* of an episode and the Series page's order by the newest episode follow. A file copied without
     its date still has the day of the copy. Also: Tautulli's test says when the name is not known, and that a `.local`
     one does not work from meloes.
221. **What was watched in a month.** Hugo asked to click a column of Statistics → *Watched* and see what it holds. Under
     the chart comes one plain list, the newest first: the series and episode, when, and who; the newest 500 of a longer
     one. The same column again, or *Close*, closes it; the tables of series and people under it keep the whole period.
     `GET /api/v1/statistics/viewings` takes no `title` for every series. Films stay out of Catasonarr: Cataradarr will
     show them the same way.
222. **Who chooses when an app is updated.** Hugo wants a list of the new versions and to choose each one, with a web UI
     and no company with access to his repository. (a) **Renovate**, run on meloes by **mogenius' Renovate Operator**
     (Application `renovate`, manual Sync, namespace `renovate`): every day at 06:23, or from its web UI,
     `https://renovate.catacumbas69.com`, through Dex. It was preferred to Kargo, which promotes versions between
     environments (there is one) and does not look at charts in this way. (b) **Nothing opens on its own**: each update
     waits in the issue *Dependency Dashboard* on GitHub; a ticked box brings its pull request at the next run, the
     merge is always Hugo's, and ArgoCD applies it. A version is told three days after it came out, where the registry
     says when: `ghcr.io` does not. (c) **Security fixes do not jump the queue**, as first agreed: that relies on GitHub's
     alerts, which know neither container images nor charts. (d) It reads only `microshift/` (`renovate.json5`): K3s
     has Flux, the GitHub Actions Dependabot (decision 88); our own images and the Java dependencies are left out.
     (e) **Every version is exact.** Tempo, Loki, Alloy, cert-manager, trust-manager, Dex and the MongoDB operator
     followed `*` and updated by themselves, and the Java agent the tag `2`: now each is at the version that ran on
     2026-12-27. This replaces what decisions 86, 97, 98 and 104 say of `*`. (f) The token is Hugo's, fine-grained, for
     this repository only (`renovate-secret.sh`), so the pull requests are in his name and GitHub does not notify him
     of them; the commits' author is written in the job, or Renovate would put his email there. The operator's rights
     stop at its namespace.
223. **What Recyclarr changed.** Its changes were told as *API key (address)*, as Seerr's or Prowlarr's. Through
     `/recyclarr`, which only it uses, they are now by `api-key@recyclarr`: *Recyclarr* on the pages, with its own choice
     in Activity → History → *Everything*, who (`who=recyclarr` in Cataudit). It is still one of the API keys, for that
     choice and for the notices' rules. The changes before this keep the address. Its runs (System → History) said they
     took 30 seconds more than they did, the wait that tells a sync has ended: they now end at the last request; and one
     that changed nothing says *Nothing changed*, as a sync that finds everything as in `recyclarr.yml` only reads.
224. **A Refresh in System → History**, asked for by Hugo, as the one in Activity → History (decision 214): the runs read
     again with the same filters and page. The first page still updates by itself when a run ends.
225. **Pulsar's volume was full.** On 2026-12-28 the apps could not send: *Not enough non-faulty bookies available*. The
     10 GB volume was full, so the bookie had stopped writing, by its files since 24 December, 10:45. The topics held
     1.8 GB; 6.2 GB were BookKeeper's **journals**, which keep 5 old files of up to 2 GB each. (a) The volume is
     **50 GB** (Hugo; 148 GB were free on meloes), enlarged while running, and Pulsar wrote again without a restart.
     (b) The journals stay as they are (Hugo): at most about 12 GB. (c) `catasonarr/pages`, the biggest topic, keeps
     its 7 days (Hugo). (d) **No alert had come**: `PulsarStorageFailing` counts failed writes, and there were none, as
     no ledger could be opened. New: `CatacumbasMessagesNotSent` (critical: an app gave messages up) and
     `VolumeNearlyFull` (warning: any volume on meloes' disk over 80 % for 15 minutes). (e) What the apps gave up is
     not in the audit, only in their logs.
226. **The events back, and the alerts by email**, both asked for by Hugo after decision 225. (a) An app that gives an
     event up writes it whole in its log, and Loki keeps it 30 days. `microshift/apps/pulsar/replay-events.py` reads
     them there and sends them to `cataudit/audit`, as the bridges do; Cataudit keeps each on its own day and ignores
     one it has. The apps' own topics are not used, so the pages do not tell old changes as new. (b) Alertmanager
     sends our alerts (`source="catacumbas69"`) by email through iCloud: when they start, once a day while they last,
     and when they pass; not the chart's own. The address and the app-specific password are only in the Secret
     `monitoring/alertmanager-email` (`alertmanager-secret.sh`), never in git. An alert that meloes is down cannot
     come from meloes.
227. **One connection check an hour.** Of the 468,620 events the apps gave up between 24 and 28 December, 415,010 were
     `connection.checked`. Every app checks its connections at every full hour (decision 191), and a timer that fired
     less than a millisecond before the hour found the hour still to come and asked again with no wait, until it turned:
     in a simulation, 666 checks as the median. It happened every hour in every replica, with all the connections
     (MongoDB, Pulsar, download clients, indexers) checked each time, since decision 191; it filled the audit and wrote
     to Pulsar's journals (decision 225). `ConnectionMonitor.untilNextHour` now takes the hour after in the last minute
     of an hour. It is in catacommons, so every app is rebuilt. Of the lost events only those that tell something are
     put back: not the checks, nor the runs of tasks, nor the import tries of a blocked download.
228. **The histories' filters in one button**, asked for by Hugo: Activity → History wrapped to a second line. (a) What,
     Who and Days are in a **Filters ▾** panel with how many are on, as on the Series page (decision 178), and each one on
     is a chip whose × takes it off; the two date fields stay (Hugo). System → History has the same (Hugo): Kind, Outcome
     and Task. The panel stays open while its choices redraw the list. (b) *Refresh*, *Previous* and *Next* are signs,
     ⟳ ‹ ›, with their name in the tip and for screen readers, and the page is told as `2 of 3 (119)`; since when the
     pages are frozen is in its tip. (c) The row never wraps on a computer: the search narrows first, then the chips are cut
     short, and the count stays on the button. On a phone the chips have a line of their own.
     `core/filters.js` holds the panel, for any list to use.
229. **The year under the charts**, asked for by Hugo: *How it grew* over many years said Sep, Jun, Mar, Dec and no year,
     which was only told in January, and January was seldom among the months written. The year is now on a second line
     under the first label of each year, when the chart is not all in this year, in every chart (Statistics and the
     history's Summary). Months are written in steps of 1, 2, 3, 6 or whole years, so over many years it is the same
     month each time, that of the last point.
230. **The last point says its value**, asked for by Hugo: *How it grew* has the space used now written at its dot, above
     it, or under it when the line comes down to it. The chart's values, there, on the pointer and in its table, have
     two decimals; the axis and the figures at the top stay as they were.
231. **A person's series**, asked for by Hugo: a click on a person in Statistics → Watched lists the series they watched in
     the page's time, the most watched first: hours, episodes, when the last one was started, and a link to those in the
     library. They come with `GET /api/v1/statistics/watched` (`people[].series`), counted over every viewing, not
     cut at 500 as `/viewings` is. In the lists of bars, a click anywhere on the row opens it, not only on the name.
232. **The episodes a person watched of a series**, asked for by Hugo: in the window of decision 231, a click on a series
     lists under it the episodes that person watched, newest first, with when and for how long, and the link to the
     series' page, which the name was before. `GET /api/v1/statistics/viewings` takes `person`, a `key` of `people` in
     `/watched`: `id:` and Tautulli's id, or `name:` and the name when it has none, as two people can have the same name.
233. **The first updates through Renovate, Pulsar 5 among them**, and limits after it. (a) On 2026-12-28 Hugo ticked *Create
     all pending approval PRs at once* and merged six; Pulsar went from 4.2.2 to **5.0.2** with its data on meloes. It
     started by itself: topics, stored messages and subscriptions were all there, the apps reconnected with their 4.0
     clients, and a change reached Cataudit. It stays: 4.2 has no support since September 2026, 5.0 is long-term, and
     the settings Pulsar asks for to be able to go back were not made before its first start. The integration tests run
     against 5.0.2 too (decision 91). (b) The **registry** goes to 3.1.5 (decision 82): it has no configuration file of
     ours, only `REGISTRY_STORAGE_DELETE_ENABLED` and its volume, where every image still was; and
     `REGISTRY_LOG_LEVEL=info`, as the image comes set to debug, which now writes several long lines for every request,
     the health checks' too. (c) Limits in `renovate.json5` (Hugo): MongoDB one major version at a time (`maxMajorIncrement`), and the backup's `alpine/k8s` between 1.34 and 1.36, a minor version from
     MicroShift 4.22's Kubernetes. The box that opens all of them cannot be taken out: the issue now begins by saying
     not to tick it.
234. **`push.sh` tidies the Mac**, asked for by Hugo: Podman's disk was at 99 % with 353 images, none in use, and the
     integration tests failed with `Not enough non-faulty bookies`, as BookKeeper stops writing near 95 %. After each
     push that worked, the app's **2 newest images** stay (Hugo), the one just pushed always among them, and what builds
     left without a name goes after two days, so the cache of the latest builds is kept. Before building, it warns from
     85 % on. A failure while tidying is told and does not fail the push. The registry on meloes keeps the older ones
     (decision 155), and `prune-registry.sh` looks for its configuration where the registry 3 has it.
