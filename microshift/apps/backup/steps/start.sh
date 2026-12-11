#!/bin/bash
# Step 1 of the backup (orch.md decision 170): the run's folder, named by its start in UTC so the names sort by
# time (2026-12-11T04-00-03Z), and a run.json that says it is running, with who asked for it.
source /steps/common.sh

ID="$(date -u +%Y-%m-%dT%H-%M-%SZ)"
echo "$ID" >/work/id
DIR="$RUNS/$ID"
mkdir -p "$DIR"
: >/work/steps.ndjson

# Who asked: the schedule, or someone by hand. A Job made from the CronJob by hand (backup-now.sh, ArgoCD's Create
# Job, Catapulsar's Backup now) carries cronjob.kubernetes.io/instantiate=manual; Catapulsar and backup-now.sh also
# say who, in catacumbas69.com/requested-by.
job="$(kubectl -n "$NAMESPACE" get job "$JOB_NAME" -o json 2>/dev/null || echo '{}')"
trigger="$(jq -r 'if .metadata.annotations["cronjob.kubernetes.io/instantiate"] == "manual" then "manual"
                  else "schedule" end' <<<"$job")"
by="$(jq -r '.metadata.annotations["catacumbas69.com/requested-by"] // empty' <<<"$job")"
if [[ -z "$by" ]]; then
  if [[ "$trigger" == manual ]]; then by=argocd; else by=schedule; fi
fi
jq -n --arg id "$ID" --arg job "$JOB_NAME" --arg trigger "$trigger" --arg by "$by" \
  --arg started "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
  '{id: $id, job: $job, trigger: $trigger, requestedBy: $by, started: $started, status: "running", steps: []}' \
  >"$DIR/run.json"
jq -n --arg trigger "$trigger" --arg by "$by" '{trigger: $trigger, requestedBy: $by}' >/work/trigger.json
progress start
echo "Backup $ID started ($trigger, by $by)"
