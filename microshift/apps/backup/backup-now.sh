#!/usr/bin/env bash
# A backup of meloes now (orch.md decision 170), as the one at 04:00: a Job made from the CronJob, saying who asked.
# Runs on meloes, with oc pointed at MicroShift. From the Mac:
#   ssh meloes bash -s < microshift/apps/backup/backup-now.sh
# It follows the steps' output until the end and exits as the backup did (0 completed, 1 failed). Catapulsar's
# Backups view shows it and records it for the audit (backup.completed or backup.failed).
set -euo pipefail

NAMESPACE=backup
JOB="meloes-backup-manual-$(date -u +%Y%m%d%H%M%S)"
WHO="script:${USER:-$(id -un)}@$(hostname -s)"

if [[ -n "$(oc -n "$NAMESPACE" get jobs -l app.kubernetes.io/name=meloes-backup \
      -o jsonpath='{range .items[?(@.status.active)]}{.metadata.name}{"\n"}{end}')" ]]; then
  echo "A backup is running now; try again when it ends (oc -n $NAMESPACE get jobs)." >&2
  exit 1
fi
# Made locally, annotated with who asked, then created: the first step reads the annotation, so it must be there
oc -n "$NAMESPACE" create job "$JOB" --from=cronjob/meloes-backup --dry-run=client -o json \
  | oc annotate --local -f - "catacumbas69.com/requested-by=$WHO" -o json \
  | oc -n "$NAMESPACE" create -f - >/dev/null
echo "Job $JOB created; its steps:"
until pod="$(oc -n "$NAMESPACE" get pod -l job-name="$JOB" -o jsonpath='{.items[0].metadata.name}' 2>/dev/null)" \
    && [[ -n "$pod" ]]; do
  sleep 2
done
for step in start mongodb cluster host finish; do
  # A step's log exists once it starts; stop waiting if the pod already ended
  until oc -n "$NAMESPACE" logs "$pod" -c "$step" >/dev/null 2>&1; do
    phase="$(oc -n "$NAMESPACE" get pod "$pod" -o jsonpath='{.status.phase}' 2>/dev/null)"
    [[ "$phase" == Failed || "$phase" == Succeeded ]] && break
    sleep 2
  done
  oc -n "$NAMESPACE" logs -f "$pod" -c "$step" 2>/dev/null || true
done
if oc -n "$NAMESPACE" wait --for=condition=complete "job/$JOB" --timeout=60s >/dev/null 2>&1; then
  echo "Backup completed."
else
  echo "Backup failed: see the steps above, or Catapulsar → Backups." >&2
  exit 1
fi
