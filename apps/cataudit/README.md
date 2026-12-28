# Cataudit

Cataudit owns the **audit trail** of the catacumbas69 apps (ADR 0009). Every app publishes its audited actions
as CloudEvents on its own topic `catacumbas69/<app>/events`. A system bridge in Cataponte, `audit-<app>`, which
each app registers at start-up, copies them to `catacumbas69/cataudit/audit`. Cataudit stores each one once
and serves them to Catapulsar's Audit panel.

Engineering rules: [`../orch.md`](../orch.md) §4.4. Decisions: [ADR 0009](../docs/adr/0009-cataudit.md),
[ADR 0008](../docs/adr/0008-event-driven-integration.md), [ADR 0012](../docs/adr/0012-horizontal-scaling-and-idempotency.md).

## How it works

```
Catapulsar ─┐                       ┌─ audit-catapulsar ─┐
Cataponte  ─┼─▶ <app>/events ──▶ Cataponte ─ audit-cataponte ─┼─▶ cataudit/audit ──▶ Cataudit ──▶ cataudit_events
Catasonarr ─┘                       └─ audit-catasonarr ─┘        (Shared)          (_id = event id)
```

- **Consumer**: subscription `cataudit`, type `Shared`, so every replica takes a share; each replica's consumer
  is named `cataudit@<instance>` in Pulsar's statistics. A message is acknowledged once stored, or when an event
  with the same id is already stored (duplicates are harmless). Subscribing runs in the background and is retried,
  so Cataudit starts while Pulsar is down.
- **Poison messages** (orch.md decision 154): a message that fails to be stored for its own reasons is negatively acknowledged
  and delivered again after 10 s; after `dlq.max-deliveries` deliveries (shared setting, default 10, about
  2 minutes) Pulsar moves it to `catacumbas69/cataudit/audit-cataudit-DLQ`, whose subscription `dlq` keeps it. A
  message that is not a CloudEvent goes there straight away (property `DLQ_REASON`). Changing the setting makes the
  consumer subscribe again.
- **MongoDB down** pauses the consumer (the message is delivered again later, counted once) instead of retrying
  every message; it resumes by itself when MongoDB answers a ping (checked every 5 s). The connections are also
  checked when Cataudit starts and at every full hour: MongoDB not answering pauses the consumer the same way, before
  any message fails (orch.md decision 187).
- **Control** (orch.md decision 67): the consumer can be paused, resumed and its connections checked by hand from
  Catapulsar's Consumers panel, through `catacumbas69/cataudit/commands`; its state is published on the non-persistent
  `catacumbas69/cataudit/consumers` when it starts, at every check, on every change and when Catapulsar asks
  (decisions 187, 188). A manual pause is resumed only by hand. Each change is audited as
  `consumer.paused|resumed` (a check is `connection.checked`, orch.md decision 191; a write that fails or works again also marks MongoDB down or up in the Connections tab).
- **Storage**: `cataudit_events` holds the CloudEvent fields plus `app`, `entity` and `action` taken from the
  type `com.catacumbas69.<app>.<entity>.<action>.v1`, and `receivedAt`. `before`, `after` and `details` are
  stored as lists of `{key, value}` pairs, because their keys contain dots (`source.topic`) and MongoDB map
  keys cannot (MONGO-7); the API returns them as maps. The CloudEvent's `trackingid` (the flow, orch.md EVT-9)
  is kept as `trackingId`. Events are kept **forever**. Indexes cover `time` and `app`, `subject`, `actor`,
  `trackingId` and `entity+action`, each with `time`, and `app`, `time` and `_id` for an app's pages (decision 216).
- **Pulsar**: at start-up catacommons creates the namespace `catacumbas69/cataudit` and the topic `audit`, with
  the CloudEvent schema. Cataudit registers its own `audit-cataudit` bridge (`cataudit/events` → `cataudit/audit`)
  in Cataponte for its consumer events; they are published only when the consumer changes state, so there is no
  loop.
- **Several replicas are safe**: the `Shared` subscription and the id-keyed inserts make that so.

## API

