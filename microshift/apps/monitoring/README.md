# Monitoring on MicroShift

Prometheus and Grafana on **meloes**, in the namespace `monitoring`, synced by ArgoCD (orch.md decision 90).
They are separate from the kube-prometheus-stack of the K3s cluster (`apps/monitoring/`, Flux), which keeps
`grafana.catacumbas69.com` and `prometheus.catacumbas69.com`.

| | |
|---|---|
| Grafana | `https://grafana.microshift.catacumbas69.com`: anyone can look (Viewer); **Sign in** goes through Dex and you are Admin (orch.md decision 98); the local `admin` stays for emergencies |
| Prometheus | `https://prometheus.microshift.catacumbas69.com`: no authentication, home network only |
| Chart | kube-prometheus-stack **93.2.2**, release `prometheus`; values in `kube-prometheus-stack-values.yaml` |
| ArgoCD | Application `monitoring` (`microshift/argocd/monitoring.yaml`): the chart, its values and this folder |
| History | 30 days, at most 17 GB, on a 20 Gi PVC (`topolvm-provisioner`) |
| Grafana data | 1 Gi PVC: what is made in the UI survives restarts |
| Grafana memory | Asks for 256 Mi, limit 1 Gi, `GOMEMLIMIT=800MiB` so Go's garbage collector stops below the limit (512 Mi was too tight for Grafana 12) |

## What it collects

| Target | How | What |
|---|---|---|
| The apps | `apps-podmonitor.yaml`: every pod labelled `app.kubernetes.io/part-of: catacumbas69`, `/actuator/prometheus` | JVM, HTTP, Pulsar client, MongoDB driver, `cataponte_*` (with `cataponte_bridge_state`), `cataudit_*`, `catacommons_*`, `catacumbas69_consumer_paused`, `catacumbas69_connection_up` (orch.md decision 191); label `app` = the app's name |
| Pulsar broker | `pulsar-podmonitor.yaml`: `/metrics/` on port `admin` | Topics, backlog, rates, BookKeeper, and per producer and per consumer (decision 185); `job="broker"` and `kubernetes_pod_name`, as the Pulsar dashboards expect |
| Containers | The chart's kubelet ServiceMonitor (cAdvisor) | CPU, memory, network of every container |
| Pod state | kube-state-metrics | Restarts, Ready, requests and limits |
| meloes | node-exporter (DaemonSet on the host) | CPU, memory, disk, network, temperature (`thermal_zone`, `hwmon`), pressure (PSI) |
| Kubernetes API | The chart's apiserver ServiceMonitor | Requests and latencies of the API server |

Logs and traces are not here: Loki and Tempo run in the namespace `observability`
([`microshift/apps/observability/README.md`](../observability/README.md), orch.md decision 104), and Grafana reads
them through the datasources **Loki** and **Tempo** (`additionalDataSources` in the values: a log line's
`trace_id` opens its trace, a span opens its logs). Sync `monitoring` after changing them.

Not collected, because MicroShift runs them inside its own process and does not expose them: the controller
manager, the scheduler, etcd and kube-proxy (disabled in the values, with their rules).

## Alerts (orch.md decision 154)

Prometheus evaluates the chart's rules and ours, `catacumbas69-alerts.yaml` (Catavigia's checks before it was
removed): `PulsarDeadLetters`, `PulsarBacklog` (above 10 000), `CataponteBridgeFailed`, `CatacumbasConsumerPaused`, `CatacumbasConnectionDown` (a connection of an app down for 15 min, orch.md decision 191)
(warning) and `CatacumbasServiceDown`, `PulsarBrokerDown`, `PulsarStorageFailing`, `CatacumbasMessagesNotSent` (an app gave up
sending events, decision 225; `microshift/apps/pulsar/replay-events.py` puts them back in the audit), `MongoDBNoMajority` (critical;
only StatefulSets with members, as the operator's `catacumbas69-arb` has 0 when there are no arbiters, decision 159),
each after 2 minutes in a row; and Catasonarr's (orch.md decision 157), from its own metrics:
`CatasonarrDownloadClientDown` (critical, 10 min), `CatasonarrIndexersFailing` (no indexer usable, 30 min),
`CatasonarrDownloadNeedsAttention` (12 h in Activity → *Needs attention*: an import blocked or failed, a warning,
an unknown series; decision 197), `CatasonarrTaskFailing` (3 failed runs in a row), `CatasonarrTorrentStalled`
(12 h in Activity → *Stalled*, which tells why and offers *Force resume* or *Replace…*, decision 197) and `CatasonarrFilesFoundOnDisk` (files a
rescan found that Catasonarr did not import; at once, for an hour, decision 160), warnings; and the backup's (decision
169): `BackupFailed` (the newest backup of meloes failed or never ended, from Catapulsar, 5 min) and `BackupTooOld`
(no scheduled backup completed in 26 h, from kube-state-metrics, so it fires with Catapulsar down), warnings; and `VolumeNearlyFull` (a
volume on meloes' disk over 80 % for 15 min, decision 225), a warning. **Alertmanager** (`prometheus-kube-prometheus-alertmanager:9093`, inside the
cluster only, 1 Gi for its silences) holds those firing and sends **ours by email** (orch.md decision 226), once when they start, once a day while they last
and when they pass; the chart's own rules are not sent. Its configuration is `alertmanager.yaml.tmpl`;
`bash microshift/apps/monitoring/alertmanager-secret.sh`, on the Mac, asks for the iCloud address and an app-specific
password, sends a test email and keeps it all in the Secret `alertmanager-email`. With meloes or its internet down,
no email comes.
They are seen in **Grafana → Alerting → Alert rules** (the Prometheus datasource) and **Alert groups** (the
Alertmanager datasource the chart adds), and counted by Catapulsar's 🔔, which opens Grafana's list. A rule is
changed in the file, then commit and Sync `monitoring`; to check one before: `promtool check rules` on the
`spec.groups` of the file. To stop an alert from bothering, silence it in Grafana (Alert groups → Silence).

