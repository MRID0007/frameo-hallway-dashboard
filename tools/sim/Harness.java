package com.example.hallwayframe;

import android.content.Context;
import android.content.res.AssetManager;
import java.util.ArrayList;
import java.util.Calendar;

/**
 * Runs the precinct simulation (Board + Town, exactly as the frame runs them) on a desk, fast, and reports what the
 * traffic and the people did: forty minutes take well under a second. This is how the traffic was calibrated
 * against the measured counts and how a jam, once seen, is reproduced and traced.
 *
 *   tools/sim/run.sh [minutes] [period 0-4] [x]        periods: Tue 8:10am, Tue 12:30pm, Tue 5:20pm, Sat noon, Tue 3am
 *   tools/sim/sweep.sh <period> <first seed> <last seed> [minutes]
 *
 * For each way in it prints how many cars arrived, how many got through (against the count measured for that
 * time), the delay, the queues, whether any crossing was left claimed with nobody on it, cars overlapping, and how
 * close the buses came to their timetable. A third argument adds what every stopped car is waiting for, and the
 * lane table.
 *
 * Environment:  SEED=n   a repeatable run            LIVE=1.5  every approach at that multiple of the usual traffic
 *               WET=1    rain                        WORST=1   what was blocked at the worst moment
 *               TRACE=<lane id> [FINE=1] [LINKS=1]   the last minutes of one lane, step by step
 *               ORDER=1  the first few cars found out of order or overlapping in a junction
 */
