#!/usr/bin/env bash
# Removes Catametricas and Catavigia from meloes, with all they left behind (orch.md decision 154). Runs on the Mac,
# AFTER the commit that removes them is pushed (otherwise the root Application microshift puts their Applications
# back); nothing to type but "yes".
#
#   bash microshift/apps/catacumbas69-apps/kill-overkill.sh
#
# It lists what it will delete and asks first; then, in this order:
#   1. the ArgoCD Applications catametricas and catavigia, with their resources (the root Application may have
#      removed the Applications already: then what they left in catacumbas69-apps is deleted by name);
#   2. the system bridges audit-catametricas and audit-catavigia in Cataponte (through its API, so it is audited);
#   3. the Pulsar namespaces catacumbas69/catametricas and catacumbas69/catavigia, with their topics and DLQs
#      (topic by topic: the broker does not allow a forced namespace delete);
#   4. in MongoDB (database catacumbas69): every collection catametricas_* and catavigia_*, and the settings of the
#      two apps in catapulsar_settings. The new Catapulsar forgets them on the settings topic when it starts.
# Nothing is kept: there is no copy. Run it again safely: what is gone is skipped.
set -euo pipefail

MELOES="${MELOES:-meloes}"
APPS_NS=catacumbas69-apps

fail() {  # a refusal that cannot go unnoticed: red on a terminal; $2 = what changed (default: NOTHING CHANGED)
  local red='' reset=''
  if [[ -t 2 ]]; then red=$'\e[1;31m'; reset=$'\e[0m'; fi
  printf '\n%s✘ %s%s\n%s✘ %s%s\n\n' "$red" "$1" "$reset" "$red" "${2:-NOTHING CHANGED}" "$reset" >&2
  exit 1
}

