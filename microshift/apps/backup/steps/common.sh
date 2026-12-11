#!/bin/bash
# What every step of the backup shares (orch.md decision 170). Sourced, never run; also by mongodb.sh, whose image
# has bash and coreutils but no jq: what it uses here needs neither jq nor busybox.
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

# Appends one result to /work/steps.ndjson: name, ok or failed, the file it wrote, its size and a message; the size
# may be given (5th) for what is written elsewhere, as Catasonarr's own backup.
# Never stops the job: every step runs, and finish.sh says at the end whether one failed.
result() {
  local name="$1" status="$2" file="${3:-}" message="${4:-}" bytes="${5:-0}"
  if [[ -n "$file" && -e "$DIR/$file" ]]; then
    bytes="$(sizeOf "$DIR/$file")"
  fi
  jq -cn --arg name "$name" --arg status "$status" --arg file "$file" --arg message "$message" \
    --argjson bytes "${bytes:-0}" '{name: $name, status: $status, file: $file, bytes: $bytes, message: $message}' \
    >>/work/steps.ndjson
  echo "[$name] $status${message:+: $message}"
}

# ── What the backup is doing now (decision 172) ──
# Every part of a run, in its order, with what Catapulsar shows for it. The names are those of the results (result()),
# so Catapulsar weighs each part by its size in the last completed run; start and finish write next to nothing.
PLAN=(
  "start|Preparing the run"
  "mongodb|MongoDB: every database (mongodump)"
  "secrets|The Secrets of every namespace"
  "pvc:media/seerr-config|Seerr's settings (volume)"
  "pvc:media/recyclarr-state|Recyclarr's state (volume)"
  "pvc:pulsar/pulsar-manager-data-pvc|Pulsar Manager's data (volume)"
  "catasonarr|Catasonarr's own backup"
  "host|meloes' configuration files"
  "finish|run.json and the retention"
)
PROGRESS_PID=""
PROGRESS_ITEM=""
PROGRESS_FILE=""
PROGRESS_SINCE=""

# Writes progress.json in the run's folder: the part running now, the file it writes and its size so far, when it
# began, and the results of the parts already done (/work/steps.ndjson). Written aside and moved, so Catapulsar never
# reads half of it.
progressWrite() {
  local bytes=0 plan="" p done=""
  [[ -n "$ID" && -d "$DIR" ]] || return 0
  if [[ -n "$PROGRESS_FILE" && -e "$DIR/$PROGRESS_FILE" ]]; then
    bytes="$(sizeOf "$DIR/$PROGRESS_FILE")"
  fi
  for p in "${PLAN[@]}"; do
    plan+="${plan:+,}{\"name\":\"${p%%|*}\",\"label\":\"${p#*|}\"}"
  done
  [[ -s /work/steps.ndjson ]] && done="$(paste -sd, /work/steps.ndjson)"
  printf '{"item":"%s","file":"%s","bytes":%s,"since":"%s","updated":"%s","plan":[%s],"done":[%s]}\n' \
    "$PROGRESS_ITEM" "$PROGRESS_FILE" "${bytes:-0}" "$PROGRESS_SINCE" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$plan" \
    "$done" >"$DIR/.progress.json" && mv -f "$DIR/.progress.json" "$DIR/progress.json"
}

# Says that a part of the run begins: progress <name from PLAN> [the file it writes, in the run's folder]. Its size is
# written again every 2 s until the next part, or until the step ends.
progress() {
  progressStop
  PROGRESS_ITEM="$1"
  PROGRESS_FILE="${2:-}"
  PROGRESS_SINCE="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  progressWrite
  (while sleep 2; do progressWrite; done) &
  PROGRESS_PID=$!
}

# Stops writing the size: before the next part, and when the step ends (trap).
progressStop() {
  if [[ -n "$PROGRESS_PID" ]]; then
    kill "$PROGRESS_PID" 2>/dev/null
    wait "$PROGRESS_PID" 2>/dev/null
    PROGRESS_PID=""
  fi
}
trap progressStop EXIT
