#!/usr/bin/env bash
# Frees the image registry on meloes (decision 82): of every image keeps the newest KEEP tags (by the date the
# image was built) and every tag in use, deletes the rest, then garbage-collects the registry's storage and
# restarts it. Runs on the Mac, from anywhere in the repository; lists what goes and asks for "yes" first.
#
#   apps/build/prune-registry.sh           keeps 5 tags per image
#   KEEP=3 apps/build/prune-registry.sh    keeps 3
#
# In use = the newTag of each app in microshift/apps/catacumbas69-apps/*/kustomization.yaml (this working tree)
# and every image of the pods and Deployments running in catacumbas69-apps. Tags that share an image with a kept
# tag stay with it. Do not run apps/build/push.sh meanwhile: a push during the garbage collection can lose layers.
# Environment: KEEP (default 5), REGISTRY (default registry.catacumbas69.com), MELOES (default meloes).
set -euo pipefail

KEEP="${KEEP:-5}"
REGISTRY="${REGISTRY:-registry.catacumbas69.com}"
MELOES="${MELOES:-meloes}"
APPS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_DIR="$(git -C "$APPS_DIR" rev-parse --show-toplevel)"
MANIFESTS="$REPO_DIR/microshift/apps/catacumbas69-apps"

fail() {  # a refusal that cannot go unnoticed: red on a terminal; $2 = what changed (default: NOTHING CHANGED)
  local red='' reset=''
  if [[ -t 2 ]]; then red=$'\e[1;31m'; reset=$'\e[0m'; fi
  printf '\n%s✘ %s%s\n%s✘ %s%s\n\n' "$red" "$1" "$reset" "$red" "${2:-NOTHING CHANGED}" "$reset" >&2
  exit 1
}

[[ "$KEEP" =~ ^[1-9][0-9]*$ ]] || fail "KEEP must be a number from 1 up, not '$KEEP'."
command -v python3 >/dev/null || fail "python3 is missing (it comes with the Xcode command line tools)."
[[ $# -eq 0 ]] || { sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'; exit 1; }

# Images in use: the manifests here, and what runs on meloes now (pods and Deployments)
in_use="$(mktemp)"
plan="$(mktemp)"
trap 'rm -f "$in_use" "$plan"' EXIT
python3 - "$MANIFESTS" "$REGISTRY" >"$in_use" <<'PY' || fail "Could not read the manifests."
import pathlib, re, sys
manifests, registry = pathlib.Path(sys.argv[1]), sys.argv[2]
for k in sorted(manifests.glob("*/kustomization.yaml")):
    text = k.read_text()
    for name, tag in re.findall(r"-\s*name:\s*(\S+)\s*\n\s*newTag:\s*\"?([^\"\s]+)\"?", text):
        if name.startswith(registry + "/"):
            print(name[len(registry) + 1:] + ":" + tag)
PY
ssh -o BatchMode=yes "$MELOES" oc -n catacumbas69-apps get pods,deployments -o json \
  | python3 -c '
import json, sys
registry = sys.argv[1]
for item in json.load(sys.stdin)["items"]:
    spec = item["spec"]
    spec = spec.get("template", {}).get("spec", spec)
    for c in spec.get("containers", []) + spec.get("initContainers", []):
        image = c["image"]
        if image.startswith(registry + "/"):
            print(image[len(registry) + 1:].split("@")[0])' "$REGISTRY" >>"$in_use" \
  || fail "Could not read what runs on $MELOES (ssh $MELOES oc get pods,deployments)."

# The plan: per image, every tag with its digest and build date; what is kept and what goes
python3 - "http://$REGISTRY" "$KEEP" "$in_use" >"$plan" <<'PY' || fail "Could not read the registry at $REGISTRY."
import json, sys, urllib.error, urllib.request

base, keep, in_use_file = sys.argv[1], int(sys.argv[2]), sys.argv[3]
in_use = {line.strip() for line in open(in_use_file) if line.strip()}
ACCEPT = ", ".join([
    "application/vnd.oci.image.index.v1+json", "application/vnd.oci.image.manifest.v1+json",
    "application/vnd.docker.distribution.manifest.list.v2+json",
    "application/vnd.docker.distribution.manifest.v2+json"])

def get(path, accept=None):
    req = urllib.request.Request(base + path, headers={"Accept": accept} if accept else {})
    with urllib.request.urlopen(req, timeout=30) as r:
        return r.headers, json.load(r)

for repo in get("/v2/_catalog?n=1000")[1].get("repositories") or []:
    tags = get(f"/v2/{repo}/tags/list")[1].get("tags") or []
    images = {}   # digest -> {"tags": [...], "created": str}
    dangling = []
    for tag in tags:
        try:
            headers, manifest = get(f"/v2/{repo}/manifests/{tag}", ACCEPT)
        except urllib.error.HTTPError as e:
            if e.code == 404:
                dangling.append(tag)   # a tag whose image is already gone
                continue
            raise
        digest = headers["Docker-Content-Digest"]
        created = "9999"   # unknown (an index): counts as newest, so it is kept
        config = manifest.get("config", {}).get("digest")
        if config:
            created = get(f"/v2/{repo}/blobs/{config}")[1].get("created", created)
        images.setdefault(digest, {"tags": [], "created": created})["tags"].append(tag)
    newest = sorted(((i["created"], t) for i in images.values() for t in i["tags"]), reverse=True)
    kept_tags = {t for _, t in newest[:keep]} | {t for t in tags if f"{repo}:{t}" in in_use}
    for digest, image in sorted(images.items(), key=lambda kv: kv[1]["created"], reverse=True):
        used = any(f"{repo}:{t}" in in_use for t in image["tags"])
        action = "keep" if kept_tags & set(image["tags"]) else "delete"
        print("\t".join([repo, action, digest, image["created"][:19].replace("T", " "),
                         ",".join(sorted(image["tags"])), "in use" if used else ""]))
    for tag in dangling:
        print("\t".join([repo, "dangling", "-", "-", tag, ""]))
PY

echo "Registry $REGISTRY: newest $KEEP tags per image, plus those in use"
current=""
while IFS=$'\t' read -r repo action digest created tags used; do
  if [[ "$repo" != "$current" ]]; then echo "$repo"; current="$repo"; fi
  case "$action" in
    keep) printf '    keep    %s  %s %s\n' "$created" "$tags" "${used:+($used)}" ;;
    delete) printf '    DELETE  %s  %s\n' "$created" "$tags" ;;
    dangling) printf '    (tag %s points to an image already gone: left as it is)\n' "$tags" ;;
  esac
