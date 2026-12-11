#!/bin/bash
# Step 2 of the backup (orch.md decision 170): every database of the ReplicaSet catacumbas69, as MongoDB's own
# mongodump archive, read from a secondary so the apps do not notice. The user catacumbas69-backup has the role
# backup and nothing else (microshift/apps/mongodb/mongodb-cluster.yaml). Restore: README.md.
# The mongo image has no jq, so the result is written by finish.sh from /work/mongodb.result.
set -uo pipefail
ID="$(cat /work/id)"
DIR="/backups/runs/$ID"
URI="mongodb://catacumbas69-backup:${MONGO_PASSWORD}@catacumbas69-svc.mongodb.svc.cluster.local:27017/?replicaSet=catacumbas69&authSource=admin&readPreference=secondaryPreferred"
if mongodump --uri="$URI" --gzip --archive="$DIR/mongodb.archive.gz" --quiet 2>/work/mongodb.log; then
  echo "ok" >/work/mongodb.result
  echo "[mongodb] ok"
else
  # The last line says why; the password is never in mongodump's messages
  echo "failed $(tail -n 1 /work/mongodb.log)" >/work/mongodb.result
  echo "[mongodb] failed: $(tail -n 1 /work/mongodb.log)"
fi
unset URI MONGO_PASSWORD
