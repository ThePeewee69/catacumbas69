# Backup of meloes

What meloes needs to come back after a broken disk or a reinstall, copied every day to the NAS (orch.md decision
169). The manifests (apps, ArgoCD, monitoring…) are in Git and ArgoCD makes them again; this is what Git does not
have.

| What | File in the run's folder | How it is read |
|---|---|---|
| MongoDB, every database (the apps' state: series, episodes, profiles, settings, audit…) | `mongodb.archive.gz` | `mongodump` from a secondary, as the user `catacumbas69-backup` (role `backup`) |
| Every Secret of every namespace, not encrypted (Hugo's choice): our CA, Dex, MongoDB's passwords, the API keys, tokens… | `secrets.json` | `kubectl get secrets -A`, without the service accounts' tokens and Helm's releases |
| The volumes with settings: Seerr (`/app/config`, without its image cache), Recyclarr (`/state`), Pulsar Manager (its HerdDB) | `pvc/<namespace>-<claim>.tar.gz` | `tar` through the running pod. Pulsar's broker and the registry are left out (Hugo): the apps make their topics again and `push.sh` the images |
| meloes' own configuration: `/etc/microshift`, the pull secret, CRI-O, firewalld, NetworkManager, `dnf.conf`, `fstab`, `hosts`, chrony, registries, our CA, sysctl, systemd units, SSH | `host.tar.gz` | a privileged step that mounts the host read-only (`steps/host.sh` lists the paths) |
| Catasonarr's own backup (decision 171) | `/volume1/Backups/meloes/catasonarr/` | asked from Catasonarr with its API key; it writes it and keeps its own retention |

Each run is a folder `runs/<start in UTC>/` (`2026-12-11T04-00-03Z`) in **192.168.86.50:/volume1/Backups/meloes**,
with `run.json`: who asked, when, each step's result, sizes. **Retention**: the newest 20 runs, and the first completed
run of each of the last 6 months; the rest is removed at the end of each run.

## When

- **Every day at 04:00** (Lisbon), the CronJob `backup/meloes-backup`.
- **By hand**, three ways, all the same backup:
  - **Catapulsar → Backups → Backup now** (it records who asked: `backup.requested`);
  - **ArgoCD**: Application `backup` → the CronJob `meloes-backup` → ⋮ → **Create Job**;
  - **from the Mac**: `ssh meloes bash -s < microshift/apps/backup/backup-now.sh` (it shows each step and ends as
    the backup did).

Catapulsar → **Backups** lists every run, its steps and sizes, and records each one that ends (`backup.completed`,
`backup.failed`) or that the retention removes (`backup.pruned`) for the audit. Alerts: **BackupFailed** (the newest
run failed, from Catapulsar) and **BackupTooOld** (no scheduled run completed in 26 h, from kube-state-metrics).

While a run goes, each step writes `runs/<id>/progress.json` (decision 172; `steps/common.sh`): the part running now
(of nine: preparing, MongoDB, the Secrets, the three volumes, Catasonarr's backup, the host's files, the end), the file
it writes and its size, every 2 s, and the results of the parts done; the end removes it. Catapulsar shows it as a
percentage, each part weighed by its size in the last completed run, in the run's row and in the dialog Backup now
opens.

## Install (once)

1. On the Synology, **Control Panel → Shared Folder → Create**: `Backups`; then **Edit → NFS Permissions → Create**:
   hostname `meloes`'s address, *Read/Write*, *Squash: Map all users to admin*, *Allow connections from non-privileged
   ports*. Then, in File Station, a folder `meloes` inside `Backups`.
2. From the Mac, in the clone, **before pushing** (mongodb-cluster syncs by itself and its operator stops without the
   Secret): `ssh meloes bash -s < microshift/apps/backup/backup-secret.sh`. It creates the password of MongoDB's user
   `catacumbas69-backup` (never shown) and copies it to `backup/backup-mongodb`.
3. Commit and push: the root Application makes the Application `backup`; mongodb-cluster adds the user.
4. ArgoCD: **Sync** `backup`, then `catapulsar` (its new volume and service account) and `catasonarr` (decision 171).
5. Try it: `ssh meloes bash -s < microshift/apps/backup/backup-now.sh`, then Catapulsar → Backups.

## Restore

Everything below runs on meloes with `oc` (fish: run each block with `bash -s` or paste it into `bash`). `RUN` is
the run's folder; with the NAS mounted on meloes (`sudo mount -t nfs 192.168.86.50:/volume1/Backups/meloes /mnt`) it
is `/mnt/runs/<id>`. A whole new meloes: first [microshift/host/README.md](../../host/README.md).

**Secrets**, before the apps (MongoDB's operator, Dex, the apps need them):

Ours only: MicroShift makes its own (`openshift-*`, `kube-*`) again, and old ones would break it.

```bash
RUN=/mnt/runs/2026-12-11T04-00-03Z
jq '{apiVersion, kind, items: [.items[] | select(.metadata.namespace | test("^(openshift|kube)-|^kube-system$|^default$") | not)]}' \
  "$RUN/secrets.json" >/tmp/ours.json
jq -r '[.items[].metadata.namespace] | unique[]' /tmp/ours.json \
  | xargs -I{} sh -c 'oc get namespace {} >/dev/null 2>&1 || oc create namespace {}'
oc apply -f /tmp/ours.json && rm /tmp/ours.json
```

Only some: `jq '{apiVersion, kind, items: [.items[] | select(.metadata.namespace == "dex")]}' "$RUN/secrets.json" |
oc apply -f -`.

**MongoDB** (after the ReplicaSet is Running), as `peewee69`, whose password is in `mongodb/mongodb-password`. The
users and roles are the operator's, so `admin` and `config` are left out; `--drop` replaces each collection:

```bash
RUN=/mnt/runs/2026-12-11T04-00-03Z
PASSWORD="$(oc -n mongodb get secret mongodb-password -o jsonpath='{.data.password}' | base64 -d)"
oc -n mongodb run mongo-restore -i --rm --restart=Never --image=docker.io/library/mongo:7.0 -- \
  mongorestore --uri="mongodb://peewee69:$PASSWORD@catacumbas69-svc.mongodb.svc.cluster.local:27017/?replicaSet=catacumbas69&authSource=admin" \
  --gzip --archive --drop --nsExclude='admin.*' --nsExclude='config.*' < "$RUN/mongodb.archive.gz"
unset PASSWORD
```

One database or collection only: add `--nsInclude='catacumbas69.catasonarr_*'`. Catasonarr alone is easier from its
own Backups (decision 171): it merges, or forces as it was.

**A volume** (the app running, then restarted to read it):

```bash
RUN=/mnt/runs/2026-12-11T04-00-03Z
oc -n media exec -i deploy/seerr -- tar xzf - -C /app/config < "$RUN/pvc/media-seerr-config.tar.gz"
oc -n media rollout restart deploy/seerr
oc -n media exec -i deploy/recyclarr -- tar xzf - -C /state < "$RUN/pvc/media-recyclarr-state.tar.gz"
oc -n pulsar exec -i deploy/pulsar-manager -- tar xzf - -C /pulsar-manager/pulsar-manager/dbdata \
  < "$RUN/pvc/pulsar-pulsar-manager-data-pvc.tar.gz"
```

**meloes' files**: `sudo tar xzf "$RUN/host.tar.gz" -C / etc/microshift` (one path at a time, after looking at it:
`tar tzf "$RUN/host.tar.gz"`), then restart what reads it (`sudo systemctl restart microshift`).

## When it fails

| Seen | Why, and what to do |
|---|---|
| `mongodb: failed … authentication failed` | The user is not there yet (`oc -n mongodb get mdbc catacumbas69`) or the two Secrets differ: `backup-secret.sh copy` |
| `pvc:…: no running pod` | The app was down at 04:00; the next run copies it |
| `catasonarr: failed HTTP 401` | Catasonarr's API key changed: nothing to do here, the step reads it from `catasonarr-api-key` each time; see Catasonarr's log |
| The pod does not start: `MountVolume.SetUp failed` | The NAS refuses meloes: the share's NFS permissions (Install, step 1) |
| `host: failed` | A path the busybox tar could not read; `oc -n backup logs job/<job> -c host` |
| No run at all | `oc -n backup get cronjob,jobs,pods`; the CronJob needs the Secret `backup-mongodb` only for its MongoDB step |

Each step's output: `oc -n backup logs job/<job> -c start|mongodb|cluster|host|finish`.
