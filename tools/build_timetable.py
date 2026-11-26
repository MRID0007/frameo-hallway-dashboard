"""Rebuild assets/timetable.txt (the bundled timetable the frame falls back to when there is no live prediction).

The asset only covers the dates in the published GTFS (about three months ahead), so re-run this before it expires:

  1. Download the "GTFS Schedule" zip (~290 MB) from https://opendata.transport.vic.gov.au/dataset/gtfs-schedule
  2. python3 -I tools/build_timetable.py <gtfs.zip> assets/timetable.txt [ptv.env]
  3. bash build.sh and reinstall.

ptv.env (optional, a file with PTV_SUB_KEY=<subscription key>) also checks that live trip ids still match the timetable.
"""
import zipfile, io, csv, sys, os, json, time, datetime, urllib.request, collections

# ---------------------------------------------------------------- V/Line trains that run through without stopping
# The regional trains share the line: they call at the stations either side of this one and run through it.
# The timetable has no time for them here, so it is worked out as a fraction (V_FRACTION) of the running time
# between those two stations: set it from where your station lies between them.
#   W yyyymmdd <service keys>         which V/Line services run that day
#   P <0 toward the city | 1 outbound> <service key> <seconds after midnight> <trip id> <cars>
# Cars: the timetable does not say. Six in the weekday peaks toward the peak direction, three otherwise (a guess).
V_ROUTES = ("aus:vic:vic-01-XXX:", "aus:vic:vic-01-YYY:")      # the regional routes that run through: set these
V_FRACTION = 0.29
def vline_lines(z, today, days):
    def rows(name):
        with z.open(name) as f:
            for r in csv.DictReader(io.TextIOWrapper(f, encoding="utf-8-sig")): yield r
    def secs(t):
        h, m, s = t.split(":"); return int(h) * 3600 + int(m) * 60 + int(s)
    stops = {r["stop_id"]: r["stop_name"] for r in rows("stops.txt")}
    caul = {k for k, v in stops.items() if v.startswith("Station A")}; clay = {k for k, v in stops.items() if v.startswith("Station B")}
    trips = {r["trip_id"]: r for r in rows("trips.txt") if r["route_id"] in V_ROUTES}
    at = collections.defaultdict(dict)
    with z.open("stop_times.txt") as f:
        rd = csv.reader(io.TextIOWrapper(f, encoding="utf-8-sig")); hdr = next(rd)
        it, isid, idep, iarr, iseq = (hdr.index(k) for k in ("trip_id", "stop_id", "departure_time", "arrival_time", "stop_sequence"))
        for r in rd:
            if r[it] not in trips: continue
            if r[isid] in caul: at[r[it]]["c"] = (int(r[iseq]), secs(r[iarr]), secs(r[idep]))
            elif r[isid] in clay: at[r[it]]["y"] = (int(r[iseq]), secs(r[iarr]), secs(r[idep]))
    passes = []; used = set()
    for tid, q in at.items():
        if "c" not in q or "y" not in q: continue
        if q["c"][0] < q["y"][0]: row = 1; t = q["c"][2] + V_FRACTION * (q["y"][1] - q["c"][2])      # outbound: Station A first
        else: row = 0; t = q["c"][1] - V_FRACTION * (q["c"][1] - q["y"][2])                           # toward the city
        h = (t / 3600.0) % 24
        cars = 6 if (row == 0 and 6.0 <= h < 9.5) or (row == 1 and 15.5 <= h < 19.0) else 3
        passes.append((row, trips[tid]["service_id"], int(round(t)), tid, cars)); used.add(trips[tid]["service_id"])
    cal = {r["service_id"]: r for r in rows("calendar.txt")}
    exc = collections.defaultdict(dict)
    for r in rows("calendar_dates.txt"): exc[r["service_id"]][r["date"]] = r["exception_type"]
    keys = sorted(used); kid = {k: i for i, k in enumerate(keys)}
    dn = ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"]; out = []
    for k in range(-1, days):
        d = today + datetime.timedelta(days=k); ds = d.strftime("%Y%m%d"); on = []
        for sid in keys:
            c = cal.get(sid); ok = bool(c and c["start_date"] <= ds <= c["end_date"] and c[dn[d.weekday()]] == "1")
            e = exc[sid].get(ds)
            if e == "1": ok = True
            elif e == "2": ok = False
            if ok: on.append(kid[sid])
        out.append("W %s %s" % (ds, " ".join(str(v) for v in on)))
    for row, sid, t, tid, cars in sorted(passes, key=lambda p: (p[0], p[2])): out.append("P %d %d %d %s %d" % (row, kid[sid], t, tid, cars))
    per = collections.Counter(p[0] for p in passes if kid[p[1]] in [int(v) for v in out[1].split()[2:]])
    print("V/Line through trains: %d trips in the timetable; today toward the city %d, outbound %d" % (len(passes), per[0], per[1]))
    return out