| Method | Path | Description |
|---|---|---|
| `GET` | `/api/v1/audit?app=&entity=&action=&subject=&actor=&trackingId=&from=&to=&sort=time&direction=desc&page=0&size=50` | Search, newest first by default. `subject` matches a prefix, `trackingId` a flow exactly (decision 138), `from`/`to` are ISO-8601, `size` is capped at 500. `sort` = `time`, `app`, `event` (entity, then action), `subject`, `actor` or `trackingId`, `direction` = `asc` or `desc`; ties newest first. Returns `{items, page, size, total}`; each item has `trackingId` (or `null`) |
| `GET` | `/api/v1/audit?…&kind=&without=&text=&seriesId=&who=` | More filters of the same search (orch.md decision 213), each narrowing it: `kind` (repeatable, any of them) and `without` (repeatable, none of them) are `<entity>[.<action>][@app\|@apiKey\|@user]`, e.g. `command.received@apiKey`; `text` is contained in the subject, a detail or a value set, in any case; `seriesId` is the media apps' series it is about; `who` is `app` (the app itself; give `app` too), `apiKey`, `recyclarr` (one of the keys, decision 223) or `user` |
| `GET` | `/api/v1/audit?…&olderThan=&newerThan=&count=` | The page from a place instead of `page` (orch.md decision 216), newest first only: `olderThan=<time>_<id>` of the last entry shown is the next page, `newerThan` of the first the previous one; it costs the same however far, and new entries do not shift it. `count=false` does not count every entry: `total` is `-1` |
| `GET` | `/api/v1/audit/summary?app=&from=&to=&kind=&without=&text=&seriesId=&who=&trackingId=&tz=` | How many entries, with the search's filters (orch.md decision 218): `{total, kinds: [{name, count}], days: [{name, count}]}`, the kinds the most frequent first, the days those of the time zone `tz` (`UTC` without it) and only those with entries |
| `GET` | `/api/v1/audit/kinds?app=` | The kinds of event in use, `<entity>.<action>`, of an app or of all |
| `GET` | `/api/v1/audit/{id}` | One entry (`404` if unknown) |
| `GET` | `/api/v1/audit/facets` | Apps, entities and actions in use |

Errors are RFC 9457 Problem Details (`503` when MongoDB is down). Full contract:
`http://localhost:8084/swagger-ui.html`. The browser reaches this API only through Catapulsar's
`/api/v1/audit/**` and, for Catasonarr's own events, Catasonarr's `/api/v1/changes` (orch.md decision 213).

## Run locally (IntelliJ on necromancer)

| Variable | Value |
|---|---|
| `PULSAR_SERVICE_URL` | `http://192.168.86.35:31080` |
| `PULSAR_BROKER_URL` | `pulsar://192.168.86.35:31650` |
| `PULSAR_LISTENER_NAME` | `external` |
| `SPRING_DATA_MONGODB_URI` | `mongodb://<user>:<password>@192.168.86.35:32017/catacumbas69?authSource=admin&directConnection=true` |
| `CATAPONTE_URL` | `http://localhost:8082` (registers `audit-cataudit`) |

IntelliJ *Environment variables* (replace `<user>` and `<password>`; `.idea/` stays out of Git, CFG-2):

```
PULSAR_SERVICE_URL=http://192.168.86.35:31080;PULSAR_BROKER_URL=pulsar://192.168.86.35:31650;PULSAR_LISTENER_NAME=external;SPRING_DATA_MONGODB_URI=mongodb://<user>:<password>@192.168.86.35:32017/catacumbas69?authSource=admin&directConnection=true;CATAPONTE_URL=http://localhost:8082
```

Start it **second**, after Cataponte: Cataponte → Cataudit → Catasonarr → Catapulsar. Every audit bridge writes
to `cataudit/audit`; the first time, Cataudit's subscription starts at the latest message, so starting it early
loses nothing and the audit view works from the first action (reasons in
[orch.md §2.1](../orch.md#21-configuration-contract)).

Run `CatauditApplication` (port **8084**). In Catapulsar set `CATAUDIT_URL=http://localhost:8084`, or change the
Cataudit URL in ⚙️ Settings → Connections. Settings are
under `cataudit.*` in `application.properties`.

## Build and test

The app is a module of the Maven reactor in `apps/` (with the shared library `catacommons`). From `apps/`:

```bash
mvn clean install                         # everything: catacommons + every app, tests + Checkstyle
mvn -pl cataudit -am verify               # this app and catacommons only
docker build -f cataudit/Dockerfile -t cataudit .   # image (BuildKit), context = apps/
build/push.sh cataudit   # image for MicroShift (Podman, linux/amd64), pushed, tag written in its manifest
```

Deploying to MicroShift (registry, ArgoCD, MongoDB Secret): [`microshift/apps/catacumbas69-apps/README.md`](../../microshift/apps/catacumbas69-apps/README.md).

Unit tests need no Docker, MongoDB or Pulsar. The integration tests (`*IT`, run by failsafe in `mvn verify`)
start a real Pulsar and MongoDB with Testcontainers: `AuditTrailIT` produces to `catacumbas69/cataudit/audit` as
the `audit-<app>` bridges do and checks that an event is stored and served by `GET /api/v1/audit/{id}`, that the
same event delivered twice is stored once, and that a message that is not a CloudEvent goes to
`audit-cataudit-DLQ`. Locally they need Docker or Podman: see
[catacommons' README](../catacommons/README.md#integration-tests-catacumbascontainers).

## Operate

| Endpoint | Use |
|---|---|
| `/actuator/health/liveness`, `/actuator/health/readiness` | probes; readiness does not depend on Pulsar, so the API stays up |
| `/actuator/health` | `auditConsumer` component: up while the audit topic is consumed (with `state`: `RUNNING`, `PAUSED_AUTO` and why, `PAUSED_MANUAL`), last error otherwise |
| `/actuator/prometheus` | `cataudit_events_total{outcome=stored\|duplicate\|invalid\|retry\|error}`, `catacommons_messages_total` |

Container image: `Dockerfile` (multi-stage, layered jar, non-root, port 8084), built from `apps/`.