## Dashboards

| Folder | Dashboard | Source |
|---|---|---|
| catacumbas69 | **catacumbas69 · apps**: replicas up, alerts firing, bridges, messages, audit, consumers paused, Pulsar backlog, HTTP, heap, memory against the limit, restarts | `dashboards/catacumbas69.json` (ours) |
| catacumbas69 | **catacumbas69 · Catasonarr** (orch.md decision 157): download clients and indexers answering, downloads with problems one by one, the queue by state, grabs, imports and failures per day, torrents and held-back releases per hour, the tasks (failures in a row, duration, failed runs) and the API v3 (requests and response time) | `dashboards/catasonarr.json` (ours) |
| catacumbas69 | **catacumbas69 · Audit** (orch.md decision 159): every action the apps told Cataudit, read from MongoDB (data source *Audit*, below). Filters: apps (several; only those with events in the period, so retired apps leave the list, decision 168), *Agrupar por* (minute, hour, day, week) and a flow's trackingId. **Visão geral**: events, flows, actors and failures; events per app over time; the most frequent actions; recent failures. **Fluxos**: flows started per app; the flows of the period (start, end, duration, steps, apps, what started it, last step, failures); a flow's steps in order, seconds after its start (click a trackingId: it opens in a new tab, as Grafana 11.5+ does not read a variable again on a link to the same dashboard in the same tab). **Quem age**: events per actor. **App: …**: one row per app chosen, with its actions over time, its entities and its latest events | `dashboards/audit.json` (ours) |
| catacumbas69 | **meloes · máquina**: CPU, load, memory, swap, disks, pressure, temperature, network, what is reserved on the node, top containers | `dashboards/meloes.json` (ours) |
| Pulsar | **Pulsar · detalhe** (orch.md decision 185): filters by namespace, topic (system topics `__…` left out), subscription and producer. **Resumo**: topics, producers, subscriptions, consumers, messages in the period, backlog, dead-letters left to look at, connections, storage, rates; producers, subscriptions and consumers per topic. **Tópicos**: rate and throughput in and out, messages in the period, backlog and storage per topic (with a *Tipo* column, persistent or non-persistent, read from the topic's name, orch.md decision 189), average message size, backlog quota used, dead-letter topics with messages. **Producers**: rate, throughput and average size per producer. **Subscrições**: one row per subscription (backlog, unacked, consumers, rate, redeliveries), rate, throughput, backlog, unacked, acks, redeliveries and delayed messages per subscription. **Consumers**: blocked on unacked, consumers per subscription, rate, throughput, unacked, redeliveries and permits per consumer. **Storage** (closed): writes and reads, write latency, entry size. The producer and consumer panels need the broker's `exposeProducerLevelMetricsInPrometheus` and `exposeConsumerLevelMetricsInPrometheus` (set by `microshift/apps/pulsar/broker-init-script.sh`) | `dashboards/pulsar-detalhe.json` (ours), in its own ConfigMap `dashboards-pulsar-detalhe` |
| Pulsar | Broker, Topic and Messaging Metrics | `dashboards/pulsar-*.json`, from [streamnative/apache-pulsar-grafana-dashboard](https://github.com/streamnative/apache-pulsar-grafana-dashboard) (`dashboards.kubernetes/`, commit `9a61a26`, Apache 2.0); changed: the `DataSource` variable no longer hides datasources named `Prometheus` (its `regex`), which hid the only one here |
| JVM | JVM (Micrometer), Spring Boot 3.x Statistics | `dashboards/jvm-micrometer.json` and `dashboards/spring-boot-3.json`, from grafana.com: 4701 revision 10 and 19004 as published on 2026-11-11; changed: every `${DS_PROMETHEUS}` (and one fixed uid) points at the datasource `prometheus` |
| Logs | **pods · logs**: every pod's log, filtered by namespace, app, pod, container, level (Loki's `detected_level`), text or regex, and trace ID; lines per level; tables of errors and warnings per namespace and app and of the 10 noisiest pods; the logs, oldest first and opened at the newest line like `tail`, our apps' JSON shown as `[thread] [Class] message` (with the stack trace) | `dashboards/pods-logs.json` (ours) |
| Logs | **meloes · journal**: meloes' journal by unit, program and priority, with text search; lines per priority; tables of errors per unit and of the noisiest programs; the journal, oldest first and opened at the newest line | `dashboards/meloes-journal.json` (ours) |
| General | The chart's Kubernetes, node and Prometheus dashboards | kube-prometheus-stack |

The JSON files are loaded by Grafana's sidecar from the ConfigMaps that `kustomization.yaml` generates (label
`grafana_dashboard`, annotation `grafana_folder`). To change one: edit it in Grafana, **Export → Save to file**,
replace the JSON here, commit and Sync. A dashboard made only in the UI lives in Grafana's PVC, not in git.

