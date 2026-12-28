#!/usr/bin/env bash
# Builds an app's image for MicroShift (linux/amd64) with Podman, pushes it to the registry on meloes and writes
# its tag into the app's manifest (orch.md OPS-1..3, decisions 81–86). Then commit, push and Sync in ArgoCD.
#
#   apps/build/push.sh cataudit      one app
#   apps/build/push.sh all           every app, in start order
#
# The tag is <version>-<short sha> (OPS-2), so it always points at committed code: with uncommitted changes
# under apps/ the script stops; FORCE=1 builds anyway with the tag <version>-<sha>-dirty-<date-time>.
# After each push it tidies the Mac (decision 234): the app's 2 newest images stay, the older ones are in the registry.
# Environment: REGISTRY (default registry.catacumbas69.com), FORCE=1.
set -euo pipefail

APPS=(cataponte cataudit catasonarr catapulsar)
REGISTRY="${REGISTRY:-registry.catacumbas69.com}"
APPS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_DIR="$(git -C "$APPS_DIR" rev-parse --show-toplevel)"
MANIFESTS="$REPO_DIR/microshift/apps/catacumbas69-apps"

KEEP=2            # images of each app that stay on the Mac, the one just pushed among them
DISK_WARNING=85   # % of Podman's disk in use from which the script says so: near 95 % builds and tests fail

usage() {
  echo "Usage: $0 <app|all>   apps: ${APPS[*]}" >&2
  exit 2
}

[[ $# -eq 1 ]] || usage
if [[ "$1" == "all" ]]; then
  targets=("${APPS[@]}")
elif [[ " ${APPS[*]} " == *" $1 "* ]]; then
  targets=("$1")
else
  usage
fi

command -v podman >/dev/null || { echo "podman is not installed (see microshift/apps/catacumbas69-apps/README.md)" >&2; exit 1; }
command -v xmllint >/dev/null || { echo "xmllint is missing (it comes with macOS)" >&2; exit 1; }

sha="$(git -C "$REPO_DIR" rev-parse --short HEAD)"
suffix=""
if [[ -n "$(git -C "$REPO_DIR" status --porcelain -- apps)" ]]; then
  if [[ "${FORCE:-}" != "1" ]]; then
    echo "Uncommitted changes under apps/: commit them first, or run with FORCE=1 for a -dirty image." >&2
    exit 1
  fi
  suffix="-dirty-$(date +%Y%m%d%H%M%S)"
fi

# How full Podman's disk is: in % of the machine's, or empty when Podman does not say
disk_used() {
  podman info --format '{{.Store.GraphRootUsed}} {{.Store.GraphRootAllocated}}' 2>/dev/null \
    | awk '$2 > 0 { printf "%d", $1 * 100 / $2 }' || true
}

# Takes the app's older images off the Mac, and what builds left without a name more than two days ago. Never the
# image just pushed, whatever its date: one built whole from the cache is as old as the cache. A failure here says so
# and no more: the push is done.
tidy() {
  local app="$1" pushed="$2" old removed=0
  old="$(podman images --filter "reference=$REGISTRY/$app" --format '{{.CreatedAt}}|{{.Repository}}:{{.Tag}}' \
    | sort -r | cut -d'|' -f2 | grep "^$REGISTRY/$app:" \
    | grep -vxF -e "$pushed" -e "$REGISTRY/$app:<none>" | tail -n "+$KEEP")" || true
  if [[ -n "$old" ]]; then
    while IFS= read -r image_ref; do
      if podman rmi "$image_ref" </dev/null >/dev/null; then
        removed=$((removed + 1))
      else
        echo "   Not removed from the Mac: $image_ref" >&2
      fi
    done <<<"$old"
    echo "   Removed from the Mac: $removed older image(s) of $app"
  fi
  podman image prune -f --filter until=48h >/dev/null || echo "   What old builds left was not removed" >&2
}

used="$(disk_used)"
if [[ -n "$used" && "$used" -ge "$DISK_WARNING" ]]; then
  echo "⚠ Podman's disk is ${used}% full: this build may fail. To free it: podman image prune -a" >&2
fi

for app in "${targets[@]}"; do
  version="$(xmllint --xpath "/*[local-name()='project']/*[local-name()='version']/text()" "$APPS_DIR/$app/pom.xml")"
  tag="${version}-${sha}${suffix}"
  image="$REGISTRY/$app:$tag"
  manifest="$MANIFESTS/$app/kustomization.yaml"
  [[ -f "$manifest" ]] || { echo "No manifest at $manifest" >&2; exit 1; }

  echo "── $app → $image"
  podman build --platform linux/amd64 -f "$APPS_DIR/$app/Dockerfile" -t "$image" "$APPS_DIR"
  # The registry is plain HTTP through its Route, inside the home network (decision 82)
  podman push --tls-verify=false "$image"
  # The manifest has one image; its newTag becomes the tag just pushed
  TAG="$tag" perl -pi -e 's/^(\s*newTag:).*/$1 "$ENV{TAG}"/' "$manifest"
  echo "   $manifest → newTag: \"$tag\""
  tidy "$app" "$image"
done

echo
echo "Done. Next: git add microshift/apps/catacumbas69-apps && git commit && git push, then Sync in ArgoCD."
