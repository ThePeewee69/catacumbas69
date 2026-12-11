#!/usr/bin/env bash
# meloes' configuration without secrets, as a tar.gz on stdout, for microshift/host/files in Git (orch.md decision
# 169). Runs on meloes as root. From the Mac, in the clone:
#   ssh meloes sudo bash -s < microshift/host/collect-host-config.sh | tar xzf - -C microshift/host/files
# The paths are the backup's host step (microshift/apps/backup/steps/host.sh) less what holds secrets; the backup
# keeps those. Passwords in NetworkManager's files become "<in the backup>".
set -euo pipefail

PATHS=(
  etc/microshift
  etc/crio/crio.conf.d
  etc/firewalld
  etc/NetworkManager/system-connections
  etc/dnf/dnf.conf
  etc/fstab
  etc/hosts
  etc/hostname
  etc/chrony.conf
  etc/containers/registries.conf.d
  etc/pki/ca-trust/source/anchors
  etc/sysctl.d
  etc/systemd/system
  etc/ssh/sshd_config.d
)
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
for p in "${PATHS[@]}"; do
  if [[ -e "/$p" ]]; then
    mkdir -p "$work/$(dirname "$p")"
    cp -a "/$p" "$work/$p"
  fi
done
# Secrets out: Wi-Fi and VPN passwords and keys
if [[ -d "$work/etc/NetworkManager/system-connections" ]]; then
  find "$work/etc/NetworkManager/system-connections" -type f -exec \
    sed -i -E 's/^(psk|password|private-key|preshared-key|secret[a-z-]*)=.*/\1=<in the backup>/' {} +
fi
chmod -R u+rwX,go+rX "$work"
tar czf - -C "$work" .
