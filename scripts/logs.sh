#!/usr/bin/env bash
# Reads the activity log the apps send in.
#   scripts/logs.sh                      latest plays, one line each
#   scripts/logs.sh problems [n]         everything that went wrong
#   scripts/logs.sh servers              which servers answer, last 7 days
#   scripts/logs.sh devices              who is sending logs
#   scripts/logs.sh play PLAY_ID         full story of one play
#   scripts/logs.sh tail [CODE] [n]      raw lines, optionally from one device
#   scripts/logs.sh name CODE "Ravi's phone"
# The key lives in ~/.config/lagoon/logs-key and must never be committed.
set -euo pipefail
what="${1:-plays}"; arg=""; n=30
case "$what" in
  play) arg="${2:?play id needed}"; n=2000 ;;
  tail) arg="${2:-}"; n="${3:-100}" ;;
  name) arg="${2:?code needed} ${3:?name needed}" ;;
  *) n="${2:-30}" ;;
esac
out="$(curl -fsS -G "https://br-billowing-shadow-bivbmzpu-ingest.compute.c-5.ap-southeast-1.aws.neon.tech/v1/report" \
  -K <(printf 'header = "Authorization: Bearer %s"\n' "$(cat "$HOME/.config/lagoon/logs-key")") \
  --data-urlencode "name=$what" --data-urlencode "arg=$arg" --data-urlencode "n=$n")"
python3 -c '
import json, sys
from datetime import datetime
what, rows = sys.argv[1], json.load(sys.stdin)
when = lambda s: datetime.fromisoformat(s).astimezone().strftime("%d %b %H:%M:%S") if s else "-"
clock = lambda s: "-" if s is None else "%d:%02d:%02d" % (int(s) // 3600, int(s) % 3600 // 60, int(s) % 60)
if not rows: print("Nothing logged yet.")
for r in rows:
    if what == "plays":
        print(f"""{when(r["started"])}  {r["device"]} ({r["platform"]} {r["version"]})  {r["title"]} [{r["language"]}]
    {r["outcome"]} | started in {r["start_sec"] or "-"}s | reached {clock(r["reached_sec"])} of {clock(r["length_sec"])} | {r["sources_tried"]} sources, {r["errors"]} errors | {r["play_id"]}""")
        if r["last_problem"]: print("    last problem:", r["last_problem"].replace("\n", " / "))
    elif what == "problems":
        print(f"""{when(r["at"])}  {r["device"]} ({r["platform"]} {r["version"]})  {r["kind"]}  {r["title"] or ""}
    {r["message"]}
    {json.dumps(r["data"], ensure_ascii=False)}  {r["play_id"] or ""}""")
    elif what in ("play", "tail"):
        print(when(r["at"]), r.get("code", ""), r["kind"], "" if r["level"] == "info" else r["level"].upper(), r["message"] or "", json.dumps(r["data"], ensure_ascii=False) if r["data"] else "")
    else:
        print("  ".join(f"{k}={when(v) if k in ("first_seen", "last_seen") else v}" for k, v in r.items() if v is not None))
' "$what" <<<"$out"