public class Harness {
    public static void main(String[] a) throws Exception {
        final AssetManager am = new AssetManager(a[0]);
        Board b = Board.load(new Context() { public AssetManager getAssets() { return am; } });
        System.out.printf("board: %d lanes + %d links, %d crossings, %d footpath nodes, %d ways out, %d bays, %d places, %d bus routes%n",
                b.nLane, b.seg.length - b.nLane, b.cross.length, b.pn, b.portals.length, b.stA.length, b.pois.length, b.busRoute.size());
        int foes = 0; for (int i = b.nLane; i < b.seg.length; i++) foes += b.seg[i].foe.length;
        System.out.printf("link conflicts: %d pairs; lanes ending at signals %d, give way %d%n", foes / 2, count(b, Board.END_SIGNALS), count(b, Board.END_GIVEWAY));
        int minutes = a.length > 1 ? Integer.parseInt(a[1]) : 30;
        int[][] when = {{2026, 10, 24, 8, 10}, {2026, 10, 24, 12, 30}, {2026, 10, 24, 17, 20}, {2026, 10, 28, 12, 0}, {2026, 10, 24, 3, 0}};      // month is 0-based: November
        String[] names = {"Tue 8:10am", "Tue 12:30pm", "Tue 5:20pm", "Sat noon", "Tue 3am"};
        for (int sc = 0; sc < when.length; sc++) {
            if (a.length > 2 && sc != Integer.parseInt(a[2])) continue;
            Calendar cal = Calendar.getInstance(); cal.set(when[sc][0], when[sc][1], when[sc][2], when[sc][3], when[sc][4], 0); cal.set(Calendar.MILLISECOND, 0);
            long now = cal.getTimeInMillis(), t0 = now;
            Town t = new Town(b);
        if (System.getenv("WARM") != null) System.out.println("   junction tables: " + t.warmJunctions() + " ms");
            if (System.getenv("LIVE") != null) java.util.Arrays.fill(t.live, Float.parseFloat(System.getenv("LIVE")));
            if (System.getenv("WET") != null) t.wet = 1f;
            if (System.getenv("SEED") != null) t.rnd.setSeed(Long.parseLong(System.getenv("SEED")) * 7919L + sc);
            ArrayList<StationView.Veh> vehs = new ArrayList<StationView.Veh>();
            int serial = 0; long nextTrain = now + 150000, nextBus = now + 60000; int busK = 0;
            String[][] BUS = {{"2", "101"}, {"5", "101"}, {"3", "303"}, {"2", "202"}, {"6", "202"}, {"4", "303"}};
            t.reset(now, vehs);
            long wall = System.nanoTime();
            int dumped = 0; int hits = 0; java.util.HashMap<String, Integer> hitAt = new java.util.HashMap<String, Integer>();
            int leaks = 0, overlaps = 0; String worstWhy = ""; int shown = 0; int[] ovSeg = new int[b.seg.length];
            int samples = 0, carSum = 0, carMax = 0, menSum = 0, menMax = 0, stuckMax = 0, waitingMax = 0, parkedSum = 0;
            int[] qMax = new int[b.seg.length]; long[] qSum = new long[b.seg.length];
            ArrayList<Double> busErr = new ArrayList<Double>(); ArrayList<StationView.Veh> seenBus = new ArrayList<StationView.Veh>();
            int steps = minutes * 600;
            for (int k = 0; k < steps; k++) {
                now += 100;
                while (nextTrain < now + 900000) {
                    for (int r = 0; r < 2; r++) { StationView.Veh v = new StationView.Veh(); v.row = r; v.trip = "T" + (serial++); v.route = ""; v.when = nextTrain + r * 180000; v.target = (long) v.when; vehs.add(v); }
                    nextTrain += when[sc][3] >= 7 && when[sc][3] < 19 ? 480000 : 1200000;
                }
                while (nextBus < now + 900000) {
                    String[] br = BUS[busK++ % BUS.length];
                    StationView.Veh v = new StationView.Veh(); v.row = Integer.parseInt(br[0]); v.route = br[1]; v.trip = "B" + (serial++); v.when = nextBus; v.target = nextBus; vehs.add(v);
                    nextBus += 300000;
                }
                for (int i = vehs.size() - 1; i >= 0; i--) { StationView.Veh v = vehs.get(i); if (now - v.when > 150000) { v.gone = true; if (v.car != null) v.car.veh = null; vehs.remove(i); } }
                t.step(0.1f, now, vehs);
                if (System.getenv("ORDER") != null && shown < 6) for (int sg = 0; sg < b.seg.length; sg++) {
                    java.util.ArrayList<Town.Car> l = t.onSeg(sg);
                    for (int q = 1; q < l.size(); q++) {
                        Town.Car f = l.get(q - 1), c = l.get(q);
                        boolean unsorted = c.s > f.s + 0.01f, crash = !b.seg[sg].link ? false : (f.s - f.len < c.s - 2.0f && f.pull < 0.5f && c.pull < 0.5f && (b.seg[sg].two <= 0f || f.file == c.file));
                        if ((unsorted || crash) && shown < 6) { shown++; System.out.printf("  !! t=%.1f %s on %s %d>%d (%c two %.0f hold %.1f): front s%.1f v%.1f file%d wait%.0f life%.1f | behind s%.1f v%.1f file%d wait%.0f life%.1f acc%.1f%n", (now - t0) / 1000.0, unsorted ? "OUT OF ORDER" : "OVERLAP",
                            b.seg[sg].link ? "link" : "lane", b.seg[sg].link ? b.seg[b.seg[sg].from].id : b.seg[sg].id, b.seg[sg].link ? b.seg[b.seg[sg].next[0]].id : 0, b.seg[sg].turn, Math.min(99, b.seg[sg].two), b.seg[sg].hold, f.s, f.v, f.file, f.wait, f.life, c.s, c.v, c.file, c.wait, c.life, c.acc); }
                    }
                }
                for (StationView.Veh v : vehs) if (v.car != null && v.car.stopAt > 0 && !seenBus.contains(v)) { seenBus.add(v); busErr.add(v.car.stopAt - (v.when / 1000.0 - 10.0)); }
                if (System.getenv("TRACE") != null && k > steps - 2600 && k % (System.getenv("FINE") != null ? 10 : 40) == 0) {
                    int li = b.lane(Integer.parseInt(System.getenv("TRACE")));
                    StringBuilder sb = new StringBuilder(String.format("t=%4.0f A%d B%d C%d S%d N%d |", (now - t0) / 1000.0, t.state('A'), t.state('B'), t.state('C'), t.state('S'), t.state('N')));
                    int[] ids = {43, 20, 23, 38, 40, 36, 39, 41, 45, 48};
                    for (int id : ids) { int sg = b.lane(id), n = 0, st = 0; for (Town.Car c : t.cars) if (c.seg == sg) { n++; if (c.v < 0.5f) st++; } sb.append(String.format(" L%d:%d/%d", id, st, n)); }
                    int nl = 0; for (Town.Car c : t.cars) if (b.seg[c.seg].link) nl++;
                    sb.append(" links:" + nl + " |");
                    for (Town.Car c : t.cars) if (b.seg[c.seg].link && c.v < 0.5f && System.getenv("LINKS") != null) sb.append(String.format(" {%c %d>%d s%.0f/%.0f hold%.0f w%.0f}", b.seg[c.seg].turn, b.seg[b.seg[c.seg].from].id, b.seg[b.seg[c.seg].next[0]].id, c.s, b.seg[c.seg].len, b.seg[c.seg].hold, c.wait));
                    for (Town.Car c : t.cars) if (c.seg == li && b.seg[li].len - c.s < 16 ) sb.append(String.format(" head f%d s%.0f v%.1f %s", c.file, c.s, c.v, c.v < 0.5f ? t.blocked(c) : ""));
                    System.out.println(sb);
                }
                if (System.getenv("ZDBG") != null && k == Integer.parseInt(System.getenv("ZDBG")) * 10) {
                    for (Town.Car c : t.cars) if (b.seg[c.seg].link || b.seg[c.seg].len < 14f) System.out.printf("   injn %-26s s=%5.1f/%5.1f v=%.1f acc=%.1f wait=%3.0f at(%.0f,%.0f) next=%s%n", place(b, c), c.s, b.seg[c.seg].len, c.v, c.acc, c.wait, c.a, c.c, c.next >= 0 ? place0(b, c.next) : "-");
                    System.out.printf("   signals: A %d B %d C %d  walk %b%n", t.state('A'), t.state('B'), t.state('C'), t.allRed());
                    if (System.getenv("ZLOCK") != null) for (Town.Car c : t.cars) if (c.wait > Float.parseFloat(System.getenv("ZLOCK"))) {
                        Town.Car l = t.leaderOf(c);
                        System.out.printf("   lock %-24s s=%5.1f/%5.1f f%d wait=%4.0f next=%-14s | %s | leader %s%n", place(b, c), c.s, b.seg[c.seg].len, c.file, c.wait, c.next >= 0 ? place0(b, c.next) : "-",
                            c.zBy != null ? "patch " + place(b, c.zBy) : t.blocked(c), (l == null ? "-" : place(b, l)) + String.format(" gap=%.1f acc=%.1f v=%.2f", t.lastGap(c), c.acc, c.v));
                    }
                    if (System.getenv("ZFROM") != null) for (Town.Car c : t.cars) if (b.seg[c.from].id == Integer.parseInt(System.getenv("ZFROM")))
                        System.out.printf("   from %-24s s=%5.1f/%5.1f v=%4.1f wait=%3.0f life=%3.0f next=%s plan=%s %s%n", place(b, c), c.s, b.seg[c.seg].len, c.v, c.wait, c.life, c.next >= 0 ? place0(b, c.next) : "-", c.plan >= 0 ? place0(b, c.plan) : "-", t.blocked(c));
                    if (System.getenv("ZSEG") != null) for (Town.Car c : t.cars) if (!b.seg[c.seg].link && b.seg[c.seg].id == Integer.parseInt(System.getenv("ZSEG")) && b.seg[c.seg].len - c.s < 30f)
                        System.out.printf("   onlane %-22s s=%5.1f/%5.1f v=%.1f acc=%.1f wait=%3.0f next=%s plan=%s  %s%n", place(b, c), c.s, b.seg[c.seg].len, c.v, c.acc, c.wait, c.next >= 0 ? place0(b, c.next) : "-", c.plan >= 0 ? place0(b, c.plan) : "-",
                            c.zBy != null ? "patch: " + (c.zBody ? "ON IT " : "coming ") + place(b, c.zBy) + String.format(" s=%.1f v=%.1f", c.zBy.s, c.zBy.v) : t.blocked(c));
                    for (Town.Car c : t.cars) if (c.wait > 15f) System.out.printf("   held %3.0fs %-28s s=%.1f/%.1f  %s%n", c.wait, place(b, c), c.s, b.seg[c.seg].len,
                        c.zBy != null ? "patch: " + (c.zBody ? "ON IT " : "coming ") + place(b, c.zBy) + String.format(" s=%.1f v=%.1f wait=%.0f", c.zBy.s, c.zBy.v, c.zBy.wait) : t.blocked(c));
                }
                if (k % 5 == 0 && k > 300) {                               // twice a second (after the half minute it takes the scattered start to sort itself out): are any two vehicles in the same place?
                    for (int i = 0; i < t.cars.size(); i++) for (int j = i + 1; j < t.cars.size(); j++) {
                        Town.Car c = t.cars.get(i), o = t.cars.get(j);
                        if (c.alpha < 0.5f || o.alpha < 0.5f || Math.abs(c.a - o.a) > 16f || Math.abs(c.c - o.c) > 16f) continue;
                        if (!touching(c, o)) continue;
                        hits++;
                        if (System.getenv("HITDUMP") != null && dumped < 60 && (place(b, c) + place(b, o)).contains(System.getenv("HITDUMP"))) { dumped++;
                            System.out.printf("   hit t=%.1f  %s s=%.1f/%.1f v=%.1f f%d lat=%.1f (%.1f,%.1f,%.0f)  |  %s s=%.1f/%.1f v=%.1f f%d lat=%.1f (%.1f,%.1f,%.0f)%n", k * 0.1f,
                                place(b, c), c.s, b.seg[c.seg].len, c.v, c.file, c.lat, c.a, c.c, Math.toDegrees(c.ang), place(b, o), o.s, b.seg[o.seg].len, o.v, o.file, o.lat, o.a, o.c, Math.toDegrees(o.ang));
                            System.out.printf("       acc %.1f next %d wait %.0f [%s]  |  acc %.1f next %d wait %.0f [%s]%n", c.acc, c.next, c.wait, t.blocked(c), o.acc, o.next, o.wait, t.blocked(o)); }
                        String key = place(b, c) + " x " + place(b, o);
                        Integer n = hitAt.get(key); hitAt.put(key, n == null ? 1 : n + 1);
                    }
                }
                if (k % 100 == 0) {
                    int held = 0, claims = 0; for (Town.Man m : t.men) if (m.held >= 0) held++; for (int cl : t.claim) claims += cl;
                    if (held != claims) leaks++;
                    for (int sg = 0; sg < b.seg.length; sg++) for (Town.Car c : t.cars) for (Town.Car o : t.cars)
                        if (c != o && c.seg == sg && o.seg == sg && c.file == o.file && o.s > c.s && o.s - o.len < c.s - 1.5f && c.pull < 0.5f && o.pull < 0.5f) { overlaps++; ovSeg[sg]++; }
                    samples++; carSum += t.cars.size(); carMax = Math.max(carMax, t.cars.size()); menSum += t.men.size(); menMax = Math.max(menMax, t.men.size());
                    int stuck = 0, waiting = 0; int[] q = new int[b.seg.length];
                    for (Town.Car c : t.cars) { if (c.wait > 60f) stuck++; if (c.v < 1f && !b.seg[c.seg].link) q[c.seg]++; }
                    for (Town.Man m : t.men) if (m.state == 2) waiting++;
                    for (int i = 0; i < q.length; i++) { qMax[i] = Math.max(qMax[i], q[i]); qSum[i] += q[i]; }
                    if (stuck > stuckMax && System.getenv("WORST") != null) {
                        java.util.TreeMap<String, Integer> why = new java.util.TreeMap<String, Integer>();
                        for (Town.Car c : t.cars) if (c.v < 0.5f && !"behind another".equals(t.blocked(c))) { String kk = (b.seg[c.seg].link ? "link " : "lane ") + b.seg[c.seg].id + " " + b.seg[c.seg].road + ": " + t.blocked(c) + (c.wait > 40 ? " (over 40 s)" : ""); Integer n = why.get(kk); why.put(kk, n == null ? 1 : n + 1); }
                        worstWhy = String.format("t=%.0f phase A%d B%d C%d: %s", (now - t0) / 1000.0, t.state('A'), t.state('B'), t.state('C'), why);
                    }
                    stuckMax = Math.max(stuckMax, stuck); waitingMax = Math.max(waitingMax, waiting);
                    int pk = 0; for (boolean p : t.parked) if (p) pk++; parkedSum += pk;
                }
            }
            if (a.length > 3) {
                java.util.TreeMap<String, Integer> why = new java.util.TreeMap<String, Integer>();
                for (Town.Car c : t.cars) if (c.v < 0.5f) { String k = "lane " + b.seg[c.seg].id + " " + b.seg[c.seg].road + ": " + t.blocked(c); Integer n = why.get(k); why.put(k, n == null ? 1 : n + 1); }
                for (java.util.Map.Entry<String, Integer> e : why.entrySet()) System.out.println("     stopped x" + e.getValue() + "  " + e.getKey());
                for (Town.Car c : t.cars) if (b.seg[c.seg].link && c.v < 0.5f) System.out.printf("     on link %d (%s %d>%d len %.1f two %.1f): s %.1f len %.1f file %d wait %.0f next %d bus %b%n", c.seg, b.seg[c.seg].turn, b.seg[b.seg[c.seg].from].id, b.seg[b.seg[c.seg].next[0]].id, b.seg[c.seg].len, b.seg[c.seg].two, c.s, c.len, c.file, c.wait, c.next, c.bus);
                for (int i = 0; i < b.nLane; i++) { Board.Seg sg = b.seg[i]; StringBuilder sb = new StringBuilder();
                    for (int q = 0; q < sg.next.length; q++) sb.append(String.format(" ->%d(%c %.2f)", b.seg[b.seg[sg.next[q]].next[0]].id, b.seg[sg.next[q]].turn, sg.nextP[q]));
                    System.out.printf("     lane %2d %-16s %5.0f m (%4.0f,%4.0f)->(%4.0f,%4.0f) end %d ph %c%s%n", sg.id, sg.road, sg.len, sg.a[0], sg.c[0], sg.a[sg.a.length - 1], sg.c[sg.c.length - 1], sg.end, sg.ph, sb); }
            }
            double ms = (System.nanoTime() - wall) / 1e6;
            System.out.printf("%n=== %s: %d min simulated in %.0f ms (%.3f ms a step) ===%n", names[sc], minutes, ms, ms / steps);
            System.out.printf("cars on the board: mean %.1f, most %d; stuck over a minute at worst: %d; people: mean %.1f, most %d (most waiting at once %d); bays taken: mean %.0f of %d%n",
                    carSum / (float) samples, carMax, stuckMax, menSum / (float) samples, menMax, waitingMax, parkedSum / (float) samples, t.parked.length);
            System.out.printf("  checks: crossing claims out of step with the people holding them in %d samples; pairs of cars overlapping (summed over samples): %d%n", leaks, overlaps);
            { StringBuilder ob = new StringBuilder("  overlaps by place:");
              for (int i = 0; i < ovSeg.length; i++) if (ovSeg[i] > 20) ob.append(b.seg[i].link ? String.format(" link %d>%d(%c two%.0f):%d", b.seg[b.seg[i].from].id, b.seg[b.seg[i].next[0]].id, b.seg[i].turn, Math.min(99, b.seg[i].two), ovSeg[i]) : String.format(" lane %d:%d", b.seg[i].id, ovSeg[i]));
              System.out.println(ob); }
            { java.util.ArrayList<java.util.Map.Entry<String, Integer>> es = new java.util.ArrayList<java.util.Map.Entry<String, Integer>>(hitAt.entrySet());
              java.util.Collections.sort(es, new java.util.Comparator<java.util.Map.Entry<String, Integer>>() { public int compare(java.util.Map.Entry<String, Integer> x, java.util.Map.Entry<String, Integer> y) { return y.getValue() - x.getValue(); } });
              StringBuilder hb = new StringBuilder(String.format("  vehicles through each other (half-second samples): %d", hits));
              for (int i = 0; i < es.size() && i < (System.getenv("HITS") != null ? 14 : 4); i++) hb.append(String.format("%n      %4d  %s", es.get(i).getValue(), es.get(i).getKey()));
              System.out.println(hb); }
            if (worstWhy.length() > 0) System.out.println("  at its worst: " + worstWhy);
            int day = cal.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY ? 1 : cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY ? 2 : 0;
            for (int e = 0; e < b.nLane; e++) {
                if (!b.seg[e].entry) continue;
                String ap = "side street"; float want = -1;
                for (int q = 0; q < b.flowSeg.length; q++) if (b.flowSeg[q] == e) { ap = Board.APPROACH[q]; want = 0f; for (int mm = 0; mm < minutes; mm++) want += b.flowQ[day][q][Math.min(95, (when[sc][3] * 60 + when[sc][4] + mm) / 15 % 96)] / 15f * 0.9f; }
                System.out.printf("  in on %-18s (%-11s): %3d arrived (%d turned away at a full entry), %3d through%s, mean %.0f s on the board against %.0f s clear = %.0f s delay; queue mean %.1f, longest %d%n", b.seg[e].road, ap, t.statAsked[e], t.statLost[e], t.statN[e],
                        want >= 0 ? String.format(" (measured for this time: %.0f)", want) : "", t.statN[e] > 0 ? t.statTime[e] / t.statN[e] : 0f, t.statN[e] > 0 ? t.statClear[e] / t.statN[e] : 0f,
                        t.statN[e] > 0 ? (t.statTime[e] - t.statClear[e]) / t.statN[e] : 0f, qSum[e] / (float) samples, qMax[e]);
            }
            int worst = 0; for (int i = 0; i < b.nLane; i++) if (qMax[i] > qMax[worst]) worst = i;
            System.out.printf("  longest queue anywhere: %d cars on %s (lane %d, %s)%n", qMax[worst], b.seg[worst].road, b.seg[worst].id, b.seg[worst].end == Board.END_SIGNALS ? "signals" : b.seg[worst].end == Board.END_GIVEWAY ? "give way" : "free");
            double lo = 1e9, hi = -1e9, sum = 0; for (double e : busErr) { lo = Math.min(lo, e); hi = Math.max(hi, e); sum += e; }
            if (!busErr.isEmpty()) System.out.printf("  buses reaching their stops: %d, against the timetable %.0f s .. %+.0f s (mean %+.0f s; negative = early, they then wait)%n", busErr.size(), lo, hi, sum / busErr.size());
            else System.out.println("  no bus reached a stop");
        }
    }
    static int count(Board b, byte end) { int n = 0; for (int i = 0; i < b.nLane; i++) if (b.seg[i].end == end) n++; return n; }

