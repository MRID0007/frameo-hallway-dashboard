#!/bin/bash
# Rebuild the hallway frame's timetable from the current Transport Victoria GTFS and publish it through
# Home Assistant at /local/frame/timetable.txt. The frame checks that address every few hours and swaps
# the file in when it is newer, so the bundled copy in the app never runs out.
#
# Lives on the home server (home-server) in ~/frame-timetable/ next to build_timetable.py and gtfsrt.py,
# and runs weekly from a user's crontab:
#   17 3 * * 1 /home/user/frame-timetable/refresh_timetable.sh >> /home/user/frame-timetable/refresh.log 2>&1
set -euo pipefail
export PATH=/usr/local/bin:/usr/bin:/bin
cd "$(dirname "$0")"

URL="https://opendata.transport.vic.gov.au/dataset/3f4e292e-7f8a-4ffe-831f-1953be0fe448/resource/8af7737c-5c9e-4022-aa98-911aa04370a7/download/gtfs.zip"
DEST=/config/www/frame
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

echo "[$(date -Is)] downloading GTFS schedule"
curl -fsSL -A "curl/8" --max-time 1800 -o "$TMP/gtfs.zip" "$URL"
echo "[$(date -Is)] building timetable ($(du -h "$TMP/gtfs.zip" | cut -f1))"
python3 -I build_timetable.py "$TMP/gtfs.zip" "$TMP/timetable.txt"

TRIPS=$(grep -c '^T ' "$TMP/timetable.txt" || true)
DAYS=$(grep -c '^D ' "$TMP/timetable.txt" || true)
if [ "$TRIPS" -lt 3000 ] || [ "$DAYS" -lt 20 ]; then
  echo "[$(date -Is)] REJECTED: trips=$TRIPS days=$DAYS — keeping the published file"
  exit 1
fi

POD=$(kubectl -n home-assistant get pods -o name | grep -m1 '^pod/home-assistant-')
k() { kubectl -n home-assistant exec "${POD#pod/}" -- sh -c "$1"; }
# kubectl exec truncates stdin at 32 KiB on this host, so send base64 in chunks on the command line
k "mkdir -p $DEST && : > $DEST/timetable.b64"
base64 -w0 "$TMP/timetable.txt" | fold -w 60000 | while read -r part || [ -n "$part" ]; do
  k "printf %s $part >> $DEST/timetable.b64"
done
k "base64 -d $DEST/timetable.b64 > $DEST/timetable.tmp && mv $DEST/timetable.tmp $DEST/timetable.txt && rm $DEST/timetable.b64 && wc -c $DEST/timetable.txt"
echo "[$(date -Is)] published: trips=$TRIPS days=$DAYS"
