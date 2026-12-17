# Cataponte

Cataponte runs **Pulsar topic bridges**: each bridge consumes one source topic and copies every message to
one or more destination topics. Bridges are stored in the MongoDB collection `cataponte_bridges` (database
`catacumbas69`) and managed through a REST API — normally from the Bridges panel in Catapulsar. Any number of
replicas can run (ADR 0012).

Engineering rules: [`../orch.md`](../orch.md). Architecture decisions: [`../docs/adr`](../docs/adr).

## How it works

- `BridgeService` validates and stores definitions; it never touches running workers.
- `BridgeManager` reconciles every 5 s: starts enabled bridges, stops disabled/deleted ones, restarts
  changed ones (detected by the document `version`). Start failures back off from 1 s to 60 s.
- `BridgeWorker` relays one bridge on a virtual thread with pipelined async sends, bounded by
  `maxInFlight` (default 1,000). A message is acknowledged only when **every** destination accepted it.
- **Subscription types**: `Failover` (default for ordered bridges), `Key_Shared` or `Shared` (default for
  unordered ones). `Exclusive` is refused (`400`): only one consumer could join it, and every replica runs every
  bridge.
- **Ordered** bridges (default unless the subscription is `Shared`) replay unacknowledged messages in order
  after a failure; **unordered** bridges negatively acknowledge single messages. Delivery is
  at-least-once in both modes — consumers of the destinations must tolerate duplicates.
- **Loops are refused** (ADR 0005): a create, update or enable that would close a cycle between enabled
  bridges (A→B→A, A→B→C→A, partitions count as their topic) returns `400` naming the loop. Bridges on a
  cycle written straight to MongoDB are not started (state `BLOCKED`).
- **Traffic counts**: messages and bytes per bridge, topic and minute are counted in memory and written to
  MongoDB every 5 s with `$inc` bulk upserts — `cataponte_traffic_minutes` (history) and
  `cataponte_traffic_totals` (all time), both kept forever. Each replica adds what it relayed itself. `SOURCE` counts messages delivered to every
  destination; `DESTINATION` counts each accepted send. If MongoDB is down the counts wait in memory.
- **Audit = events** (ADR 0008/0009, orch.md §4.4): every bridge change is published as
  `com.catacumbas69.cataponte.bridge.<created|updated|deleted|enabled|disabled>.v1` (and `subscription.deleted`,
  see *Subscriptions*) on
  `catacumbas69/cataponte/events`, keyed by bridge id. Each event carries the definition before and after
  (flattened) and the actor: the user Catapulsar names in `X-Catacumbas69-User` (else the client address from `X-Forwarded-For`; orch.md decision 100), the app name for system
  bridges, or `cataponte` for its own `audit-cataponte`. Cataudit owns the trail. The namespace and topic are created at start-up through the Pulsar admin API
  (`PULSAR_SERVICE_URL`).
- **System bridges** (ADR 0009): each app registers its `audit-<app>` bridge
  (`<app>/events` → `cataudit/audit`) at start-up with `PUT /api/v1/bridges/system/{name}`. Cataponte
  registers its own `audit-cataponte` in-process. The call is idempotent: nothing changes when the definition
  already matches, and an enabled state a user changed is kept. System bridges have `system: true` (a
  badge in the UI) and are otherwise normal bridges. They never belong to an area.
- **Areas** (ADR 0014): named groups of bridges, each with 0–20 glob patterns over topic names, written without
  `persistent://` (`home/media/*` = topics of `home/media`; `home/**` = everything in `home`; `*/*/events`;
  `non-persistent://…` for non-persistent topics; no patterns = every topic). A bridge joins an area with
  `areaId`; then its source and every destination must match a pattern when it is created, edited or moved
  (`400` naming the topics that do not fit). Changing the patterns is always accepted: bridges that no longer fit
  keep running and are returned with `outsideArea: true` and `outsideTopics`. Deleting an area with bridges needs
  `bridges=delete` or `bridges=move` (`to=<area id>`, or none for the general group); without it, `409`. Area
  changes are published as `com.catacumbas69.cataponte.area.<created|updated|deleted>.v1`, so they reach
  Cataudit; moves and bulk deletions also publish one `bridge.updated`/`bridge.deleted` per bridge. Areas change
  definitions only: the workers are not affected.
