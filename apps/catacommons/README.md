# catacommons

Shared library of the catacumbas69 apps: what they need to talk to each other over Pulsar (ADR 0008).
It is not a service. Every app depends on it, and it configures itself through Spring Boot auto-configuration.

Engineering rules: [`../orch.md`](../orch.md) §4.4 Events. Decisions: [`../docs/adr`](../docs/adr) 0008–0012.

## What an app gets

| Bean | Does |
|---|---|
| `EventPublisher` | `publish(entity, verb, subject, EventData)`: builds a CloudEvent 1.0 (`com.catacumbas69.<app>.<entity>.<verb>.v1`, source `/catacumbas69/<app>`) and sends it to `catacumbas69/<app>/events`, key = subject. `publish(..., trackingId)` does the same for an event of a flow (orch.md EVT-9, decision 138) |
| `RetryingSenderFactory` | Senders for the app's other topics, with the same retries (Catapulsar uses it for the settings topic) |
| `PulsarProvisioner` | Once the app is ready, creates the tenant `catacumbas69` (if missing), the namespace `catacumbas69/<app>` with its policies, and every `TopicSpec` bean (the events topic is always one), with its schema |
| `AuditBridgeRegistrar` | Once the app is ready, registers its system bridge `audit-<app>` (`<app>/events` → `cataudit/audit`) in Cataponte through a `SystemBridgeRegistry`. The default registry calls `PUT /api/v1/bridges/system/{name}` at a `CataponteLocation`. Catapulsar provides its own location (the editable URL), Cataponte its own in-process registry (ADR 0009) |
| `ConsumerControl` | With `catacommons.consumers.enabled=true` (orch.md decision 154): the app registers each consumer as a `ConsumerGate` (`pauseAutomatically`, `resumeAutomatically`, `pauseManually`, `resumeManually`, `attach` on every subscribe). It publishes a `ConsumerStatus` per consumer on the **non-persistent** `catacumbas69/<app>/consumers` (key `<instance>/<consumer>`, producer `<app>@<instance>`; nothing kept, orch.md decision 187) when the app is ready, at every check, on every change (a pause, MongoDB not answering, a resume) and when Catapulsar asks (`report`), **no longer every 10 s** (decision 188); on shutdown, after the last status, a tombstone so the replica leaves Catapulsar's panel at once. The connections are checked by the `ConnectionMonitor` (below) and a dependency that does not answer pauses automatically the gates that need it (decisions 187, 191); the monitor passes on the `ConsumerCommand`s (`pause`, `resume`, `check`, `report`; one instance or `*`), resumes automatic pauses every 5 s once the gate's connections answer, and publishes `consumer.paused|resumed`; `failed(connection, error)` / `succeeded(connection)` tell the monitor what the consumer saw while working. `consumerName()` = `<app>@<instance>`. Each gate is a gauge `catacumbas69_consumer_paused{app, consumer}`, 1 while paused, for Prometheus' alert (orch.md decision 154) |
| `ConnectionMonitor` | In every app (orch.md decision 191; off with `catacommons.connections.enabled=false`): checks every connection (`ConnectionProbe`s and `ConnectionProbes`) **when the app is ready, at every full hour and when asked** (`check`), and records a failure or a success the app sees while working (`failed`, `succeeded`, e.g. from the exception handlers when MongoDB is down). Publishes a `ConnectionStatus` per connection (up, since, checked at and by, time, error) on the **non-persistent** `catacumbas69/<app>/connections` (key `<instance>/<connection>`, producer `<app>@<instance>`) at every check, on every change and on `report`, with a tombstone on shutdown and for a connection the app no longer has. Reads the `ConsumerCommand`s from `catacumbas69/<app>/commands` (reader `<app>-commands-<instance>`) and passes them on to `ConsumerControl`. Publishes `connection.lost|restored|checked`; each connection is a gauge `catacumbas69_connection_up{app, connection, external}`, 1 while up, for the alert `CatacumbasConnectionDown` (15 min). Error messages never carry a key, token or password (`apikey=`, `token=`, `X-Plex-Token=`, `user:password@` are masked) |
| `ConsumerApps` | `discover(admin)`: the apps whose namespace `catacumbas69/<app>` has a `commands` topic (every app since orch.md decision 191; the `consumers` and `connections` topics are non-persistent), so Catapulsar finds them without naming them (orch.md decision 118) |
| `ConnectionProbe` | Beans that check a connection now; `external()` marks a service outside the platform (shown, recorded, alerted on, never pausing). catacommons provides `PulsarAdminProbe` (`pulsar-admin`) and `PulsarBrokerProbe` (`pulsar-broker`: the client looks the app's events topic up); apps add theirs (MongoDB, `mongodb`). `ConnectionProbes` beans give probes that change while the app runs (Catasonarr's download clients and indexers) |
| `DeadLetters`, `DeadLetterWriter` | `DeadLetters.policy(topic, subscription, n)`: Pulsar's DLQ after `n` deliveries, to `<topic>-<subscription>-DLQ` with subscription `dlq`; `maxDeliveries(settings, default)` reads the shared setting `dlq.max-deliveries` (2–100). `DeadLetterWriter.send(...)` puts a message straight in its DLQ, with Pulsar's `REAL_TOPIC` and `ORIGIN_MESSAGE_ID` plus `DLQ_REASON` |
| `Actor` | Not a bean: `Actor.resolve(user, forwardedFor, remoteAddress)` gives the actor of an audited request (EVT-3): the user Catapulsar names in `Actor.HEADER` (`X-Catacumbas69-User`, the user signed in through Dex, orch.md decision 100), else the first `X-Forwarded-For` address, else the caller's address |
| `InstanceId` | This replica: host name plus a random suffix |
| `SharedSettings` | The shared settings: a `TableView` on `catacumbas69/catapulsar/settings` opened at start-up (retried while Pulsar is down). `get(key)` and `listen(key, …)`; empty/`null` = use your default (ADR 0011) |

