# Renovate: new versions, one by one

[Renovate](https://docs.renovatebot.com) looks at the charts and images of `microshift/` every day at 06:23 and lists
their new versions; nothing changes until you ask for it (orch.md decision 222). It runs in the namespace `renovate`
through mogenius' [Renovate Operator](https://github.com/mogenius/renovate-operator), whose web UI,
`https://renovate.catacumbas69.com`, signs in through Dex.

| File | Content |
|---|---|
| `/renovate.json5` | What it looks for, and the rules: only `microshift/`, nothing without your tick, three days of age |
| `microshift/argocd/renovate.yaml` | The Application (manual Sync): the operator's chart and this folder |
| `renovate-job.yaml` | When it runs, on which repository, and Renovate's own version |
| `renovate-route.yaml` | The Route `renovate.catacumbas69.com` |
| `renovate-secret.sh` | Runs on the Mac: asks for the GitHub token and keeps it on meloes |

## An update, from start to end

1. On GitHub, **Issues → Dependency Dashboard**: *Pending Approval* has a box for each update. Tick the one you want,
   **never the last box**, *Create all pending approval PRs at once*: it opens the major versions too.
2. It opens the pull request at the next run. For it now: the web UI → the repository's **Trigger**.
3. Read the release notes in the pull request, wait for the workflow `manifests`, and **merge**.
4. ArgoCD: the apps with automated sync (Dex, Loki, cert-manager…) apply it by themselves; the others show
   *OutOfSync* and wait for your Sync.
5. Update the version in `apps/TECHNOLOGIES.md`.

To go back: revert the merge on GitHub. Not after a version that changed the data (MongoDB, Pulsar, Seerr, Recyclarr):
there, the backup too (`microshift/apps/backup`).

**Two limits** (decision 233): MongoDB is offered one major version at a time, and `alpine/k8s`, the backup's kubectl,
only within a minor version of MicroShift's Kubernetes. After a new MicroShift, change its `allowedVersions` in
`renovate.json5`.

GitHub does not notify you of these pull requests: they are opened with your token, so in your name. A pull request you
close without merging is not opened again for that version.

**A version that fixes a security hole waits in the list as any other**: GitHub's alerts know neither images nor charts.

## First time

1. **DNS**: `renovate.catacumbas69.com` pointing at meloes, like the other Routes.
2. **The token**, on GitHub: your picture → **Settings → Developer settings → Personal access tokens → Fine-grained
   tokens → Generate new token**.
   - *Repository access*: **Only select repositories** → `catacumbas69`
   - *Repository permissions*, all **Read and write**: **Contents**, **Issues**, **Pull requests**, **Commit statuses**
     (*Metadata: Read-only* is added by itself)
   - *Expiration*: a year at most; write the day down
3. After the push, on the Mac, before the Sync (the pods wait for both Secrets):
   ```
   bash microshift/apps/dex/dex-secret.sh clients
   bash microshift/apps/renovate/renovate-secret.sh
   ```
4. **Sync** `renovate` in ArgoCD, then open the web UI and run the discovery. The first run takes a few minutes and
   makes the Dependency Dashboard; *Issues* must be on in the repository's settings.

## Troubleshooting

| Symptom | Look at |
|---|---|
| The web UI does not open | `oc -n renovate get pods`, `oc -n renovate get events --sort-by=.lastTimestamp`: a Secret or the ConfigMap `catacumbas69-ca` is missing |
| The web UI is empty | The operator's log: `adminUsers` in `microshift/argocd/renovate.yaml` against the user name Dex sends |
| Every run fails with 401 | The token expired: make another and run `renovate-secret.sh` again |
| No Dependency Dashboard | The run's log in the web UI; the token's permissions; *Issues* off in the repository |
| An app is not in the list | *Detected dependencies*, at the end of the Dependency Dashboard; `renovate.json5` |
| A run's log is gone from the web UI | It is kept until the operator restarts; Loki has them all, namespace `renovate` |