if len(sys.argv) > 1 and sys.argv[1] == "--vline-only":      # add (or replace) the V/Line lines of an existing timetable file
    lines_ = [l for l in open(sys.argv[3]).read().split("\n") if l and l[0] not in "WP"]
    lines_ += vline_lines(zipfile.ZipFile(sys.argv[2]), datetime.date.today(), 120)
    open(sys.argv[3], "w").write("\n".join(lines_) + "\n"); print("wrote", sys.argv[3], os.path.getsize(sys.argv[3]), "bytes"); sys.exit(0)

big = zipfile.ZipFile(sys.argv[1]); OUT = sys.argv[2]; ENV = sys.argv[3] if len(sys.argv) > 3 else None
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gtfsrt

# row -> (mode, stop_id, route short name or None)
ROWS = [(2, "10001", None), (2, "10002", None),
        (4, "30001", "303"), (4, "30002", "303"), (4, "30004", "101"), (4, "30004", "202"), (4, "30003", "101"), (4, "30003", "202")]
DAYS = 120
today = datetime.date.today()


def rows(z, name):
    with z.open(name) as f:
        for r in csv.DictReader(io.TextIOWrapper(f, encoding="utf-8-sig")):
            yield r


lines = []          # (row, trip_id, minutes, service key)
# Rows whose departures also carry the arrival time at the END of the trip (asset rows 4 and 5 = the
# town centre buses; their last stop is the town centre), so the frame can work out which bus
# gets you there in time.
ARRIVAL_ROWS = {4, 5}
ARRIVAL_ROUTES = ("-101-", "-202-")
end_of_trip = {}    # trip_id -> (stop_sequence, arrival minutes) of its last stop
dates = collections.defaultdict(set)   # yyyymmdd -> service keys
static_ids = {2: set(), 4: set()}
for mode in (2, 4):
    z = zipfile.ZipFile(io.BytesIO(big.read("%d/google_transit.zip" % mode)))
    routes = {r["route_id"]: r for r in rows(z, "routes.txt")}
    trips = {r["trip_id"]: r for r in rows(z, "trips.txt")}
    want = {}
    for i, (m, sid, rt) in enumerate(ROWS):
        if m == mode: want.setdefault(sid, []).append((i, rt))
    used = set()
    with z.open("stop_times.txt") as f:
        rd = csv.reader(io.TextIOWrapper(f, encoding="utf-8-sig")); hdr = next(rd)
        it, isid, idep = hdr.index("trip_id"), hdr.index("stop_id"), hdr.index("departure_time")
        iarr, iseq = hdr.index("arrival_time"), hdr.index("stop_sequence")
        for r in rd:
            if mode == 4 and any(k in r[it] for k in ARRIVAL_ROUTES):
                sq = int(r[iseq])
                if sq >= end_of_trip.get(r[it], (-1, 0))[0]:
                    ah, am, _ = r[iarr].split(":"); end_of_trip[r[it]] = (sq, int(ah) * 60 + int(am))
            if r[isid] not in want: continue
            tr = trips[r[it]]; route = routes[tr["route_id"]]
            sn = route["route_short_name"]
            if mode == 2 and sn == "Replacement Bus": continue
            for i, rt in want[r[isid]]:
                if rt is not None and sn != rt: continue
                h, mi, s = r[idep].split(":")
                svc = "%d:%s" % (mode, tr["service_id"])
                lines.append((i, r[it], int(h) * 60 + int(mi), svc)); used.add(tr["service_id"]); static_ids[mode].add(r[it])
    cal = {r["service_id"]: r for r in rows(z, "calendar.txt")}
    exc = collections.defaultdict(dict)
    for r in rows(z, "calendar_dates.txt"): exc[r["service_id"]][r["date"]] = r["exception_type"]
    ends = [c["end_date"] for s, c in cal.items() if s in used]
    print("mode", mode, "services used:", len(used), "calendar end dates:", min(ends) if ends else None, "..", max(ends) if ends else None)
    dn = ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"]
    for k in range(-1, DAYS):
        d = today + datetime.timedelta(days=k); ds = d.strftime("%Y%m%d")
        for s in used:
            c = cal.get(s); on = False
            if c and c["start_date"] <= ds <= c["end_date"] and c[dn[d.weekday()]] == "1": on = True
            e = exc[s].get(ds)
            if e == "1": on = True
            elif e == "2": on = False
            if on: dates[ds].add("%d:%s" % (mode, s))

