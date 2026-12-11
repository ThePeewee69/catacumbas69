# meloes from scratch

How to make meloes again after a new disk or a reinstall, then put back what the backup kept (orch.md decision 170,
[microshift/apps/backup/README.md](../apps/backup/README.md)). The host's configuration files, without secrets, are in
[files/](files/) (`collect-host-config.sh` copies them from meloes); the pull secret, the SSH keys and the Wi-Fi
passwords are only in the backup (`host.tar.gz`, `secrets.json`).

The steps follow Red Hat's *Installing MicroShift from an RPM package* for the version in TECHNOLOGIES.md (RHEL 9.8,
MicroShift 4.22); check them against that guide when the versions change.

1. **RHEL 9.8**, minimal, on the NUC's NVMe: the root on LVM, and **free space left in the volume group** for TopoLVM
   (the PVCs on meloes' own disk: Seerr, Recyclarr, Pulsar, MongoDB, the registry). Hostname `meloes`; the address
   and DNS as in `files/etc/NetworkManager/` (DNS 192.168.86.1).
2. Register it and turn on the repositories:
   `sudo subscription-manager register`, then
   `sudo subscription-manager repos --enable rhocp-4.22-for-rhel-9-x86_64-rpms --enable fast-datapath-for-rhel-9-x86_64-rpms`.
3. `sudo dnf install -y microshift nfs-utils jq` and `sudo dnf install -y openshift-clients` (`oc`).
4. The backup's `host.tar.gz` (from the NAS, `sudo mount -t nfs 192.168.86.50:/volume1/Backups/meloes /mnt`):
   `sudo tar xzf /mnt/runs/<id>/host.tar.gz -C / etc/crio/openshift-pull-secret etc/microshift etc/firewalld
   etc/dnf/dnf.conf etc/containers/registries.conf.d etc/pki/ca-trust/source/anchors`, then
   `sudo chmod 600 /etc/crio/openshift-pull-secret` and `sudo update-ca-trust`.
5. `sudo systemctl reload firewalld` (the rules came with `/etc/firewalld`), `sudo systemctl enable --now microshift`,
   and wait until `sudo oc get pods -A --kubeconfig /var/lib/microshift/resources/kubeadmin/kubeconfig` shows every
   pod Running. Copy that kubeconfig to `~/.kube/config` for `oc`.
6. **Argo CD** (installed by hand, TECHNOLOGIES.md): `oc create namespace argocd` and its install manifest of the
   version in TECHNOLOGIES.md; then `oc apply -f microshift/bootstrap/microshift.yaml` from a clone of the repo.
7. **Secrets** first, then the apps: the backup's README, *Restore → Secrets* (from the newest run).
8. In ArgoCD, **Sync** in this order: cert-manager, trust-manager, tls, mongodb, mongodb-cluster; then *Restore →
   MongoDB*; then pulsar, dex, argocd-config, monitoring, observability, registry, the apps (cataponte, cataudit,
   catapulsar, catasonarr), media (seerr, recyclarr), backup.
9. The images: `apps/build/push.sh <app>` for each app (the registry's volume is not in the backup).
10. The volumes: *Restore → A volume* (Seerr, Recyclarr, Pulsar Manager).
11. Check: Catapulsar's overview and Backups, Catasonarr's series, Grafana's dashboards, and run
    `backup-now.sh` once.

## Keeping `files/` current

After changing meloes' configuration, from the Mac, in the clone:

```bash
ssh meloes sudo bash -s < microshift/host/collect-host-config.sh | tar xzf - -C microshift/host/files
git status microshift/host
```

It copies the same paths as the backup's host step, without the pull secret, SSH keys and the Wi-Fi and VPN
passwords (`psk=`, `password=` lines become `<in the backup>`).
