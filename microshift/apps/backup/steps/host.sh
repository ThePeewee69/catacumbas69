#!/bin/bash
# Step 4 of the backup (orch.md decision 170): meloes' own configuration, read from the host (mounted read-only at
# /host by a privileged step). Only these paths; README.md says how each is put back on a new install.
# The image's tar is busybox's: the paths missing on the host are left out first, so it does not stop.
source /steps/common.sh

PATHS=(
  etc/microshift                         # MicroShift's config (and lvmd.yaml for TopoLVM)
  etc/crio/openshift-pull-secret         # Red Hat's pull secret
  etc/crio/crio.conf.d
  etc/firewalld                          # the ports opened for MicroShift and the routes
  etc/NetworkManager/system-connections  # the network
  etc/dnf/dnf.conf                       # installonly_limit=2 (decision 162)
  etc/fstab
  etc/hosts
  etc/hostname
  etc/chrony.conf
  etc/containers/registries.conf.d       # registry.catacumbas69.com
  etc/pki/ca-trust/source/anchors        # our CA, trusted by the host
  etc/sysctl.d
  etc/systemd/system
  etc/ssh/sshd_config.d
  root/.ssh/authorized_keys
  home/peewee69/.ssh/authorized_keys
  home/peewee69/.config/fish
)
present=()
for p in "${PATHS[@]}"; do
  [[ -e "/host/$p" ]] && present+=("$p")
done
progress host host.tar.gz
if tar czf "$DIR/host.tar.gz" -C /host "${present[@]}" 2>/work/host.log; then
  result host ok host.tar.gz "${#present[@]} of ${#PATHS[@]} paths"
else
  result host failed host.tar.gz "$(tail -n 1 /work/host.log)"
fi
