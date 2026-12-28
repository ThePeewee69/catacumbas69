#!/usr/bin/env python3
"""Puts back in the audit the events the apps gave up sending to Pulsar (orch.md decision 226).

An app that cannot send an event writes it whole in its log ("Message NOT sent to ...") and Loki keeps the logs for 30
days. This reads them there and sends each one to catacumbas69/cataudit/audit, Cataudit's topic, as the audit bridges
do: with its own id and time, so Cataudit stores it on the day it happened and ignores one it has already. It is safe
to run again. The apps' own topics are left alone, so the pages do not tell old changes as new.

Runs on the Mac; every oc command goes to meloes over ssh (`ssh meloes oc whoami` must work without a password).

  python3 microshift/apps/pulsar/replay-events.py 2026-12-24 2026-12-28          only counts them
  python3 microshift/apps/pulsar/replay-events.py 2026-12-24 2026-12-28 --send   sends them

  ... --without cataponte.bridge --without catasonarr.task.started               leaves those kinds out
  ... --only catasonarr                                                          takes only those

A kind is <app>, <app>.<entity> or <app>.<entity>.<action>, as the count lists them. The dates are days in UTC, both
included.
"""
import argparse
import collections
import datetime
import io
import json
import os
import re
import subprocess
import sys
import tarfile
import urllib.parse

MELOES = os.environ.get("MELOES", "meloes")
LOKI = "/api/v1/namespaces/observability/services/loki:3100/proxy/loki/api/v1/query_range?"
QUERY = '{namespace="catacumbas69-apps"} |= "Message NOT sent to"'
AUDIT = "persistent://catacumbas69/cataudit/audit"
GIVEN_UP = re.compile(r"Message NOT sent to persistent://catacumbas69/([a-z0-9-]+)/([a-z0-9-]+) after ")
VALUE = " value="
PAGE = 1000
BATCH = 900   # pulsar-client sends less than 1000 at a time


def meloes(command, data=None):
    """Runs a command on meloes and gives back what it wrote."""
    done = subprocess.run(["ssh", "-o", "BatchMode=yes", MELOES, command], input=data or b"", capture_output=True)
    if done.returncode != 0:
        sys.exit(f"✘ on {MELOES}: {done.stderr.decode(errors='replace').strip() or done.returncode}")
    return done.stdout


def lines(start, end):
    """The log lines between two instants (nanoseconds), oldest first; one may come twice, at the edge of a page."""
    while start < end:
        params = {"query": QUERY, "start": start, "end": end, "limit": PAGE, "direction": "forward"}
        answer = json.loads(meloes(f"oc get --raw '{LOKI}{urllib.parse.urlencode(params)}'"))
        found = sorted((int(time), line) for s in answer["data"]["result"] for time, line in s["values"])
        yield from (line for _, line in found)
        if len(found) < PAGE:
            return
        day = datetime.datetime.fromtimestamp(found[-1][0] / 10**9, datetime.timezone.utc)
        print(f"  reading: {day:%Y-%m-%d %H:%M}", end="\r", file=sys.stderr, flush=True)
        # From the last instant again, for the lines that share it; past it when the whole page did
        start = found[-1][0] if found[-1][0] > start else start + 1


def event(line):
    """(topic, the event as it was, its fields) of a log line; no fields when the message was not an event."""
    try:
        message = json.loads(line)["message"]
    except (ValueError, KeyError, TypeError):
        message = line
    topic = GIVEN_UP.search(message)
    if not topic:
        return None
    at = message.find(VALUE)
    while at >= 0:
        start = at + len(VALUE)
        try:
            fields, end = json.JSONDecoder().raw_decode(message, start)
        except ValueError:
            fields = None
        if isinstance(fields, dict) and fields.get("specversion") and fields.get("id"):
            return "/".join(topic.groups()), message[start:end], fields
        at = message.find(VALUE, start)
    return "/".join(topic.groups()), None, None


def kind(fields):
    """<app>.<entity>.<action> of an event, from its type com.catacumbas69.<app>.<entity>.<action>.v1."""
    return re.sub(r"^com\.catacumbas69\.|\.v\d+$", "", str(fields.get("type")))


def of(name, kinds):
    """Whether a kind is one of these, or under one of these."""
    return any(name == k or name.startswith(k + ".") for k in kinds)


def send(events):
    """Copies the events into Pulsar's pod, one file each, and sends them with its own client."""
    archive = io.BytesIO()
    with tarfile.open(fileobj=archive, mode="w") as tar:
        for number, body in enumerate(events):
            data = body.encode()
            info = tarfile.TarInfo(f"{number // BATCH:04d}/{number:07d}.json")
            info.size = len(data)
            tar.addfile(info, io.BytesIO(data))
    pod = "oc -n pulsar exec -i deploy/pulsar -c pulsar -- sh -c"
    folder = "/tmp/replay-events"
    meloes(f"{pod} 'rm -rf {folder} && mkdir {folder} && tar -xf - -C {folder}'", archive.getvalue())
    try:
        for number in range(0, len(events), BATCH):
            # Little memory: the client shares the broker's 3 GiB
            meloes(f"{pod} 'cd {folder}/{number // BATCH:04d} && set -- && "
                   f"for f in *.json; do set -- \"$@\" -f \"$f\"; done && "
                   f"PULSAR_MEM=\"-Xms32m -Xmx128m\" /pulsar/bin/pulsar-client produce \"$@\" {AUDIT}'")
            print(f"  {min(number + BATCH, len(events))} of {len(events)} sent")
    finally:
        meloes(f"{pod} 'rm -rf {folder}'")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("first", type=datetime.date.fromisoformat, help="first day, e.g. 2026-12-24")
    parser.add_argument("last", type=datetime.date.fromisoformat, help="last day, included")
    parser.add_argument("--send", action="store_true", help="send them; without it, they are only counted")
    parser.add_argument("--only", action="append", default=[], metavar="KIND", help="only this kind (repeatable)")
    parser.add_argument("--without", action="append", default=[], metavar="KIND", help="not this kind (repeatable)")
    args = parser.parse_args()
    if args.last < args.first:
        parser.error("the last day is before the first")

    def nanoseconds(day):
        midnight = datetime.datetime.combine(day, datetime.time(), datetime.timezone.utc)
        return int(midnight.timestamp()) * 10**9

    events, others = {}, collections.Counter()
    for line in lines(nanoseconds(args.first), nanoseconds(args.last + datetime.timedelta(days=1))):
        found = event(line)
        if found is None:
            continue
        topic, body, fields = found
        if body is None:
            others[topic] += 1
            continue
        name = kind(fields)
        if (not args.only or of(name, args.only)) and not of(name, args.without):
            events[fields["id"]] = (str(fields.get("time")), name, body)
    days = collections.Counter((time[:10], name.split(".")[0]) for time, name, _ in events.values())
    kinds = collections.Counter(name for _, name, _ in events.values())
    print("By day" + " " * 30)
    for (day, app), count in sorted(days.items()):
        print(f"  {day}  {app:<14} {count:>8}")
    print("By kind")
    for name, count in kinds.most_common(40):
        print(f"  {name:<46} {count:>8}")
    if len(kinds) > 40:
        print(f"  and {len(kinds) - 40} other kinds")
    print(f"{len(events)} events given up")
    for topic, count in sorted(others.items()):
        print(f"(and {count} messages to {topic} that are not events: left alone)")
    if not events:
        return
    if not args.send:
        print("Nothing sent. Again with --send to put them in the audit.")
        return
    send([body for _, _, body in sorted(events.values())])
    print("Done: Cataudit stores them within a minute.")


if __name__ == "__main__":
    main()