- **Replicas** (ADR 0012, orch.md ARCH-5): every replica runs every enabled bridge and Pulsar spreads the
  messages. On a `Failover` subscription one replica receives and the others stand by (the worker follows the
  broker's consumer events); on `Shared` and `Key_Shared` every replica receives a share. Each replica writes
  its workers' status to `cataponte_worker_status` every 5 s, so `GET /api/v1/bridges/status` answers for all
  of them: most advanced state, summed counters, `replicas` and `activeReplicas`. Two writes on different
  replicas at the same instant could still close a loop; the reconciler then blocks those bridges.
- **Poison messages and outages** (orch.md decisions 66, 69, 74, 154): a destination either *refuses* a
  message (not valid, too large, schema not compatible) or is *unavailable* (timeout, connection lost, quota full,
  topic terminated).
  - **Unordered** bridges negatively acknowledge a refused message; on `Shared` and `Key_Shared` subscriptions Pulsar
    moves it, after `dlq.max-deliveries` deliveries (shared setting, default 10), to
    `<source>-<subscription>-DLQ` (subscription `dlq`). While the destination is unavailable the bridge reports
    `FAILED` (`problem: DESTINATION_UNAVAILABLE`), pauses its consumer and sends the failed messages again itself
    (1 s doubling up to 1 min) until they are accepted, then resumes; they are not redelivered by Pulsar, so an
    outage never fills the DLQ. Changing `dlq.max-deliveries` restarts the bridges that have a DLQ.
  - **Ordered** bridges (no DLQ: it would break the order) keep replaying from the first unacknowledged message. A
    message the destination refuses makes the bridge **stuck** (`FAILED`, `problem: STUCK`, `stuckMessageId`); on a
    `Failover` subscription `POST /api/v1/bridges/{id}/skip {"messageId"}` skips it through Pulsar's admin API
    (only if it is still the first unacknowledged message; `409` otherwise; not for partitioned sources; a message
    sent in a batch is skipped with its batch), audited as `bridge.message-skipped`.
- **Subscriptions** (orch.md decisions 60–62): two bridges may not read the same topic with the same subscription
  (`409`). Deleting a bridge, or changing its source topic or subscription name, deletes the subscription it no
  longer uses, unless another bridge uses it: the deletion is queued in `cataponte_subscription_cleanups`, tried
  after `cataponte.subscription-cleanup.delay` (30 s, so every replica's worker has stopped) without `force`, and
  again every `retry-delay` (1 min) until Pulsar has removed it. Each replica looks for due deletions every
  `interval` (15 s); a lease in the document makes one replica take each. Then `subscription.deleted` is published
  (subject = topic; details = subscription, bridge, backlog left; actor = who deleted or changed the bridge).
  Bridge consumers are named `cataponte@<instance>/<bridge>`, so Pulsar's statistics say which replica is connected.
- **Connections** (orch.md decision 191): like every app, each replica says how its connections are (`mongodb`,
  `pulsar-broker`, `pulsar-admin`) on `catacumbas69/cataponte/connections`, checked when it starts, at every full
  hour and when Catapulsar asks through `catacumbas69/cataponte/commands`; a MongoDB failure seen by the API marks it
  down at once. Shown in Catapulsar → Consumers → Connections.
- **Collections**: `cataponte_bridges`, `cataponte_areas`, `cataponte_subscription_cleanups`, `cataponte_traffic_minutes`, `cataponte_traffic_totals` and
  `cataponte_worker_status`. Their indexes are created shortly after start-up (retried while MongoDB is down).

## Run locally (IntelliJ on necromancer)

Run `CataponteApplication` with these environment variables:

| Variable | Value |
|---|---|
| `PULSAR_BROKER_URL` | `pulsar://192.168.86.35:31650` |
| `PULSAR_LISTENER_NAME` | `external` |
| `PULSAR_SERVICE_URL` | `http://192.168.86.35:31080` (admin API, namespace creation) |
| `SPRING_DATA_MONGODB_URI` | `mongodb://<user>:<password>@192.168.86.35:32017/catacumbas69?authSource=admin&directConnection=true` |
| `CATAPONTE_STATUS_WRITEINTERVAL` | *(optional)* how often each replica writes its workers' status, `PT5S` |
| `CATAPONTE_STATUS_STALEAFTER` | *(optional)* reports of other replicas older than this are ignored, `PT30S` |
| `CATAPONTE_CORS_ALLOWED_ORIGINS` | *(optional)* empty = CORS closed; the browser goes through Catapulsar |

IntelliJ *Environment variables* (replace `<user>` and `<password>`; `.idea/` stays out of Git, CFG-2):

```
PULSAR_SERVICE_URL=http://192.168.86.35:31080;PULSAR_BROKER_URL=pulsar://192.168.86.35:31650;PULSAR_LISTENER_NAME=external;SPRING_DATA_MONGODB_URI=mongodb://<user>:<password>@192.168.86.35:32017/catacumbas69?authSource=admin&directConnection=true
```

Port **8082**. Start it **first**: Cataponte → Cataudit → Catasonarr → Catapulsar. Every other app registers its
`audit-<app>` bridge here at start-up and retries for minutes if Cataponte is not up yet (reasons in
[orch.md §2.1](../orch.md#21-configuration-contract)).

**Second replica**: copy the run configuration, add `;SERVER_PORT=8092` and allow multiple instances (*Modify
options*). The Bridges panel then shows "2/2 replicas active" on a `Shared` bridge and "1/2" on a `Failover` one;
stop one and within 30 s (`stale-after`) it shows "1/1", the other taking over a `Failover` bridge.

In the cluster leave `PULSAR_LISTENER_NAME` empty, use the in-cluster MongoDB URI from a Secret, and set
`LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` for JSON logs.

## Build and test

The app is a module of the Maven reactor in `apps/` (with the shared library `catacommons`). From `apps/`:

```bash
mvn clean install                       # everything: catacommons + every app, tests + Checkstyle
mvn -pl cataponte -am verify                # this app and catacommons only
docker build -f cataponte/Dockerfile -t cataponte .   # image (BuildKit), context = apps/
build/push.sh cataponte   # image for MicroShift (Podman, linux/amd64), pushed, tag written in its manifest
```

Deploying to MicroShift (registry, ArgoCD, MongoDB Secret): [`microshift/apps/catacumbas69-apps/README.md`](../../microshift/apps/catacumbas69-apps/README.md).

Unit tests need no Docker, MongoDB or Pulsar. The integration tests (`*IT`, run by failsafe in `mvn verify`)
start a real Pulsar and MongoDB with Testcontainers: `BridgeForwardingIT` creates a bridge through the API and
checks that 20 messages arrive on the destination with their keys and properties. Locally they need Docker or
Podman: see [catacommons' README](../catacommons/README.md#integration-tests-catacumbascontainers).

## API

| Method | Path | Description |
|---|---|---|
| `GET` / `POST` | `/api/v1/bridges` | List / create (`201` + `Location`) |
| `GET` / `PUT` / `DELETE` | `/api/v1/bridges/{id}` | Get / replace (send `version`) / delete (`204`) |
| `POST` | `/api/v1/bridges/{id}/enable`, `/disable` | Idempotent |
| `POST` | `/api/v1/bridges/{id}/skip` | `{"messageId"}`: skip the message an ordered `Failover` bridge is stuck on (`204`; `409` if it moved on; `502` if Pulsar refuses) |
| `PUT` | `/api/v1/bridges/system/{name}` | Create or update a system bridge by name (apps at start-up; header `X-Catacumbas69-App` = actor) |
| `GET` | `/api/v1/bridges/status` | Runtime state per bridge over every replica: `RUNNING`, `STARTING`, `FAILED`, `BLOCKED`; counters summed; `replicas`, `activeReplicas` |
| `GET` | `/api/v1/bridges/traffic` | All-time messages/bytes of every bridge, per role and topic |
| `GET` | `/api/v1/bridges/{id}/traffic` | All-time counts of one bridge |
| `GET` | `/api/v1/bridges/{id}/traffic/minutes?from=…&to=…` | Per-minute counts (ISO-8601; default last hour, max 7 days) |
| `GET` / `POST` | `/api/v1/areas` | List (with `bridgeCount`) / create `{name, description?, patterns}` (`201` + `Location`) |
| `GET` / `PUT` | `/api/v1/areas/{id}` | Get / replace (send `version`) |
| `DELETE` | `/api/v1/areas/{id}?bridges=delete\|move&to=` | Delete (`204`); an area with bridges needs `bridges` (`409` without it) |

Errors are RFC 9457 Problem Details. Full contract: `http://localhost:8082/swagger-ui.html`.

Example:

```json
{
  "name": "orders-fanout",
  "source": { "topic": "persistent://home/media/orders", "subscription": "cataponte-orders",
              "subscriptionType": "Failover" },
  "destinations": [ { "topic": "persistent://home/media/orders-audit" },
                    { "topic": "persistent://home/media/orders-analytics" } ],
  "ordered": true,
  "areaId": "6728f0c1a5b3e94d1c2f7a10"
}
```

`areaId` is optional; without it the bridge is in the general group.

## Operate

| Endpoint | Use |
|---|---|
| `/actuator/health/liveness` | liveness probe |
| `/actuator/health/readiness` | readiness probe (includes MongoDB) |
| `/actuator/health` | details, including the `bridges` component (running / failed counts in this replica) |
| `/actuator/prometheus` | `cataponte_messages_forwarded_total`, `cataponte_forward_errors_total`, `cataponte_messages_in_flight`, `cataponte_bridges_running` — tagged by `bridge`; `cataponte_bridge_state{bridge, state}`, 1 for each bridge's state on this replica, read by Prometheus' alert `CataponteBridgeFailed` (orch.md decision 154) |