done <"$plan"
deletes=$(awk -F'\t' '$2 == "delete"' "$plan" | wc -l | tr -d ' ')
if [[ "$deletes" -eq 0 ]]; then
  echo
  echo "Nothing to delete."
  exit 0
fi

echo
read -r -p "Delete the $deletes image(s) marked DELETE and garbage-collect the registry? Type yes: " answer </dev/tty
[[ "$answer" == yes ]] || fail "Not confirmed."

echo "1. Images"
awk -F'\t' '$2 == "delete" { print $1 "\t" $3 "\t" $5 }' "$plan" | while IFS=$'\t' read -r repo digest tags; do
  if curl -fsS -X DELETE "http://$REGISTRY/v2/$repo/manifests/$digest" >/dev/null 2>&1; then
    echo "    $repo: $tags deleted"
  else
    echo "    $repo: $tags not deleted (already gone?)"
  fi
done

echo "2. Garbage collection on $MELOES"
registry_du() {
  ssh -o BatchMode=yes "$MELOES" oc -n registry exec deploy/registry -- du -sh /var/lib/registry | cut -f1
}
before="$(registry_du)"
ssh -o BatchMode=yes "$MELOES" oc -n registry exec deploy/registry -- \
  registry garbage-collect /etc/docker/registry/config.yml 2>&1 | grep -E 'blobs marked' | sed 's/^/    /' \
  || fail "The garbage collection failed." "The images above are deleted; run the script again to collect."
echo "3. Registry restarted (empties its cache of layers: a later push could fail with 'blob unknown')"
ssh -o BatchMode=yes "$MELOES" oc -n registry rollout restart deploy/registry >/dev/null
ssh -o BatchMode=yes "$MELOES" oc -n registry rollout status deploy/registry --timeout=120s >/dev/null \
  || fail "The registry did not come back within 2 minutes." "Look at: ssh $MELOES oc -n registry get pods"
echo
echo "Done: $before → $(registry_du)."