## One-time setup

The `oc` commands run on meloes, in the clone of the repository (`git pull` first).

1. **DNS**: two records pointing at meloes, like the other Routes: `grafana.microshift.catacumbas69.com` and
   `prometheus.microshift.catacumbas69.com`.
2. **PSI** (pressure): the kernel needs `psi=1` (done on 2026-11-11 with
   `sudo grubby --update-kernel=ALL --args="psi=1"` and a reboot). Check: `cat /proc/pressure/cpu`.
3. **Grafana's admin password**, before the first Sync:
   ```
   bash microshift/apps/monitoring/grafana-secret.sh
   ```
   It creates the namespace and the Secret `monitoring/grafana-admin` with a random password, never shown.
   See [The admin password](#the-admin-password) to log in or choose your own.
4. **ArgoCD**:
   ```
   oc apply -f microshift/argocd/monitoring.yaml
   ```
   Then **Sync** `monitoring` in the UI. The first Sync installs the operator's CRDs (Server-Side Apply) and
   takes a few minutes; if the PodMonitors fail because their CRD is not there yet, Sync again.
5. **Check**:
   ```
   oc -n monitoring get pods
   ```
   Every pod `Running`: the operator, `prometheus-prometheus-kube-prometheus-prometheus-0`, Grafana,
   kube-state-metrics and the node-exporter. Then, in Prometheus, **Status → Targets**: every target `UP`.

## The audit in Grafana (orch.md decision 159)

Grafana reads Cataudit's collection `catacumbas69.cataudit_events` itself, through the community plugin
[haohanyang-mongodb-datasource](https://github.com/haohanyang/mongodb-datasource) (Apache-2.0; Grafana's own
MongoDB plugin is Enterprise only). The plugin is **not signed**: `grafana.ini` lets only it load unsigned, and
`GF_PLUGINS_PREINSTALL_SYNC` installs version 0.5.0 from its GitHub release before Grafana starts. The data source
**Audit** (uid `catacumbas69-audit`, not editable in the UI) connects as MongoDB's user `grafana-audit`, whose role
`catacumbas69-audit-reader` (in `microshift/apps/mongodb/mongodb-cluster.yaml`) may only read `cataudit_events`
(and run `dbStats` and `listCollections` on the database, for the data source's check and its query editor). It
reads from a secondary when one answers (`readPreference=secondaryPreferred`).

The user's password is generated on meloes and never shown: `grafana-audit-secret.sh` creates
`mongodb/grafana-audit-password` (the operator reads it to create the user) and copies it to
`monitoring/grafana-audit-mongodb`, which Grafana gets as `GRAFANA_AUDIT_MONGO_PASSWORD` (optional: without it
Grafana starts, and only *Audit* fails).

**Install, once, in this order.** `mongodb-cluster` syncs by itself on a push, and the operator stops at a user
whose password Secret is missing, so the Secret comes **before the push** that adds the user:

1. From the Mac, in the clone, before pushing: `ssh meloes bash -s < microshift/apps/monitoring/grafana-audit-secret.sh`
   (the script runs on meloes without being there yet) — the password, in both namespaces.
2. Push. ArgoCD syncs `mongodb-cluster` by itself; the operator adds the role and the user. It is done when
   `oc -n mongodb get mdbc catacumbas69` says `Running` and `oc -n mongodb get secret grafana-audit-connection`
   exists.
3. ArgoCD: **Sync `monitoring`**, without FORCE. Grafana restarts, downloads the plugin and adds the data source
   and the dashboard. `oc -n monitoring logs deploy/prometheus-grafana -c grafana | grep -i mongodb` shows the
   plugin installed.
4. Grafana → **Connections → Data sources → Audit → Test**: *Successfully connects to MongoDB*.
5. Grafana → **Dashboards → catacumbas69 → catacumbas69 · Audit**.

A new version of the plugin: change the version (twice) in `GF_PLUGINS_PREINSTALL_SYNC`, commit, Sync
`monitoring`. A new password: delete `mongodb/grafana-audit-password`, run step 1 again (on meloes,
`bash microshift/apps/monitoring/grafana-audit-secret.sh`), then `oc -n monitoring rollout restart
deploy/prometheus-grafana`; the operator changes the user's password by itself.

## Login through Dex

Anyone can look at the dashboards without logging in. To change things, **Sign in** (top right): Grafana goes
straight to Dex (`auto_login`), and the user `peewee69` is Admin (`role_attribute_path` in the values; anyone else
Dex knew would be refused). **Sign out** ends Dex's session too. The client secret is in the Secret
`monitoring/grafana-oidc` and Dex's CA in the ConfigMap `catacumbas69-ca` (trust-manager); both must exist before
the Sync that brings the login: see [`microshift/apps/dex/README.md`](../dex/README.md).

## The admin password

The local `admin` is for emergencies (Dex down): open
`https://grafana.microshift.catacumbas69.com/login?disableAutoLogin=true` to get the login form.
On meloes, in the clone:

| Command | What it does |
|---|---|
| `bash microshift/apps/monitoring/grafana-secret.sh show` | Prints the current password, to copy into the login form |
| `bash microshift/apps/monitoring/grafana-secret.sh set` | Asks twice for a password of your own (at least 12 characters; not shown, not kept in the shell history) and makes it the admin's |
| `bash microshift/apps/monitoring/grafana-secret.sh rotate` | The same with a new random password |

Grafana takes the password from the Secret **only the first time it starts**, when it creates its database on
its PVC; after that the database has its own copy. So `set` and `rotate` change it in both places: in the
database, with `grafana cli admin reset-admin-password --password-from-stdin` inside the Grafana pod, and in the
Secret, so that `show` stays right. The password goes through stdin, never on a command line. Grafana must be
running.

**Forgot it?** `set` also works when you no longer know the current one: it does not ask for it.

You can also change it in Grafana (**Profile → Change password**), but then the Secret keeps the old one and
`show` prints a password that no longer works. Prefer `set`.

## Security context constraints

`monitoring-scc.yaml` grants them declaratively, instead of `oc adm policy`:
- `nonroot-v2` to every service account of the namespace: the chart's pods run with fixed non-root UIDs
  (Prometheus 1000, Grafana 472, kube-state-metrics and the operator 65534), which `restricted-v2` refuses;
- `privileged` only to the node-exporter's service account, which needs the host's network, processes and
  filesystems.

## Troubleshooting

| Symptom | Look at |
|---|---|
| A pod stays in `CreateContainerConfigError` or is never created | `oc -n monitoring get events --sort-by=.lastTimestamp`: an SCC refusal names the field it refuses |
| *Audit* says `missing MongoDB username or password` | `monitoring/grafana-audit-mongodb` is missing: `grafana-audit-secret.sh copy`, then restart Grafana |
| *Audit* says `authentication failed` | The user is not there yet (`oc -n mongodb get mdbc catacumbas69`), or the two Secrets differ: `grafana-audit-secret.sh copy` |
| The audit dashboard's panels say the plugin is not found | `oc -n monitoring logs deploy/prometheus-grafana -c grafana \| grep -i plugin`: the download from GitHub, or the unsigned plugin refused (`allow_loading_unsigned_plugins`) |
| Grafana `CreateContainerConfigError` | The Secret `grafana-admin` is missing: setup step 3; or `grafana-oidc` (`dex-secret.sh create`) |
| Grafana `ContainerCreating` | The ConfigMap `catacumbas69-ca` is missing in `monitoring`: trust-manager, [`microshift/apps/tls/README.md`](../tls/README.md) |
| Sign in fails with a certificate error | `tls_client_ca` in the values and the ConfigMap above |
| A target `DOWN` in Prometheus | Its error is on the Targets page; for an app, `curl https://<app>.catacumbas69.com/actuator/prometheus` |
| The pressure panels are empty | `cat /proc/pressure/cpu`: no file means `psi=1` is missing |
| Prometheus restarts with `OOMKilled` | Raise `prometheus.prometheusSpec.resources.limits.memory` in the values |
| Grafana stops answering and restarts with exit 137 | Memory near its limit: compare with `grafana.resources.limits.memory`; raise it and `grafana.env.GOMEMLIMIT` (about 80 % of the limit) together |
