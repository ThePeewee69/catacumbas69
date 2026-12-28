#!/usr/bin/env bash
# Renovate's GitHub token on meloes (orch.md decision 222). Runs on the Mac; every oc command goes to meloes over ssh
# (key-based: `ssh meloes oc whoami` must work without a password). It asks for the token without showing it, checks
# that GitHub takes it for this repository, and keeps it only on meloes; it never goes on a command line.
#
#   bash microshift/apps/renovate/renovate-secret.sh
#
# Writes renovate/renovate-github (key RENOVATE_TOKEN). Run it again with a new token before the old one expires. How to
# make the token: microshift/apps/renovate/README.md.
set -euo pipefail

MELOES="${MELOES:-meloes}"
NS=renovate
REPOSITORY=ThePeewee69/catacumbas69

on_meloes() { ssh -o BatchMode=yes "$MELOES" "$@"; }

fail() {  # a refusal that cannot go unnoticed: red on a terminal, and NOTHING CHANGED on a line of its own
  local red='' reset=''
  if [[ -t 2 ]]; then red=$'\e[1;31m'; reset=$'\e[0m'; fi
  printf '\n%s✘ %s%s\n%s✘ NOTHING CHANGED%s\n\n' "$red" "$1" "$reset" "$red" "$reset" >&2
  exit 1
}

[[ $# -eq 0 ]] || { sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//'; exit 1; }
on_meloes 'oc whoami' >/dev/null || fail "ssh $MELOES 'oc whoami' failed: is the ssh key set up?"

read -r -s -p "GitHub token for Renovate (nothing is shown): " token
echo
[[ "$token" =~ ^github_pat_[A-Za-z0-9_]+$ ]] || fail "That is not a fine-grained token (they start with github_pat_)."

# The header goes to curl on its standard input, not on the command line
answer="$(printf 'header = "Authorization: Bearer %s"\n' "$token" \
  | curl -sS -K - -o /dev/null -D - -w 'status %{http_code}\n' "https://api.github.com/repos/$REPOSITORY/issues?per_page=1")" \
  || fail "GitHub did not answer."
status="$(sed -n 's/^status //p' <<<"$answer")"
[[ "$status" == 200 ]] || fail "GitHub refused the token for $REPOSITORY (HTTP $status): is the repository chosen in it?"
expires="$(tr -d '\r' <<<"$answer" | sed -n 's/^github-authentication-token-expiration: //p')"

on_meloes "oc create namespace $NS --dry-run=client -o yaml | oc apply -f -" >/dev/null
printf 'apiVersion: v1\nkind: Secret\nmetadata:\n  name: renovate-github\n  namespace: %s\ntype: Opaque\nstringData:\n  RENOVATE_TOKEN: %s\n' \
  "$NS" "$token" | on_meloes 'oc apply -f -' >/dev/null
unset token
echo "Secret $NS/renovate-github written. The next run uses it."
[[ -z "$expires" ]] || echo "The token expires on $expires: write it down."
