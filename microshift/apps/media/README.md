# Media apps on MicroShift

The media apps that run on meloes, in the namespace `media` (orch.md decision 116): **Seerr** and **Recyclarr**; the
others still run in K3s (`apps/media/`) and come here when they leave it.

| App | Port | Route | Login |
|---|---|---|---|
| Seerr | 5055 | `https://seerr.catacumbas69.com` | Seerr's own, with Plex accounts |
| Recyclarr | 7982 (web UI and API, Service `recyclarr`), 7983 (health, metrics) | `https://recyclarr.catacumbas69.com` | Dex for the web UI; its API key for its own CLI and Catasonarr |

## Seerr

[Seerr](https://docs.seerr.dev) takes requests for series and films: the merge of Overseerr and Jellyseerr.
Official image `ghcr.io/seerr-team/seerr`, pinned in `seerr/seerr-deployment.yaml`; ArgoCD Application `seerr`
(manual Sync). It runs as the image's `node` user (UID 1000) through its own service account with the SCC
`nonroot-v2`. Its settings and SQLite database are in `/app/config`, a 5 Gi volume on meloes' disk (`seerr-config`;
SQLite on NFS can corrupt). It trusts our CA (`NODE_EXTRA_CA_CERTS`, the ConfigMap `catacumbas69-ca` that
trust-manager writes in `media`), so it reaches Catasonarr through its Route.

### First time

1. **DNS**: `seerr.catacumbas69.com` pointing at meloes, like the other Routes.
2. **Sync** `seerr` in ArgoCD (after the push that brings `microshift/argocd/seerr.yaml`). The pod waits in
   `ContainerCreating` until trust-manager has written `catacumbas69-ca` in `media` (seconds; `tls` syncs on its
   own).
3. Open `https://seerr.catacumbas69.com` and follow Seerr's setup: **Plex** (sign in with Plex, pick the server and
   the libraries).
4. **Catasonarr as Sonarr**: Settings → Services → Sonarr → *Add Sonarr Server*:
   - Server name `Catasonarr`, **Default server** ticked
   - Hostname `catasonarr.catacumbas69.com`, port `443`, **Use SSL** ticked, URL base empty
   - API key: the key of the Sonarr Catasonarr replaces (Sonarr → Settings → General → API Key)
   - *Test*, then quality profile, root folder (e.g. `/data/Series`), language profile (the only one) and
     **Season folders** ticked
   - **Enable automatic search** off until Catasonarr searches (phase 2); a request with it on still adds the
     series, and the search ends *unsuccessful*
5. Request a series in Seerr: it appears in Catasonarr's Series page.

### Every update

Change the tag in `seerr/seerr-deployment.yaml` to the new release (<https://github.com/seerr-team/seerr/releases>),
commit, push and Sync. Read the release notes first: Seerr's own database is migrated when it starts.

## Recyclarr

[Recyclarr](https://recyclarr.dev) 9 (orch.md decision 152) syncs Catasonarr's series profile, `recyclarr/recyclarr.yml`
(qualities, sizes, the TRaSH Guides' custom formats), into Catasonarr every **Sunday at 04:17** (Lisbon;
`recyclarr/settings.yml`). Official image `ghcr.io/recyclarr/recyclarr`, one exact
version pinned in `recyclarr/recyclarr-deployment.yaml` (orch.md decision 219); ArgoCD Application `recyclarr`
(manual Sync). Since 9.0 it is a server: it clones the TRaSH Guides from GitHub when it starts (an emptyDir) and keeps
its sync state on a 1 Gi volume (`recyclarr-state`; lost, it finds the custom formats again by name). It reaches
Catasonarr inside the cluster, `http://catasonarr.catacumbas69-apps.svc.cluster.local:8086/recyclarr`: under
`/recyclarr` Catasonarr says it is Sonarr, which Recyclarr requires. What Recyclarr does not cover is in
`microshift/apps/catacumbas69-apps/catasonarr/profiles/catasonarr.yml`, which Catasonarr applies itself.

Catasonarr's **System → Tasks** (orch.md decision 153) shows Recyclarr's next sync, read from its API through the
Service `recyclarr` (`http://recyclarr.media.svc.cluster.local:7982`, inside the cluster only), its syncs as they
reach `/recyclarr`, and *Run now*, which asks Recyclarr for a sync (`POST /api/v1/sync/jobs`).

**Its web UI** (orch.md decision 219), `https://recyclarr.catacumbas69.com`, signs in through Dex: what needs
attention, each past sync and what it changed or could not change, and a sync now. Use it to look and to sync only:
`recyclarr.yml` comes from this repository and is mounted read-only, so the profiles are changed here (*Every change*,
below).

### First time

0. **The web UI's login**: `recyclarr.catacumbas69.com` pointing at meloes in the DNS, like the other Routes, and
   Dex's client (on the Mac; nothing to type), before the Sync, since the pod waits for its Secret:
   ```
   bash microshift/apps/dex/dex-secret.sh clients
   ```
1. **Secrets** (on the Mac; nothing to type; after `catasonarr-secret.sh api-key`):
   ```
   bash microshift/apps/media/recyclarr/recyclarr-secret.sh
   ```
   It makes Recyclarr's own API key (`media/recyclarr-api-key`), copies Catasonarr's into `media`
   (`media/catasonarr-api-key`) and Recyclarr's into `catacumbas69-apps` (`catacumbas69-apps/recyclarr-api-key`,
   for System → Tasks), all on meloes, then restarts both. Run it again after changing Catasonarr's key.
2. **Sync** `recyclarr` in ArgoCD (after the push that brings `microshift/argocd/recyclarr.yaml`). The first start
   clones the guides: up to a few minutes before it is ready.
3. A sync now, instead of waiting for Sunday:
   ```
   oc -n media exec deploy/recyclarr -- recyclarr sync
   ```

### Every change

A change in Catasonarr's settings that recyclarr.yml holds (the profile, the sizes, the guides' custom formats):
Catasonarr → Quality profiles → **Export YAML**: its recyclarr.yml holds only the profiles and custom formats marked
**Recyclarr** (what Recyclarr synced, or an import of recyclarr.yml brought), so it replaces `recyclarr/recyclarr.yml`
whole. Commit, push and Sync; the new ConfigMap restarts Recyclarr. Without it, Sunday's sync undoes the change.

### Every update

Merge the pull request asked for in Renovate (orch.md decision 222), or change the tag in
`recyclarr/recyclarr-deployment.yaml` to the new release (<https://github.com/recyclarr/recyclarr/releases>), commit and
push; then Sync. Never to an older one: its state may have been migrated.