    /** Do two vehicles' bodies (as rectangles on the ground, a quarter of a metre shy all round) overlap? */
    static boolean touching(Town.Car c, Town.Car o) {
        float[] A = box(c), B = box(o);
        for (int pass = 0; pass < 2; pass++) {
            float[] P = pass == 0 ? A : B;
            for (int e = 0; e < 2; e++) {
                float ax = e == 0 ? P[4] : -P[5], ay = e == 0 ? P[5] : P[4];
                float ra = e == 0 ? A[2] * Math.abs(A[4] * ax + A[5] * ay) + A[3] * Math.abs(-A[5] * ax + A[4] * ay) : A[2] * Math.abs(A[4] * ax + A[5] * ay) + A[3] * Math.abs(-A[5] * ax + A[4] * ay);
                float rb = B[2] * Math.abs(B[4] * ax + B[5] * ay) + B[3] * Math.abs(-B[5] * ax + B[4] * ay);
                float d = Math.abs((B[0] - A[0]) * ax + (B[1] - A[1]) * ay);
                if (d > ra + rb) return false;
            }
        }
        return true;
    }
    /** centre a, centre c, half length, half width, direction (cos, sin) */
    static float[] box(Town.Car c) {
        return new float[]{c.a, c.c, Math.max(0.5f, c.len / 2f - 0.25f), (c.bus ? 1.55f : 1.18f) - 0.2f,        // as wide as they are drawn (a quarter over life size)
                (float) Math.cos(c.ang), (float) Math.sin(c.ang)};
    }
    static String place0(Board b, int seg) {
        Board.Seg s = b.seg[seg];
        return s.link ? String.format("turn %d>%d(%c)", b.seg[s.from].id, b.seg[s.next[0]].id, s.turn) : "lane " + s.id;
    }
    static String place(Board b, Town.Car c) {
        Board.Seg s = b.seg[c.seg];
        if (s.link) return String.format("turn %d>%d(%c)", b.seg[s.from].id, b.seg[s.next[0]].id, s.turn);
        return String.format("lane %d%s f%d %s", s.id, c.s < 12f ? " start" : s.len - c.s < 12f ? " end" : "", c.file, c.bus ? "bus" : "");
    }
}
