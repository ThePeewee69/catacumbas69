#!/usr/bin/env bash
# The password of MongoDB's user grafana-audit (orch.md decision 159), which Grafana's Audit data source uses to read
# Cataudit's collection. Generated here and never shown. Runs on meloes, with oc pointed at MicroShift.
# From the Mac, before the script is on meloes: ssh meloes bash -s < microshift/apps/monitoring/grafana-audit-secret.sh
#
#   bash microshift/apps/monitoring/grafana-audit-secret.sh          once, BEFORE the push that adds the user to
#                                                                    mongodb-cluster (it syncs by itself): creates
#                                                                    Secret mongodb/grafana-audit-password (random) and
#                                                                    copies it to monitoring/grafana-audit-mongodb
#   bash microshift/apps/monitoring/grafana-audit-secret.sh copy     copies it again to Grafana (key password), e.g.
#                                                                    after the Secret in mongodb was changed
#
# The operator reads mongodb/grafana-audit-password to create the user; Grafana reads monitoring/grafana-audit-mongodb
# (env GRAFANA_AUDIT_MONGO_PASSWORD, kube-prometheus-stack-values.yaml). After a copy, restart Grafana so it reads it.
set -euo pipefail

MDB_NAMESPACE=mongodb
GRAFANA_NAMESPACE=monitoring
PASSWORD_SECRET=grafana-audit-password
GRAFANA_SECRET=grafana-audit-mongodb

copy() {
  local encoded password
  encoded="$(oc -n "$MDB_NAMESPACE" get secret "$PASSWORD_SECRET" -o jsonpath='{.data.password}')"
  password="$(printf '%s' "$encoded" | base64 --decode)"
  unset encoded
  if [[ -z "$password" ]]; then
    echo "Secret $MDB_NAMESPACE/$PASSWORD_SECRET has no password; nothing copied." >&2
    exit 1
  fi
  oc create namespace "$GRAFANA_NAMESPACE" --dry-run=client -o yaml | oc apply -f - >/dev/null
  printf '%s' "$password" | oc -n "$GRAFANA_NAMESPACE" create secret generic "$GRAFANA_SECRET" \
    --from-file=password=/dev/stdin --dry-run=client -o yaml | oc apply -f - >/dev/null
  unset password
  echo "Secret $GRAFANA_NAMESPACE/$GRAFANA_SECRET is up to date (key password)."
}

case "${1:-create}" in
  create)
    if oc -n "$MDB_NAMESPACE" get secret "$PASSWORD_SECRET" >/dev/null 2>&1; then
      echo "Secret $MDB_NAMESPACE/$PASSWORD_SECRET already exists; not changed."
    else
      # Letters and digits only, so no escaping is ever needed. tr reads a fixed amount of random bytes, so no
      # command of the pipeline is cut short (with pipefail, a SIGPIPE would stop the script without a word).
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
    echo "Now push: mongodb-cluster adds the user grafana-audit by itself; then Sync monitoring (plugin, data source)."
    ;;
  copy)
    copy
    echo "Restart Grafana to read it: oc -n $GRAFANA_NAMESPACE rollout restart deploy/prometheus-grafana"
    ;;
  *)
    echo "Usage: $0 [create|copy]" >&2
    exit 2
    ;;
esac