[[ $# -eq 0 ]] || { sed -n '2,17p' "$0" | sed 's/^# \{0,1\}//'; exit 1; }
ssh -o BatchMode=yes "$MELOES" 'oc whoami' >/dev/null || fail "ssh $MELOES 'oc whoami' failed: is the ssh key set up?"

# Every step runs on meloes in bash (meloes' login shell is fish); $1 = what to do: list or delete
remote() {
  ssh -o BatchMode=yes "$MELOES" bash -s -- "$1" "$APPS_NS" <<'SCRIPT'
set -euo pipefail
MODE="$1"; NS="$2"
APPS=(catametricas catavigia)
RETIRED='["catapulsar.catametricas-url","catapulsar.catavigia-url","catametricas.collect-interval-seconds","alerts.check-interval","alerts.debounce","alerts.backlog-limit","alerts.collection-stale-intervals"]'

# ── MongoDB: through the mongod container, with the apps' connection string (never printed) ──
mongo() {
  local uri
  uri=$(oc -n "$NS" get secret catacumbas69-apps-mongodb -o go-template='{{index .data "uri"}}' | base64 -d)
  oc -n mongodb exec catacumbas69-0 -c mongod -- mongosh --quiet "$uri" --eval "$1"
}
MONGO_LIST="const d = db.getSiblingDB('catacumbas69');
d.getCollectionNames().filter(c => /^(catametricas|catavigia)_/.test(c)).sort()
  .forEach(c => print('    collection ' + c + ' (' + d.getCollection(c).estimatedDocumentCount() + ' documents)'));
d.catapulsar_settings.find({ _id: { \$in: $RETIRED } }).forEach(s => print('    setting ' + s._id));"
MONGO_DELETE="const d = db.getSiblingDB('catacumbas69');
d.getCollectionNames().filter(c => /^(catametricas|catavigia)_/.test(c))
  .forEach(c => { d.getCollection(c).drop(); print('    dropped ' + c); });
print('    settings removed: ' + d.catapulsar_settings.deleteMany({ _id: { \$in: $RETIRED } }).deletedCount);"

padmin() {  # pulsar-admin in the broker's pod
  oc -n pulsar exec deploy/pulsar -c pulsar -- bin/pulsar-admin "$@"
}
pulsar_namespaces() {  # the namespaces of the tenant catacumbas69, one per line
  padmin namespaces list catacumbas69 2>/dev/null || true
}

# ── Cataponte's API, through a port-forward on meloes ──
CATAPONTE=http://127.0.0.1:18082
start_forward() {
  oc -n "$NS" port-forward svc/cataponte 18082:8082 >/dev/null 2>&1 &
  FORWARD=$!
  trap 'kill $FORWARD 2>/dev/null || true' EXIT
  for _ in $(seq 1 20); do curl -fsS "$CATAPONTE/api/v1/bridges" >/dev/null 2>&1 && return 0; sleep 0.5; done
  echo "    Cataponte does not answer through the port-forward" >&2
  return 1
}
bridge_ids() {  # "id name" of audit-catametricas and audit-catavigia
  curl -fsS "$CATAPONTE/api/v1/bridges" | python3 -c '
import json, sys
for b in json.load(sys.stdin):
    if b.get("name") in ("audit-catametricas", "audit-catavigia"):
        print(b["id"], b["name"])'
}

if [[ "$MODE" == list ]]; then
  echo "ArgoCD Applications:"
  for a in "${APPS[@]}"; do
    oc -n argocd get application "$a" >/dev/null 2>&1 && echo "    $a (with its resources)" || echo "    $a: already gone"
  done
  echo "Left in $NS:"
  oc -n "$NS" get deploy,svc,route,configmap -o name 2>/dev/null | grep -E '/(catametricas|catavigia)(-config)?$' \
    | sed 's/^/    /' || echo "    nothing"
  echo "Bridges in Cataponte:"
  start_forward && { bridge_ids | sed 's/^/    /'; true; }
  echo "Pulsar namespaces:"
  namespaces=$(pulsar_namespaces)
  for a in "${APPS[@]}"; do
    grep -qx "catacumbas69/$a" <<<"$namespaces" && echo "    catacumbas69/$a (with its topics)" \
      || echo "    catacumbas69/$a: already gone"
  done
  echo "MongoDB (catacumbas69):"
  mongo "$MONGO_LIST"
  exit 0
fi

echo "1. ArgoCD Applications"
for a in "${APPS[@]}"; do
  if oc -n argocd get application "$a" >/dev/null 2>&1; then
    # The finalizer makes ArgoCD delete the Application's resources too
    oc -n argocd patch application "$a" --type merge \
      -p '{"metadata":{"finalizers":["resources-finalizer.argocd.argoproj.io"]}}' >/dev/null
    oc -n argocd delete application "$a" --wait=true --timeout=180s >/dev/null
    echo "    $a deleted, with its resources"
  fi
done
left=$(oc -n "$NS" delete deploy/catametricas svc/catametricas route/catametricas configmap/catametricas-config \
  deploy/catavigia svc/catavigia route/catavigia configmap/catavigia-config --ignore-not-found)
if [[ -n "$left" ]]; then sed 's/^/    /' <<<"$left"; else echo "    nothing of them left in $NS"; fi

echo "2. Bridges in Cataponte"
start_forward
bridge_ids | while read -r id name; do
  curl -fsS -X DELETE -H 'X-Catacumbas69-User: peewee69' "$CATAPONTE/api/v1/bridges/$id" >/dev/null
  echo "    $name deleted"
done

echo "3. Pulsar namespaces"
# The broker refuses a forced namespace delete (forceDeleteNamespaceAllowed=false): its topics go first, then the
# empty namespace. Topics are no longer created there on their own, or a reader still open (Catapulsar's on the
# consumers topic) would bring its topic back in between; a namespace still not empty is tried again.
err=$(mktemp)
namespaces=$(pulsar_namespaces)
for a in "${APPS[@]}"; do
  ns="catacumbas69/$a"
  if ! grep -qx "$ns" <<<"$namespaces"; then
    echo "    $ns: already gone"
    continue
  fi
  if ! padmin namespaces set-auto-topic-creation --disable "$ns" >/dev/null 2>"$err"; then
    echo "    automatic topic creation in $ns not turned off: $(tail -1 "$err")" >&2
    exit 1
  fi
  gone=false
  for attempt in 1 2 3; do
    for t in $(padmin topics list-partitioned-topics "$ns" 2>/dev/null); do
      padmin topics delete-partitioned-topic -f "$t" >/dev/null 2>&1 && echo "    deleted $t" || true
    done
    for t in $(padmin topics list "$ns" 2>/dev/null | grep -v -e '-partition-[0-9]*$' -e '/__'); do
      padmin topics delete -f "$t" >/dev/null 2>&1 && echo "    deleted $t" || true
    done
    if padmin namespaces delete "$ns" >/dev/null 2>"$err"; then
      gone=true
      break
    fi
    echo "    $ns not empty yet (attempt $attempt of 3), trying again in 5 s"
    sleep 5
  done
  if ! $gone; then
    echo "    $ns not deleted: $(grep -i reason "$err" | tail -1)" >&2
    exit 1
  fi
  echo "    $ns deleted"
done
rm -f "$err"

echo "4. MongoDB"
mongo "$MONGO_DELETE"
SCRIPT
}

echo "What will be deleted on $MELOES (no copy is kept):"
remote list || fail "Could not read what is there."
echo
read -r -p "Delete all of this? Type yes: " answer </dev/tty
[[ "$answer" == yes ]] || fail "Not confirmed."
remote delete || fail "A step failed." "The steps before it are done; run the script again to finish."
echo
echo "Done. The images catametricas and catavigia stay in the registry; the DNS records catametricas and catavigia"
echo "(if you made them) can go."
