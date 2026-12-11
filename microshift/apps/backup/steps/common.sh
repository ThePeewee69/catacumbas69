#!/bin/bash
# What every step of the backup shares (orch.md decision 170). Sourced, never run.
#   /work      the pod's emptyDir: the run's id and each step's result, from one step to the next
#   /backups   192.168.86.50:/volume1/Backups/meloes (backup-storage.yaml): runs/<id>/ and catasonarr/
set -uo pipefail

RUNS=/backups/runs
ID="$(cat /work/id 2>/dev/null || true)"
DIR="$RUNS/$ID"

# Bytes of a file or folder (busybox's du counts in KiB)
sizeOf() {
  echo $(( $(du -sk "$1" 2>/dev/null | cut -f1 || echo 0) * 1024 ))
}

# Appends one result to /work/steps.ndjson: name, ok or failed, the file it wrote, its size and a message.
# Never stops the job: every step runs, and finish.sh says at the end whether one failed.
result() {
  local name="$1" status="$2" file="${3:-}" message="${4:-}" bytes=0
  if [[ -n "$file" && -e "$DIR/$file" ]]; then
    bytes="$(sizeOf "$DIR/$file")"
  fi
  jq -cn --arg name "$name" --arg status "$status" --arg file "$file" --arg message "$message" \
    --argjson bytes "${bytes:-0}" '{name: $name, status: $status, file: $file, bytes: $bytes, message: $message}' \
    >>/work/steps.ndjson
  echo "[$name] $status${message:+: $message}"
}