The app must provide a `PulsarClient`, a `PulsarAdmin` and `catacommons.app=<app>`.

Sending is asynchronous: the caller never waits and never sees a failure. A failed send is retried after
1 s, 2 s and 4 s. After the last retry the message is logged at `ERROR` with its full JSON, so it can be
recovered from the logs. The producer is created on first use and again after a failure, so an app starts and
keeps working while Pulsar is down. Provisioning is retried with back-off (30 s doubling to 5 min) until it
succeeds. "Already exists" counts as success, and policies are set again on every start.

## Model

- `CloudEvent`: `specversion`, `id` (UUID), `source`, `type`, `subject`, `time` (RFC 3339 UTC),
  `datacontenttype`, `data` and the optional extension attribute `trackingid` (the flow the event belongs to, a
  UUID shared by every event of the flow; orch.md EVT-9). Registered in Pulsar as a JSON schema derived from the
  record; `trackingid` is nullable with a `null` default and left out of the JSON when `null`, so the schema stays
  compatible both ways.
- `EventData`: `actor`, `before`, `after`, `details`, all text maps. Use `EventData.action(actor, details)`
  or `EventData.change(actor, before, after, details)`, which flatten nested maps (`source.topic`) and join
  lists with commas.
- `SettingValue`: `{"value": "<text>"}`, the value of the compacted settings topic (ADR 0011), read by
  `SharedSettings`.
- `CatacumbasTopics`: tenant, namespace and topic names.

## Configuration (`catacommons.*`)

| Property | Default |
|---|---|
| `catacommons.app` | **required**, e.g. `catapulsar` |
| `catacommons.events.enabled` | `true` (`false` drops events) |
| `catacommons.events.retry-delays` | `1s,2s,4s` |
| `catacommons.events.send-timeout` | `10s` |
| `catacommons.provisioning.enabled` | `true` |
| `catacommons.provisioning.retry-interval` / `max-retry-interval` | `30s` / `5m` |
| `catacommons.provisioning.events-retention-time` / `events-retention-size` | `7d` / `2GB` (namespace) |
| `catacommons.provisioning.events-backlog-quota` | `1GB`, `producer_exception` (namespace); must be smaller than the retention size, or the app refuses to start (Pulsar refuses it with `412`) |
| `catacommons.provisioning.compaction-threshold` | `1MB` (compacted topics: the settings topic, which keeps everything). `consumers-retention-time` is gone: the `consumers` topic is non-persistent (orch.md decision 187) |
| `catacommons.audit-bridge.enabled` | `true` |
| `catacommons.audit-bridge.cataponte-url` | `http://cataponte:8082`; set it from `CATAPONTE_URL` |
| `catacommons.audit-bridge.timeout` / `retry-interval` / `max-retry-interval` | `5s` / `10s` / `5m` |
| `catacommons.settings.enabled` / `retry-interval` | `true` (`false` in Cataponte) / `10s` |
| `catacommons.consumers.enabled` | `false` (`true` in Cataudit and Catasonarr) |
| `catacommons.connections.enabled` | `true`: the `ConnectionMonitor`, the `commands` topic and the Pulsar probes, in every app (orch.md decision 191) |
| `catacommons.consumers.status-interval` / `resume-check-interval` | `10s`: wait before trying again to open the status, connections and commands topics (the status is no longer repeated, orch.md decision 188) / `5s` |
| `catacommons.consumers.max-deliveries` | `10`, unless the shared setting `dlq.max-deliveries` says otherwise |

