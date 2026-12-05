#!/usr/bin/env bash
# Recyclarr's secrets on meloes (orch.md decision 152). Runs on the Mac; every oc command goes to meloes over ssh
# (key-based: `ssh meloes oc whoami` must work without a password). Nothing to type, and no key passes through the
# Mac: both are made or copied on meloes.
#
#   bash microshift/apps/media/recyclarr/recyclarr-secret.sh
#
# Writes in the namespace media:
#   recyclarr-api-key (key api-key): a new random API key for the Recyclarr server (64 hexadecimal characters), only
#     for Recyclarr's own CLI (oc -n media exec deploy/recyclarr -- recyclarr sync). Kept when it already exists.
#   catasonarr-api-key (key api-key): a copy of Catasonarr's (catacumbas69-apps/catasonarr-api-key, written by
#     catasonarr-secret.sh api-key), which Recyclarr sends to Catasonarr. Run this again after changing that key.
# Then restarts Recyclarr, which reads the Secrets only when it starts.
set -euo pipefail

MELOES="${MELOES:-meloes}"
NS=media

on_meloes() { ssh -o BatchMode=yes "$MELOES" "$@"; }

fail() {  # a refusal that cannot go unnoticed: red on a terminal, and NOTHING CHANGED on a line of its own
  local red='' reset=''
  if [[ -t 2 ]]; then red=$'\e[1;31m'; reset=$'\e[0m'; fi
  printf '\n%s✘ %s%s\n%s✘ NOTHING CHANGED%s\n\n' "$red" "$1" "$reset" "$red" "$reset" >&2
  exit 1
}

[[ $# -eq 0 ]] || { sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//'; exit 1; }
on_meloes 'oc whoami' >/dev/null || fail "ssh $MELOES 'oc whoami' failed: is the ssh key set up?"
on_meloes "oc -n catacumbas69-apps get secret catasonarr-api-key" >/dev/null 2>&1 \
  || fail "catacumbas69-apps/catasonarr-api-key does not exist: run catasonarr-secret.sh api-key first."
on_meloes "oc create namespace $NS --dry-run=client -o yaml | oc apply -f -" >/dev/null

# The copy: read and written inside one bash on meloes (its login shell is fish, which has no k=...), the key only
# in its variable (printf is a builtin). The script is quoted ('SCRIPT'): nothing in it is expanded on the Mac; NS
# goes as bash's first argument.
ssh -o BatchMode=yes "$MELOES" bash -s -- "$NS" >/dev/null <<'SCRIPT'
set -euo pipefail
k=$(oc -n catacumbas69-apps get secret catasonarr-api-key -o go-template='{{index .data "api-key"}}')
printf 'apiVersion: v1\nkind: Secret\nmetadata:\n  name: catasonarr-api-key\n  namespace: %s\ntype: Opaque\ndata:\n  api-key: %s\n' \
  "$1" "$k" | oc apply -f -
SCRIPT
echo "Secret $NS/catasonarr-api-key written (a copy of Catasonarr's)."

if on_meloes "oc -n $NS get secret recyclarr-api-key" >/dev/null 2>&1; then
  echo "Secret $NS/recyclarr-api-key kept."
else
  ssh -o BatchMode=yes "$MELOES" bash -s -- "$NS" >/dev/null <<'SCRIPT'
set -euo pipefail
k=$(openssl rand -hex 32)
printf 'apiVersion: v1\nkind: Secret\nmetadata:\n  name: recyclarr-api-key\n  namespace: %s\ntype: Opaque\nstringData:\n  api-key: %s\n' \
  "$1" "$k" | oc apply -f -
SCRIPT
  echo "Secret $NS/recyclarr-api-key written."
fi

if on_meloes "oc -n $NS get deploy recyclarr" >/dev/null 2>&1; then
  on_meloes "oc -n $NS rollout restart deploy/recyclarr" >/dev/null
  echo "Recyclarr restarted."
fi
