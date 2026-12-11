#!/bin/bash
# Step 3 of the backup (orch.md decision 170): what is in the cluster and not in Git.
#   secrets.json        every Secret of every namespace, as it is (not encrypted: Hugo's choice), without the
#                       service accounts' tokens and Helm's releases, which are made again by themselves
#   pvc/<ns>-<name>.tar.gz   the volumes on meloes' own disk that hold settings: Seerr, Recyclarr, Pulsar Manager.
#                       Read through the running pod (tar), as a backup pod could not mount another namespace's
#                       volume; Pulsar's broker and the registry are left out (Hugo)
#   Catasonarr's own backup, made by Catasonarr in /backups/catasonarr (decision 171), asked with its API key
source /steps/common.sh

# ── Secrets ──
mkdir -p "$DIR"
progress secrets secrets.json
if kubectl get secrets -A -o json 2>/work/secrets.log | jq '{apiVersion: "v1", kind: "List", items: [.items[]
      | select(.type != "kubernetes.io/service-account-token" and .type != "helm.sh/release.v1")
      | del(.metadata.uid, .metadata.resourceVersion, .metadata.creationTimestamp, .metadata.managedFields,
            .metadata.ownerReferences)]}' >"$DIR/secrets.json" && [[ -s "$DIR/secrets.json" ]]; then
  result secrets ok secrets.json "$(jq '.items | length' "$DIR/secrets.json") Secrets"
else
  result secrets failed secrets.json "$(tail -n 1 /work/secrets.log)"
fi

# ── Volumes, through their pods ──
mkdir -p "$DIR/pvc"
volume() {
  local namespace="$1" selector="$2" container="$3" path="$4" name="$5" exclude="${6:-}" pod file
  file="pvc/$namespace-$name.tar.gz"
  progress "pvc:$namespace/$name" "$file"
  pod="$(kubectl -n "$namespace" get pod -l "$selector" --field-selector=status.phase=Running \
    -o jsonpath='{.items[0].metadata.name}' 2>/dev/null)"
  if [[ -z "$pod" ]]; then
    result "pvc:$namespace/$name" failed "" "no running pod ($selector)"
    return
  fi
  if kubectl -n "$namespace" exec "$pod" -c "$container" -- tar czf - -C "$path" ${exclude:+--exclude="$exclude"} . \
      >"$DIR/$file" 2>/work/pvc.log; then
    result "pvc:$namespace/$name" ok "$file"
  else
    result "pvc:$namespace/$name" failed "$file" "$(tail -n 1 /work/pvc.log)"
  fi
}
volume media app.kubernetes.io/name=seerr seerr /app/config seerr-config ./cache
volume media app.kubernetes.io/name=recyclarr recyclarr /state recyclarr-state
volume pulsar app=pulsar-manager pulsar-manager /pulsar-manager/pulsar-manager/dbdata pulsar-manager-data-pvc

# ── Catasonarr's own backup ──
progress catasonarr
key="$(kubectl -n catacumbas69-apps get secret catasonarr-api-key -o jsonpath='{.data.api-key}' 2>/dev/null \
  | base64 -d 2>/dev/null)"
if [[ -z "$key" ]]; then
  result catasonarr failed "" "Secret catacumbas69-apps/catasonarr-api-key not read"
else
  answer="$(curl -sS --max-time 600 -X POST -H "X-Api-Key: $key" -H 'Content-Type: application/json' \
    -d "{\"reason\":\"meloes backup $ID\"}" -w '\n%{http_code}' \
    http://catasonarr.catacumbas69-apps.svc.cluster.local:8086/api/v1/backups 2>&1)"
  code="$(tail -n 1 <<<"$answer")"
  body="$(sed '$d' <<<"$answer")"
  if [[ "$code" == 201 || "$code" == 200 ]]; then
    result catasonarr ok "" "$(jq -r '.name // "made"' <<<"$body" 2>/dev/null)" \
      "$(jq -r '.bytes // 0' <<<"$body" 2>/dev/null || echo 0)"
  else
    result catasonarr failed "" "HTTP $code $(jq -r '.title // .detail // empty' <<<"$body" 2>/dev/null | head -c 200)"
  fi
fi
unset key