Metric: `catacommons_messages_total{topic, outcome=sent|retried|failed|superseded}`. A sender made with
`createLatestPerKey` (Catapulsar's settings sender) drops a value once a newer value of the same key was sent, so a
value that waited for its retry or for the producer never overwrites a newer one (`superseded`). The retries run on
a thread of their own, `catacommons-retries`, so they are on time even while the `catacommons` thread provisions
Pulsar or registers the audit bridge (work that can wait a few seconds).

## Build

The library is a module of the reactor in `apps/`. It is never published to a repository:

```bash
cd apps
mvn clean install            # catacommons first, then every app
mvn -pl catacommons verify   # the library alone: unit tests + Checkstyle
```

## Integration tests (`CatacumbasContainers`)

The test-jar of catacommons carries `com.catacumbas69.catacommons.test.CatacumbasContainers`: the real Pulsar
(4.2.2) and MongoDB (7.0, replica set) that every app's integration tests run against (orch.md TEST-3,
decision 91). One of each per test JVM, started on first use and shared by every `*IT` class of the module:

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SomethingIT {

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        CatacumbasContainers.register(registry, "cataponte");   // <app>.pulsar.*, spring.data.mongodb.uri
    }
}
```

`pulsarClient()`, `pulsarAdmin()` and `mongoUri(database)` give the test its own clients, and
`setting(key, value)` writes a shared setting on the settings topic as Catapulsar does (call it in `@BeforeAll`,
before the app starts). An app uses it with
the dependency `com.catacumbas69:catacommons` of type `test-jar`, scope `test`, plus `org.testcontainers:pulsar`
(which brings Testcontainers itself) and the failsafe plugin (see Cataponte's `pom.xml`); the MongoDB driver comes
with `spring-boot-starter-data-mongodb`. MongoDB is a plain `mongo:7.0` container started with `--replSet`, and
the replica set is initiated through the driver: Testcontainers' `MongoDBContainer` does it with `docker exec`,
which fails through Podman's API on the Mac.

**Locally they need a container engine.** On necromancer (Podman Desktop, machine `Catacumbas69`), once:

1. Tell Testcontainers where Podman's socket is, in `~/.testcontainers.properties` (read by Maven and IntelliJ):
   ```
   printf 'docker.host=unix://%s\n' "$(podman machine inspect Catacumbas69 --format '{{.ConnectionInfo.PodmanSocket.Path}}')" > ~/.testcontainers.properties
   ```
2. Point Ryuk, Testcontainers' cleanup container, at the Docker socket *inside* Podman's machine. By default
   it mounts the socket by its path on the Mac, which does not exist in the machine
   (`mkdir …Catacumbas69-api.sock: operation not supported`). The machine is rootful and has
   `/var/run/docker.sock` → `/run/podman/podman.sock`. Testcontainers reads this only from the environment
   (`~/.testcontainers.properties` does not work), so in IntelliJ, in **Run → Edit Configurations… → Edit
   configuration templates…**, add to *Environment variables* of the **JUnit** template:
   ```
   TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
   ```
   and the same in **Settings → Build, Execution, Deployment → Build Tools → Maven → Runner → Environment
   variables**. A `mvn` run from a terminal needs it exported in that shell.

Ryuk removes the containers when the test JVM ends, even if it is killed. `CatacumbasContainers` does not stop
them itself: a shutdown hook would stop them while Spring is still closing the app, whose Pulsar and MongoDB
clients would then keep the JVM alive until failsafe kills it 30 s later. If something is left behind,
`podman ps -a` shows it.

The CI needs none of this: GitHub's runners have Docker, and Ryuk works there as it is. The first run downloads
the two images (about 1 GB for Pulsar).
