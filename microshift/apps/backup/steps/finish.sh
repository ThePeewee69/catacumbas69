#!/bin/bash
# Last step of the backup (orch.md decision 170): run.json with every step's result, then the retention, then the
# job's exit: 1 when a step failed, so the Job fails and Catapulsar's alert BackupFailed fires.
#
# Retention (Hugo): the newest 20 runs, and the first completed run of each of the last 6 months. Catapulsar sees a
# run go and records it (backup.pruned). Catasonarr keeps its own folder the same way (decision 171).
source /steps/common.sh
progress finish

# The MongoDB step's result (its image has no jq)
if [[ -f /work/mongodb.result ]]; then
  read -r status message </work/mongodb.result
  result mongodb "$status" mongodb.archive.gz "${message:-}"
else
  result mongodb failed "" "the step did not run"
fi

failed="$(jq -s '[.[] | select(.status != "ok")] | length' /work/steps.ndjson)"
status=completed
[[ "$failed" -gt 0 ]] && status=failed
jq --slurpfile steps <(jq -s . /work/steps.ndjson) --arg status "$status" \
   --arg ended "$(date -u +%Y-%m-%dT%H:%M:%SZ)" --argjson bytes "$(sizeOf "$DIR")" \
   '.status = $status | .ended = $ended | .bytes = $bytes | .steps = $steps[0]' "$DIR/run.json" >/work/run.json
cp /work/run.json "$DIR/run.json"
echo "Backup $ID $status ($failed step(s) failed), $(du -sh "$DIR" | cut -f1)"

# ── Retention ──
mapfile -t runs < <(for d in "$RUNS"/*/; do [[ -d "$d" ]] && basename "$d"; done | sort -r)
declare -A keep=()
for r in "${runs[@]:0:20}"; do keep["$r"]=1; done
months=()
for r in "${runs[@]}"; do
  m="${r:0:7}"
  [[ " ${months[*]} " == *" $m "* ]] || months+=("$m")
done
for m in "${months[@]:0:6}"; do
  first="$(for r in "${runs[@]}"; do
             [[ "${r:0:7}" == "$m" ]] && jq -e '.status == "completed"' "$RUNS/$r/run.json" >/dev/null 2>&1 && echo "$r"
           done | sort | head -n 1)"
  [[ -n "$first" ]] && keep["$first"]=1
done
for r in "${runs[@]}"; do
  if [[ -z "${keep[$r]:-}" ]]; then
    rm -rf "${RUNS:?}/$r" && echo "Retention: $r removed"
  fi
done

# What it was doing is over: run.json says how it ended (decision 172)
progressStop
rm -f "$DIR/progress.json" "$DIR/.progress.json"

[[ "$status" == completed ]]
