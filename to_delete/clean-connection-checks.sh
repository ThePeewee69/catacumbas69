#!/usr/bin/env bash
# One-off (orch.md decision 227): the connection checks the apps repeated hundreds of times at each full hour, out of
# the audit. Of each replica's checks in an hour it keeps the first; those a person asked for all stay. Runs on the Mac.
#
#   bash to_delete/clean-connection-checks.sh            counts them, changes nothing
#   bash to_delete/clean-connection-checks.sh --delete   counts them, asks, and deletes them: it cannot be undone
#
# The password never leaves meloes: it goes from the Secret into MongoDB's pod on standard input.
set -euo pipefail
MELOES="${MELOES:-meloes}"

run() {  # $1: true to delete
  ssh -o BatchMode=yes "$MELOES" 'bash -s' <<REMOTE
set -euo pipefail
uri="\$(oc -n mongodb get secret catacumbas69-apps-connection -o jsonpath='{.data.connectionString\.standard}' | base64 -d)"
{ printf 'const uri = "%s"; const remove = $1;\n' "\$uri"; cat <<'JS'
const events = connect(uri).getSiblingDB("catacumbas69").getCollection("cataudit_events");
const total = events.estimatedDocumentCount();
const groups = events.aggregate([
  { \$match: { entity: "connection", action: "checked", \$expr: { \$eq: ["\$actor", "\$app"] } } },
  { \$group: {
      _id: { app: "\$app", subject: "\$subject", hour: { \$dateTrunc: { date: "\$time", unit: "hour" } } },
      n: { \$sum: 1 }, first: { \$min: { time: "\$time", id: "\$_id" } } } },
  { \$match: { n: { \$gt: 1 } } },
  { \$sort: { "_id.hour": 1 } }
], { allowDiskUse: true }).toArray();
const byApp = {};
let extra = 0;
for (const g of groups) { byApp[g._id.app] = (byApp[g._id.app] || 0) + g.n - 1; extra += g.n - 1; }
print("In the audit: " + total + " events");
for (const app of Object.keys(byApp).sort()) { print("  " + app.padEnd(12) + byApp[app] + " repeated checks"); }
print("Repeated checks in all: " + extra);
if (remove) {
  let gone = 0, day = "";
  for (const g of groups) {
    const next = new Date(g._id.hour.getTime() + 3600000);
    gone += events.deleteMany({ entity: "connection", action: "checked", time: { \$gte: g._id.hour, \$lt: next },
      app: g._id.app, subject: g._id.subject, actor: g._id.app, _id: { \$ne: g.first.id } }).deletedCount;
    const today = g._id.hour.toISOString().slice(0, 10);
    if (today !== day) { day = today; print("  " + day + ": " + gone + " deleted so far"); }
  }
  print("Deleted: " + gone + ". Left in the audit: " + events.estimatedDocumentCount());
}
JS
} | oc -n mongodb exec -i catacumbas69-0 -c mongod -- sh -c 'umask 077; export HOME=/tmp; f=/tmp/clean-checks.js; cat > \$f; mongosh --nodb --quiet \$f; s=\$?; rm -f \$f; exit \$s'
REMOTE
}

case "${1:-}" in
  '') run false; echo "Nothing deleted." ;;
  --delete)
    run false
    read -r -p "Delete the repeated checks for good? Type DELETE: " answer
    [[ "$answer" == DELETE ]] || { echo "Nothing deleted."; exit 1; }
    run true ;;
  *) sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//'; exit 1 ;;
esac
