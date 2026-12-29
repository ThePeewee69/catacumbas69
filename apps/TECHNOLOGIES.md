# Technologies

What catacumbas69 is built with and runs on, layer by layer: each technology, its version and the file that pins it.
The architecture is in [`orch.md`](orch.md) §1; why each choice was made is in its decisions and ADRs.

**Keep it current (DOC-6):** a change that adds, removes or upgrades a technology updates this file in the same
commit. Every chart and image in `microshift/` has an exact version (decision 222): Renovate lists the new ones, and a merged
pull request changes both the manifest and, by hand, this file.

## Apps (`apps/`)

| Technology | Version | Pinned in | Used for |
|---|---|---|---|
| Java (Eclipse Temurin) | 25 (decision 194) | `java.version` in each `pom.xml`; `apps/*/Dockerfile` (`eclipse-temurin:25-jre-alpine`); `setup-java` in `.github/workflows/apps.yml` | Every app and catacommons |
| Spring Boot | 3.5.16 (the last 3.5; OSS support ended June 2026) | `spring-boot-starter-parent` in each `pom.xml` | Web (Tomcat), validation, Data MongoDB, Actuator; manages the versions of Spring, Tomcat, Jackson, Micrometer, the MongoDB driver and Testcontainers |
| Spring WebSocket | managed by Spring Boot | `apps/catasonarr/pom.xml` | Catasonarr's live pages, `/api/v1/updates` (decision 118) |
| Spring Security + OAuth2 client | managed by Spring Boot | `apps/catapulsar/pom.xml`, `apps/catasonarr/pom.xml` | Login through Dex (SEC-2) for Catapulsar and Catasonarr's page; Sonarr's API key for Catasonarr's API v3 |
| Apache Pulsar client and admin client | 4.0.3 | `pulsar.version` in each `pom.xml` | Producers, consumers, TableViews and the admin API |
| MongoDB Java driver | managed by Spring Boot (5.4) | `spring-boot-starter-data-mongodb` | Every collection (§4.3) |
| Micrometer + Prometheus registry | managed by Spring Boot | each `pom.xml` | `/actuator/prometheus` (OBS-1) |
| springdoc-openapi | 2.8.9 | `springdoc.version` in each app's `pom.xml` | OpenAPI 3 and Swagger UI (API-6) |
| Lombok | managed by Spring Boot | `apps/cataponte/pom.xml` | Boilerplate in a few of Cataponte's classes |
| catacommons | the repository's version | `apps/catacommons/pom.xml` | Shared library: CloudEvents, publisher, provisioning, settings, consumer control |
| CloudEvents | 1.0 (JSON, our own envelope) | `catacommons` | Every event (§4.4, ADR 0008); extension attribute `trackingid` for the events of one flow (EVT-9) |
| TVmaze API | public REST, no key | `catasonarr.metadata.tvmaze-url` in `apps/catasonarr/src/main/resources/application.properties` | Catasonarr's series, episodes and other titles (decision 112); CC BY-SA, credited in its page |
| IMDb non-commercial datasets | daily gzipped TSV, `datasets.imdbws.com` | `catarr.imdb.*` in `apps/catasonarr/src/main/resources/application.properties`; PVC `catasonarr-imdb` | Catasonarr's second source (decision 200): ratings, years, genres, episodes' titles; personal, non-commercial use, credited in its page |
| OMDb API | REST, a free key (1,000 requests a day) | Settings → General → IMDb (MongoDB `catasonarr_omdb`) | The day each episode aired, for IMDb's episodes (decision 200); at most 900 a day, each answer kept |
| TMDB API | v3, API Read Access Token | `catasonarr.metadata.tmdb-url` (same file); Secret `catasonarr-tmdb` | Catasonarr's pictures and pt-PT summaries, optional (decision 112) |
| JDK `HttpClient` (Spring `RestClient`) | Java 25 | `CoreConfig` in `apps/catasonarr` | Catasonarr's calls to TVmaze and TMDB, following TVmaze's redirects |
| SnakeYAML | managed by Spring Boot (2.4) | `apps/catasonarr/pom.xml` | Catasonarr reads recyclarr.yml and catasonarr.yml, safely, keeping Recyclarr's `!env_var` (decision 152) |
| TRaSH Guides (GitHub) | `master` of `TRaSH-Guides/Guides`, read through GitHub's API and raw files | `catarr.trash.*` in `apps/catasonarr/src/main/resources/application.properties` (catarr's `TrashGuides`, decision 180) | The custom formats' `trash_id`, conditions and scores, kept a day (decision 152) |
| FFmpeg's `ffprobe` | Alpine's `ffmpeg` package (the image's Alpine) | `RUN apk add --no-cache ffmpeg` in `apps/catasonarr/Dockerfile` | Catasonarr reads each episode file's MediaInfo, as Sonarr (decision 122) |
| Sonarr's parser and file naming | Sonarr 4.0.20 (GPL-3.0), translated | `apps/catasonarr/.../parser/`, `EpisodeFileNames`; Sonarr's test cases in `src/test/resources/sonarr/parser-cases.json` | Release and file names, qualities, languages; episode file names (decision 122) |
| Torznab | Newznab-style XML API | catarr's `TorznabClient` (decision 180) | Indexers (Prowlarr on K3s), searches and RSS (decision 122) |
| qBittorrent Web API v2, Transmission RPC | the clients' own | catarr's `QBittorrentClient`, `TransmissionClient` (decision 180) | Download clients, in the category `catasonarr` (decision 122) |
| Plex Media Server API | `/library/sections` (the token from signing in, in MongoDB) | Catasonarr's `PlexNotifier` | A series' folder scanned after each import (decision 122) |
| Tautulli API v2 | `/api/v2` (`get_history`, `get_server_info`), by POST; its key in Settings → Tautulli (MongoDB `catasonarr_tautulli`) | catarr's `TautulliClient` | What is watched in Plex, read every hour for Statistics (decision 217) |
| plex.tv PIN sign-in | `/api/v2/pins` (strong PIN), `app.plex.tv/auth` | `catarr.plex.tv-url`; catarr's `PlexAuthService` (decision 180) | *Authenticate with Plex.tv* in Settings → Plex, as Sonarr's (decision 126) |
| Spring Boot structured logging | ECS | `LOGGING_STRUCTURED_FORMAT_CONSOLE` in each app's ConfigMap | JSON logs on stdout (OBS-3) |

## Frontend (Catapulsar)

| Technology | Version | Pinned in | Used for |
|---|---|---|---|
| Alpine.js | 3.14.8 | `alpinejs.version` in `apps/catapulsar/pom.xml` (WebJar) | The UI's reactivity, no build step (§6) |
| Java ImageIO | JDK 25 | Catasonarr's `MediaCoverService` | The series' posters and fanart made smaller and kept as JPEG (decision 128) |
| Inter | variable, from `@fontsource-variable/inter` 5.3.0; OFL | `apps/catarr/src/main/resources/META-INF/resources/catarr/fonts/` | The letters of Catasonarr's page, served by Catasonarr itself from catarr's jar (decisions 125 and 180) |
| HTML, CSS, JavaScript | plain, no framework or bundler | `apps/catapulsar/src/main/resources/static/`, `apps/catasonarr/src/main/resources/static/`, `apps/catarr/src/main/resources/META-INF/resources/catarr/` | Catapulsar's and Catasonarr's pages; catarr's common core under `/catarr/` (decision 180) |

## Data and messaging (meloes)

| Technology | Version | Pinned in | Used for |
|---|---|---|---|
| Apache Pulsar (standalone) | 5.0.2 | `microshift/apps/pulsar/broker-deployment.yaml` | Every topic: events, audit, tasks, settings, consumer status, user bridges |
| Pulsar Manager | v0.4.0 | `microshift/apps/pulsar/manager-deployment.yaml` | Pulsar's own web admin |
| DataStax Pulsar Admin Console | 2.2.6 | `microshift/apps/pulsar/console-deployment.yaml` | Second Pulsar admin UI, with the WebSocket test client |
| MongoDB | 7.0.0 (ReplicaSet, 3 members) | `version` in `microshift/apps/mongodb/mongodb-cluster.yaml` | Every app's data |
| MongoDB Community Operator | chart 0.13.0 | `microshift/argocd/mongodb.yaml` | Runs the ReplicaSet, its users and their connection strings |
| mongo-express | 1.0.0-alpha.4 | `microshift/apps/mongodb/mongo-express.yaml` | MongoDB's web UI (decision 101) |
| MongoDB Database Tools (`mongodump`, `mongorestore`) | of the image `mongo:7.0` | `microshift/apps/backup/backup-cronjob.yaml` | The daily backup of every database, and its restore (decision 170) |

## Platform (meloes)

| Technology | Version | Pinned in | Used for |
|---|---|---|---|
| Red Hat Enterprise Linux | 9.8 | the host | meloes' operating system |
| MicroShift | 4.22 | the host (RPM) | Kubernetes/OpenShift for everything below; its router serves the Routes, LVMS (TopoLVM) the volumes |
| CRI-O | MicroShift's | the host | Container runtime |
| Argo CD | v3.4.4 (`quay.io/argoproj/argocd`, seen on 2026-11-21) | installed by hand, not in git; its configuration is in `microshift/apps/argocd-config/` and the root Application in `microshift/bootstrap/microshift.yaml` | GitOps: every Application in `microshift/argocd/` |
| Docker Registry | 3.1.5 | `microshift/apps/registry/registry-deployment.yaml` | The apps' images (`registry.catacumbas69.com`) |
| alpine/k8s (kubectl, jq, curl, bash, busybox) | 1.36.8 | `microshift/apps/backup/backup-cronjob.yaml` | The backup's steps: Secrets, volumes through their pods, Catasonarr's backup, the host's files, run.json and the retention (decision 170) |
| cert-manager | v1.22.0 | `microshift/argocd/cert-manager.yaml` | Our CA and the router's wildcard certificate (decision 97) |
| trust-manager | v0.26.0 | `microshift/argocd/trust-manager.yaml` | The CA bundle (`catacumbas69-ca`) in the namespaces that need it |
| Dex | chart 0.26.0 | `microshift/argocd/dex.yaml` | OpenID Connect login for Catapulsar, Grafana and Argo CD (decision 98) |
| kube-prometheus-stack (Prometheus Operator, Prometheus, Alertmanager, Grafana, kube-state-metrics, node-exporter) | chart 93.11.1 | `microshift/argocd/monitoring.yaml` | Metrics and dashboards (decision 90); the apps' alerts, `microshift/apps/monitoring/catacumbas69-alerts.yaml`, held by Alertmanager, sent by email (decision 226) and seen in Grafana (decision 154) |
| MongoDB data source for Grafana (haohanyang-mongodb-datasource, community, unsigned, Apache-2.0) | 0.5.0 | `GF_PLUGINS_PREINSTALL_SYNC` in `microshift/apps/monitoring/kube-prometheus-stack-values.yaml` | The audit dashboard reads Cataudit's collection as the read-only user `grafana-audit` (decision 159) |
| Grafana Loki | chart 22.8.1 | `microshift/argocd/loki.yaml` (grafana-community) | Every log of meloes, 30 days (decision 104) |
| Grafana Tempo | chart 3.2.2 | `microshift/argocd/tempo.yaml` (grafana-community) | The apps' traces, 14 days (decision 104) |
| Grafana Alloy | chart 1.17.0 | `microshift/argocd/alloy.yaml` | Ships pod logs and the journal to Loki, traces to Tempo |
| OpenTelemetry Java agent | 2.34.0 | image tag in each app's Deployment (`autoinstrumentation-java`) | Traces of HTTP, MongoDB and Pulsar (OBS-11, decision 105) |
| Renovate Operator (mogenius) | chart 7.2.0 | `microshift/argocd/renovate.yaml` | Runs Renovate every day and shows its runs, `renovate.catacumbas69.com` (decision 222) |
| Renovate | 45.57.0 | `microshift/apps/renovate/renovate-job.yaml` | Finds new versions of the charts and images in `microshift/` and opens the pull requests asked for; configured in `renovate.json5` |
| OpenTelemetry API | managed by Spring Boot | `apps/catasonarr/pom.xml` | Catasonarr's `X-Trace-Id` on every answer, filled by the agent, for the page's error card (decision 129) |

## Media apps (meloes)

| Technology | Version | Pinned in | Used for |
|---|---|---|---|
| Seerr | v3.5.2 | `microshift/apps/media/seerr/seerr-deployment.yaml` | Requests for series and films, with Plex accounts; sends series to Catasonarr (decision 116) |
| Recyclarr | `9.3.0` (2026-12-27), pinned | `microshift/apps/media/recyclarr/recyclarr-deployment.yaml` | Syncs `recyclarr.yml` into Catasonarr every Sunday (decision 152); its API (`/api/v1/sync/schedule`, `/api/v1/sync/jobs`, port 7982) gives Catasonarr its next sync and Run now (decision 153); its web UI through Dex (decision 219) |

## Build, tests and CI

| Technology | Version | Pinned in | Used for |
|---|---|---|---|
| Maven | 3.9 | `apps/*/Dockerfile` (`maven:3.9-eclipse-temurin-25-alpine`) | Build of every module (`apps/pom.xml` aggregates them) |
| JUnit 5, Mockito, AssertJ, Awaitility | managed by Spring Boot | each `pom.xml` | Unit tests |
| Testcontainers | managed by Spring Boot | each `pom.xml` | Integration tests (`*IT`) against real Pulsar 5.0.2 and MongoDB 7.0 (decision 91) |
| Playwright for Java | 1.63.0 | `playwright.version` in `apps/catapulsar/pom.xml` | Catapulsar's UI smoke test (decision 93) |
| Checkstyle | 10.18.2 | `checkstyle.version` in each `pom.xml` | Java style in `mvn verify` |
| Node.js | v26.13.1 | `node.version` in `apps/catapulsar/pom.xml` and `apps/catasonarr/pom.xml` (frontend-maven-plugin) | Runs the frontend linters in `mvn verify` |
| ESLint, Stylelint, html-validate, Prettier | 10.15.0, 18.0.0, 11.21.1, 3.10.1 | `apps/catapulsar/package.json`, `apps/catasonarr/package.json` | JS, CSS and HTML lint and format (§3.7), for both pages |
| Podman (Podman Desktop) | 5.8 | the Mac | Builds and pushes the images (`apps/build/push.sh`) |
| GitHub Actions | — | `.github/workflows/` | `apps` (`mvn verify`, Temurin 21), `manifests`, `scripts` (decision 88) |
| kustomize, kubeconform | 5.8.3, 0.8.0 | `.github/scripts/install-manifest-tools.sh` | Building and validating every manifest in `microshift/` |
| ShellCheck | the runner's | `.github/scripts/shellcheck.sh` | Every `*.sh` in the repository |
