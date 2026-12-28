#!/usr/bin/env bash
# The email of our alerts (orch.md decision 226). Runs on the Mac; every oc command goes to meloes over ssh (key-based:
# `ssh meloes oc whoami` must work without a password). It asks for the iCloud address and for an app-specific password,
# which is not shown, sends a test email with them and only then keeps them, on meloes; neither goes into git.
#
#   bash microshift/apps/monitoring/alertmanager-secret.sh
#
# Writes monitoring/alertmanager-email from alertmanager.yaml.tmpl; Alertmanager reads it again within two minutes. The
# password: account.apple.com → Sign-In and Security → App-Specific Passwords.
set -euo pipefail

MELOES="${MELOES:-meloes}"
TEMPLATE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/alertmanager.yaml.tmpl"

on_meloes() { ssh -o BatchMode=yes "$MELOES" "$@"; }

fail() {  # a refusal that cannot go unnoticed: red on a terminal, and NOTHING CHANGED on a line of its own
  local red='' reset=''
  if [[ -t 2 ]]; then red=$'\e[1;31m'; reset=$'\e[0m'; fi
  printf '\n%s✘ %s%s\n%s✘ NOTHING CHANGED%s\n\n' "$red" "$1" "$reset" "$red" "$reset" >&2
  exit 1
}

[[ $# -eq 0 ]] || { sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//'; exit 1; }
on_meloes 'oc whoami' >/dev/null || fail "ssh $MELOES 'oc whoami' failed: is the ssh key set up?"

read -r -p "iCloud address: " email
[[ "$email" =~ ^[A-Za-z0-9._+-]+@[A-Za-z0-9.-]+$ ]] || fail "That is not an email address."
read -r -s -p "App-specific password (nothing is shown): " password
echo
[[ "$password" =~ ^[A-Za-z0-9-]{16,}$ ]] || fail "That is not an app-specific password (they are like abcd-efgh-ijkl-mnop)."

# The address and the password reach curl in a file only this shell sees, not on the command line
printf 'From: %s\r\nTo: %s\r\nSubject: catacumbas69: alerts by email\r\n\r\nThe alerts of meloes will come from here.\r\n' \
  "$email" "$email" \
  | curl -sS --ssl-reqd --url smtp://smtp.mail.me.com:587 -T - \
      -K <(printf 'user = "%s:%s"\nmail-from = "%s"\nmail-rcpt = "%s"\n' "$email" "$password" "$email" "$email") \
  || fail "iCloud did not take the test email: is the password an app-specific one, of this address?"
echo "Test email sent to $email."

config="$(cat "$TEMPLATE")"
config="${config//@EMAIL@/$email}"
config="${config//@PASSWORD@/$password}"
{ printf 'apiVersion: v1\nkind: Secret\nmetadata:\n  name: alertmanager-email\n  namespace: monitoring\n'
  printf 'type: Opaque\nstringData:\n  alertmanager.yaml: |\n'
  sed 's/^/    /' <<<"$config"
} | on_meloes 'oc apply -f -' >/dev/null
unset password config
echo "Secret monitoring/alertmanager-email written."