# compact service keys
keys = sorted({l[3] for l in lines}); kid = {k: i for i, k in enumerate(keys)}
os.makedirs(os.path.dirname(os.path.abspath(OUT)), exist_ok=True)
with open(OUT, "w") as f:
    for ds in sorted(dates):
        f.write("D %s %s\n" % (ds, " ".join(str(kid[k]) for k in sorted(dates[ds], key=lambda k: kid[k]))))
    for row, tid, mins, svc in sorted(lines):
        arr = end_of_trip.get(tid) if row in ARRIVAL_ROWS else None
        f.write("T %d %d %d %s%s\n" % (row, kid[svc], mins, tid, " %d" % arr[1] if arr else ""))
    try:
        for l in vline_lines(zipfile.ZipFile(io.BytesIO(big.read("1/google_transit.zip"))), today, DAYS): f.write(l + "\n")
    except Exception as e: print("no V/Line through trains:", e)
print("asset bytes:", os.path.getsize(OUT), "trip lines:", len(lines), "dates:", len(dates), "last date with service:", max(d for d in dates if dates[d]))
per = collections.Counter(l[0] for l in lines if l[3] in dates[today.strftime("%Y%m%d")])
print("today's scheduled departures per row:", sorted(per.items()))

# do live trip ids match?
if not ENV:
    sys.exit(0)
env = dict(l.strip().split("=", 1) for l in open(ENV) if "=" in l)
for mode, name, stops in ((2, "metro", {"10001", "10002"}), (4, "bus", {"30001", "30002", "30003", "30004"})):
    req = urllib.request.Request("https://api.opendata.transport.vic.gov.au/opendata/public-transport/gtfs/realtime/v1/%s/trip-updates" % name,
                                 headers={"KeyID": env["PTV_SUB_KEY"], "User-Agent": "hallway-frame/1.0", "Accept": "*/*"})
    b = urllib.request.urlopen(req, timeout=60).read()
    hit = miss = 0; ex = []
    for t in gtfsrt.parse(b):
        if any(s.get("stop_id") in stops for s in t["stops"]):
            if t.get("trip_id") in static_ids[mode]: hit += 1
            else: miss += 1; ex.append(t.get("trip_id"))
    print(name, "live trips at our stops: matched", hit, "unmatched", miss, ex[:4])
print("static id samples:", list(static_ids[2])[:3], list(static_ids[4])[:3])
