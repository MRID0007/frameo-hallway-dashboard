#!/bin/bash
# Many seeded runs of one test period, six at a time, summarised; any run that jammed is listed with its seed
# (re-run that one with  SEED=<n> WORST=1 tools/sim/run.sh <minutes> <period> x  to see what was blocked).
#   tools/sim/sweep.sh <period 0-4> <first seed> <last seed> [minutes]        e.g. tools/sim/sweep.sh 2 1 60
set -e
HERE="$(cd "$(dirname "$0")" && pwd)"; PROJ="$(cd "$HERE/../.." && pwd)"; OUT="$PROJ/build/sim"
J="${JAVA_HOME:+$JAVA_HOME/bin/}"
"$HERE/run.sh" --compile-only
rm -rf "$OUT/sweep"; mkdir -p "$OUT/sweep"
cat > "$OUT/one.sh" <<ONE
#!/bin/bash
SEED=\$1 "${J}java" -cp "$OUT/classes:$HERE/lib/json.jar" com.example.hallwayframe.Harness "$PROJ/assets" ${4:-40} $1 > "$OUT/sweep/\$1.txt" 2>&1
ONE
chmod +x "$OUT/one.sh"
seq "$2" "$3" | xargs -P 6 -n 1 "$OUT/one.sh"
python3 -I - "$OUT/sweep" "$2" "$3" <<'PY'
import re, sys
d, a, b = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
rows = []
for seed in range(a, b + 1):
    t = open('%s/%d.txt' % (d, seed)).read()
    m = re.search(r'cars on the board: mean ([\d.]+), most (\d+); stuck over a minute at worst: (\d+)', t)
    ov = re.search(r'overlapping \(summed over samples\): (\d+)', t)
    if not m: rows.append((seed, None)); continue
    r = {}
    for k in ('ms_w', 'pr_w', 'hs_s', 'hs_n', 'pr_e'):
        q = re.search(r'\(%s *\): *(\d+) arrived \((\d+) turned away[^)]*\), *(\d+) through \(measured for this time: (\d+)\).*?= (-?\d+) s delay' % k, t)
        r[k] = tuple(int(x) for x in q.groups()) if q else None
    bus = re.search(r'against the timetable (-?\+?\d+) s \.\. (-?\+?\d+) s \(mean (-?\+?\d+)', t)
    rows.append((seed, dict(stuck=int(m.group(3)), ovl=int(ov.group(1)) if ov else -1, r=r, bus=tuple(int(x) for x in bus.groups()) if bus else None)))
# jammed: many cars held over a minute, cars driven through each other, or a way in that passed far fewer than arrived
bad = [(s, x) for s, x in rows if x is None or x['stuck'] > 26 or x['ovl'] > 60 or any(v and v[2] < 0.8 * (v[0] - v[1]) - 6 for v in x['r'].values())]
ok = [x for s, x in rows if x]
if not ok: sys.exit('no run produced a report: see ' + d)
mid = lambda v: sorted(v)[len(v) // 2]
print('%d runs; cars held over a minute at worst: median %d, max %d; overlaps: median %d, max %d' % (len(rows), mid([x['stuck'] for x in ok]), max(x['stuck'] for x in ok), mid([x['ovl'] for x in ok]), max(x['ovl'] for x in ok)))
for k in ('ms_w', 'pr_w', 'hs_s', 'hs_n', 'pr_e'):
    v = [x['r'][k] for x in ok if x['r'][k]]
    if v: print('  %s: arrived %.0f, through %.0f, measured %d, turned away at the edge %.1f, delay mean %.0f s (range %d..%d)' % (k, sum(q[0] for q in v) / len(v), sum(q[2] for q in v) / len(v), v[0][3], sum(q[1] for q in v) / len(v), sum(q[4] for q in v) / len(v), min(q[4] for q in v), max(q[4] for q in v)))
bs = [x['bus'] for x in ok if x['bus']]
if bs: print('  buses against the timetable: earliest %d s, latest %+d s, mean %+.0f s' % (min(q[0] for q in bs), max(q[1] for q in bs), sum(q[2] for q in bs) / len(bs)))
print('jammed or short runs: %d' % len(bad))
for s, x in bad[:12]:
    print('   seed %d: %s' % (s, 'no report' if x is None else 'held %d, overlaps %d, ' % (x['stuck'], x['ovl']) + ' '.join('%s %d>%d' % (k, v[0], v[2]) for k, v in x['r'].items() if v)))
PY
