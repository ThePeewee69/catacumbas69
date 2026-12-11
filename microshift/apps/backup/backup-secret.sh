#!/usr/bin/env bash
# The password of MongoDB's user catacumbas69-backup (orch.md decision 170), which the backup's mongodump uses.
# Generated here and never shown, as grafana-audit-secret.sh. Runs on meloes, with oc pointed at MicroShift.
# From the Mac: ssh meloes bash -s < microshift/apps/backup/backup-secret.sh
#
#   bash microshift/apps/backup/backup-secret.sh          once, BEFORE the push that adds the user to mongodb-cluster
#                                                         (it syncs by itself): creates mongodb/backup-mongodb-password
#                                                         (random) and copies it to backup/backup-mongodb
#   bash microshift/apps/backup/backup-secret.sh copy     copies it again, e.g. after the one in mongodb changed
set -euo pipefail

MDB_NAMESPACE=mongodb
BACKUP_NAMESPACE=backup
PASSWORD_SECRET=backup-mongodb-password
BACKUP_SECRET=backup-mongodb

copy() {
  local encoded password
  encoded="$(oc -n "$MDB_NAMESPACE" get secret "$PASSWORD_SECRET" -o jsonpath='{.data.password}')"
  password="$(printf '%s' "$encoded" | base64 --decode)"
  unset encoded
  if [[ -z "$password" ]]; then
    echo "Secret $MDB_NAMESPACE/$PASSWORD_SECRET has no password; nothing copied." >&2
    exit 1
  fi
  oc create namespace "$BACKUP_NAMESPACE" --dry-run=client -o yaml | oc apply -f - >/dev/null
  printf '%s' "$password" | oc -n "$BACKUP_NAMESPACE" create secret generic "$BACKUP_SECRET" \
    --from-file=password=/dev/stdin --dry-run=client -o yaml | oc apply -f - >/dev/null
  unset password
  echo "Secret $BACKUP_NAMESPACE/$BACKUP_SECRET is up to date (key password)."
}

case "${1:-create}" in
  create)
    if oc -n "$MDB_NAMESPACE" get secret "$PASSWORD_SECRET" >/dev/null 2>&1; then
      echo "Secret $MDB_NAMESPACE/$PASSWORD_SECRET already exists; not changed."
    else
      # Letters and digits only, so no escaping is ever needed (in mongodump's URI neither)
      password="$(head -c 512 /dev/urandom | LC_ALL=C tr -dc 'A-Za-z0-9')"
      password="${password:0:32}"
      if [[ ${#password} -lt 32 ]]; then
        echo "Could not generate a password; nothing changed." >&2
        exit 1
      fi
      printf '%s' "$password" | oc -n "$MDB_NAMESPACE" create secret generic "$PASSWORD_SECRET" \
        --from-file=password=/dev/stdin >/dev/null
      unset password
      echo "Created Secret $MDB_NAMESPACE/$PASSWORD_SECRET."
    fi
    copy
    echo "Now push: mongodb-cluster adds the user catacumbas69-backup by itself; then Sync backup in ArgoCD."
    ;;
  copy)
    copy
    ;;
  *)
    echo "Usage: $0 [create|copy]" >&2
    exit 2
    ;;
esac
