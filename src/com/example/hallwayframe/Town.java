package com.example.hallwayframe;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Random;

/**
 * The life of the precinct on the station board: traffic, buses, and people on foot and on bicycles.
 *
 * Nothing here is decoration laid on at random; each stream is driven by something measured or scheduled:
 *  - Cars arrive on each approach at the rate the signal loops at this junction counted for this quarter hour of
 *    this kind of day (three weeks of the State's traffic-signal volume data), nudged by how the live travel time
 *    on that road compares with normal. Each follows the car ahead (the intelligent driver model), stops for the
 *    signals, gives way at the side streets and when turning right, slows for the humps and waits for anyone on a
 *    zebra crossing or a trail crossing. Queues are whatever that produces.
 *  - The signals run the three-phase plan a staggered pair of junctions is run on (High Street; Park Road's
 *    east leg; its west leg with Market Street; each side-road phase keeps the lanes between the two junctions
 *    moving so they never fill), with a walk across High Street only when someone has pressed the button, and
 *    a longer cycle in the peaks.
 *  - Buses are the ones on the departure board: each is sent in so as to reach its stop when it is due, drives in
 *    the traffic, and waits at the stop until its time.
 *  - People: every train puts down and picks up the number that train really carries at this hour (the State's
 *    passenger counts for this station, one figure shown for every five people), who walk the mapped footpaths to
 *    and from the streets, the car park, the bus stops and the shops; the Rail Trail carries riders, runners
 *    and walkers through; shops draw visitors only while they are open. Fewer people are about in the rain.
 */
final class Town {

    static final int RED = 0, GREEN = 1, AMBER = 2;
    // car-following (IDM). Chosen so a queue leaves a green light at about 1,800 cars an hour in each lane, as real ones do
    private static final float A_MAX = 1.9f, B_COMF = 2.2f, T_HEAD = 1.2f, S0 = 2.0f;
    private static final float FLOW_SCALE = 0.9f;        // cars are drawn a quarter over scale; this keeps queues about their real length
    private static final float PAX_SCALE = 5f;           // one figure for every five passengers
    private static final int MAX_CARS = 96, MAX_MEN = 54;
    static final byte WALK = 0, RUN = 1, BIKE = 2;
    static final byte G_GONE = 0, G_TRAIN = 1, G_BUS = 2, G_SHOP = 3, G_BAY = 4;
    static final int LOOKS = 24;

    final Board b;
    final Random rnd = new Random();        // (not private: the desktop test harness seeds it to make a run repeatable)
    private final Calendar cal = Calendar.getInstance();
    private final float[] at = new float[3];

    double now;                       // seconds (wall clock, with the preview shift)
    int dayType; float hour; int wm;  // weekday / Saturday / Sunday; hour of the day; minute of the week
    float wet = 0f;                   // 0 dry .. 1 pouring
    final float[] live = {1f, 1f, 1f, 1f, 1f};      // how busy each measured approach is against normal, from live travel times
    boolean liveFresh = false;

    // ------------------------------------------------------------------ signals
    // One controller runs the staggered pair of junctions the way such pairs are run, so that the short stretch of
    // High Street between them never fills up:
    //   A  High Street through both junctions
    //   B  Park Road's east leg out at the northern junction, with the southbound lanes between the two still
    //      green at the southern one (what turns south is carried straight through)
    //   C  Park Road's west leg and Market Street out at the southern junction, with the northbound lanes between
    //      the two still green at the northern one
    //   W  only when someone has pressed a button: everything held, and people walk across High Street.
    private static final int PH_A = 0, PH_W = 1, PH_B = 2, PH_C = 3;
    private static final float AMBER_S = 3.5f, CLEAR_S = 2f, WALK_S = 15f;
    private int phase = PH_A; private float phaseT = 0f; private final float[] green = {40f, WALK_S, 20f, 20f};
    private boolean walkNext = false;

    private void signals(float dt) {
        boolean peak = dayType == 0 && ((hour >= 7f && hour < 9.5f) || (hour >= 15f && hour < 19f));
        float cycle = peak ? 120f : (hour >= 6f && hour < 21f) ? 92f : 70f, g = cycle - 3f * (AMBER_S + CLEAR_S);
        split();
        green[PH_A] = share[0] * g; green[PH_B] = share[1] * g; green[PH_C] = share[2] * g;
        phaseT += dt;
        if (phase == PH_A && phaseT >= green[PH_A] && !walkNext) {                          // settle, as A ends, whether a walk comes next
            for (int x = 0; x < asked.length; x++) if (asked[x] > 0 && b.cross[x].ph == 'X') walkNext = true;
        }
        float len = green[phase] + (phase == PH_W ? CLEAR_S + 2f : AMBER_S + CLEAR_S);
        if (phaseT >= len) {
            phaseT -= len;
            if (phase == PH_A) { phase = walkNext ? PH_W : PH_B; walkNext = false; }
            else phase = phase == PH_W ? PH_B : phase == PH_B ? PH_C : PH_A;
        }
    }
    private final float[] share = {0.47f, 0.18f, 0.35f}; private int shareKey = -1;
    /**
     * How the green time is shared between the three phases. The real controller (SCATS) re-balances it to the traffic
     * every cycle; here it follows the counts for this quarter of an hour, by the busiest lane each phase has to clear:
     * High Street has two lanes at the line but one behind them; Park Road's west leg one lane that widens at the
     * line; on its east leg more than half turn left round the slip lane and never see the lights.
     * Park Road's approach from the east is marked left|right (OpenStreetMap turn:lanes): one lane left only, one
     * right only, and about nine in ten turn left (to dog-leg south and then west), so the busiest lane carries most of it.
     */
    private void split() {
        int bin = Math.min(95, (int) (hour * 4f)), key = dayType * 100 + bin;
        if (key == shareKey) return;
        shareKey = key;
        float[] q = new float[Board.APPROACH.length];                         // 0 hs_n, 1 hs_s, 2 pr_e, 3 pr_w, 4 ms_w
        for (int k = 0; k < q.length; k++) for (int d = -1; d <= 1; d++) q[k] += b.flowQ[dayType][k][(bin + d + 96) % 96] / 3f;
        float a = Math.max(q[0], q[1]) / 1.5f, bb = B_LANE * q[3], c = C_GAIN * Math.max(q[2] / 1.4f, q[4]), sum = a + bb + c;
        if (sum < 25f) { share[0] = 0.47f; share[1] = 0.18f; share[2] = 0.35f; return; }       // the small hours: too few to tell, the day's average
        float sa = Math.max(0.36f, a / sum), sb = Math.max(0.15f, bb / sum), sc = Math.max(0.2f, c / sum), n = sa + sb + sc;
        share[0] = sa / n; share[1] = sb / n; share[2] = sc / n;
    }
    /** Put the controller where a real one would be at this time of day (the board has just been opened). */
    private void signalsAt(double t) {
        float cyc = green[PH_A] + green[PH_B] + green[PH_C] + 3f * (AMBER_S + CLEAR_S), tau = (float) (t % cyc);
        phase = PH_A; phaseT = tau; walkNext = false;
        for (int p : new int[]{PH_A, PH_B, PH_C}) { float len = green[p] + AMBER_S + CLEAR_S; if (phaseT < len) { phase = p; break; } phaseT -= len; }
    }
    private int light(int p) { return phase != p ? RED : phaseT < green[p] ? GREEN : phaseT < green[p] + AMBER_S ? AMBER : RED; }

    /** The light at a stop line of this kind ('A', 'B', 'C', or 'S' / 'N' for the lanes between the two junctions). */
    int state(char ph) {
        switch (ph) {
            case 'A': return light(PH_A);
            case 'B': return light(PH_B);
            case 'C': return light(PH_C);
            case 'D': return phase == PH_C && phaseT < LATE * green[PH_C] ? RED : light(PH_C);       // a late start (see below)
            case 'E': return phase == PH_A && phaseT < LATE2 * green[PH_A] ? RED : light(PH_A);      // likewise
            case 'S': if (phase == PH_A && !walkNext) return GREEN; return phase == PH_A ? light(PH_A) : light(PH_B);         // A runs on into B
            case 'N': if (phase == PH_C) return GREEN; return light(PH_A);                                                    // C runs on into A
            default: return RED;
        }
    }
    /** May someone start across this signalled crossing now? */
    boolean walk(Board.Cross x) {
        float need = x.len / 1.25f + 1.5f;
        if (x.ph == 'X') return phase == PH_W && WALK_S + CLEAR_S - phaseT > Math.min(need, WALK_S);
        return phase == PH_A && green[PH_A] - phaseT > need;
    }
    /** A pedestrian lantern: GREEN while people may start across; AMBER while those already on the crossing finish
     *  (the lantern shows a flashing red figure then); RED otherwise. */
    int walkState(Board.Cross x) {
        if (walk(x)) return GREEN;
        if (x.ph == 'X') return phase == PH_W ? AMBER : RED;
        return phase == PH_A && phaseT < green[PH_A] ? AMBER : RED;
    }
    /** Everything is held while people have the walk across High Street. */
    boolean allRed() { return phase == PH_W; }

    // ------------------------------------------------------------------ vehicles
    static final class Car {
        int seg, next = -1, colour; float s, v, len, v0f = 1f, wait, acc, a, c, hd, ang, alpha = 1f; boolean bus, dead;
        float latIn, latOut; int plan = -1; int ji = -1; final int uid = ++UID; StringBuilder log; Car lead; float lastGap; Car zBy; boolean zBody;       // (who it last gave way to at a junction patch, and whether that one was on it)       // (plan: the turn it will take out of a scrap of lane it has not reached yet)                               // on a turn: how far left of the path it starts and ends (its lane before, its lane after)
        StationView.Veh veh; Board.BusRoute route; int ri; boolean served; float dwell;
        float pull;                                        // a bus at its stop: 0 in the lane .. 1 in at the kerb
        byte file; float lat; int seg_was;                              // where the road is two lanes wide: 0 the kerb lane, 1 the centre lane; and how far across it has moved
        int from; float life, clear, segT, segS0; double stopAt;        // where it came in, how long it has been on the board, how long a clear run would have taken
    }
    private static int UID = 0;
    final ArrayList<Car> cars = new ArrayList<Car>();
    private ArrayList<Car>[] on;
    private int[][] sib, div, feed;       // turns into the same lane; turns out of the same lane; the turns that run into each lane
    private float[] vTurn;                // how fast each turn can be taken (99 where it is straight on)
    private float[] spawnIn; private int[] backlog; private boolean[] armed; private float stepDt = 0.04f;
    private boolean[] slip;              // lanes whose left turn is a slip lane round the corner (not held by the lights)
    private float[] lineCost; private int[] lineN; private double[] lineAt;      // per lane ending at signals: what its stop line has been costing
    private Car[] owner;               // whose turn it is to pull into each link, when two lanes feed one
    final int[] claim;                 // people on, or about to step onto, each crossing
    final int[] asked;                 // people waiting at each signalled crossing for the walk
    // how the traffic is getting on, per way in: cars through, the seconds they took, and what a clear run would have taken
    int[] statN, statAsked, statLost; float[] statTime, statClear;

    // ------------------------------------------------------------------ people
    static final class Man {
        byte type, goal; int[] path; int k; float t, len, v, side, a, c, z, hd, ph, alpha = 1f, hold;
        byte state;                    // 0 going, 1 held at a kerb, 2 waiting for a train or bus
        int look, held = -1, row = -1, bay = -1, at = -1; StationView.Veh veh; boolean dead, last, crossing, pressed;
        float la = Float.NaN, lc;      // where a last straight leg goes once the footpaths have been left (a parking bay), if anywhere
        float fa, fc, fz;              // where the leg in hand started from
    }
    final ArrayList<Man> men = new ArrayList<Man>();
    private static final class Later { double at; byte type, goal; int from, to, bay = -1, row = -1; StationView.Veh veh; float la = Float.NaN, lc; }
    private final ArrayList<Later> later = new ArrayList<Later>();
    private float trailIn = 4f, shopIn = 6f, streetIn = 9f;

    // ------------------------------------------------------------------ the car park
    boolean[] parked = new boolean[0]; int[] parkColour = new int[0]; float[] parkFade = new float[0];
    private int[] parkOrder = new int[0]; private float parkIn = 3f;
    int parkStamp = 0;                 // changes whenever a bay fills or empties

    @SuppressWarnings("unchecked")
    Town(Board board) {
        b = board;
        on = new ArrayList[b.seg.length];
        for (int i = 0; i < on.length; i++) on[i] = new ArrayList<Car>();
        div = new int[b.seg.length][]; feed = new int[b.seg.length][]; vTurn = new float[b.seg.length];
        for (int i = 0; i < b.seg.length; i++) {
            Board.Seg g = b.seg[i]; int n = 0, m = 0; vTurn[i] = 99f;
            for (int j = 0; j < b.seg.length; j++) {
                Board.Seg h = b.seg[j];
                if (j != i && g.link && h.link && h.from == g.from) n++;
                if (!g.link && h.link && h.next.length > 0 && h.next[0] == i) m++;
            }
            div[i] = new int[n]; feed[i] = new int[m]; n = 0; m = 0;
            for (int j = 0; j < b.seg.length; j++) {
                Board.Seg h = b.seg[j];
                if (j != i && g.link && h.link && h.from == g.from) div[i][n++] = j;
                if (!g.link && h.link && h.next.length > 0 && h.next[0] == i) feed[i][m++] = j;
            }
            if (g.link && g.turn != 'S' && g.a.length > 2) {              // a turn: no faster than its curve allows (3.2 m/s2 sideways, a brisk driver)
                int e = g.a.length - 1;
                double h0 = Math.atan2(g.c[1] - g.c[0], g.a[1] - g.a[0]), h1 = Math.atan2(g.c[e] - g.c[e - 1], g.a[e] - g.a[e - 1]);
                double d = Math.abs(Math.atan2(Math.sin(h1 - h0), Math.cos(h1 - h0)));
                vTurn[i] = (float) Math.max(TURN_MIN, Math.min(12.0, Math.sqrt(TURN_G * g.len / Math.max(0.25, d))));
            }
        }
        // Phase C serves the two side roads that face each other at the southern junction: Park Road's west leg, most of
        // whose traffic turns right across the other, and Market Street. Market Street is given a late start (its light
        // stays red for the first part of the phase), so the right turns get away unopposed, as a controller would do
        // for a heavy right turn. That it is done this way here is an assumption: the site's settings are not published.
        for (int i = 0; i < b.seg.length; i++) if (!b.seg[i].link && b.seg[i].ph == 'C' && b.seg[i].end == Board.END_SIGNALS && !b.seg[i].entry) b.seg[i].ph = 'D';
        // Likewise High Street southbound at the northern junction, in phase A: the right turn into Park Road's east
        // leg (the way Park Road's own traffic goes) is made from one lane across it, and gets the first seconds alone.
        for (int i = 0; i < b.seg.length; i++) if (!b.seg[i].link && b.seg[i].ph == 'A' && b.seg[i].end == Board.END_SIGNALS && !b.seg[i].entry) b.seg[i].ph = 'E';
        sib = new int[b.seg.length][];                                        // for each turn, the other turns that run into the same lane
        for (int i = 0; i < b.seg.length; i++) {
            int n = 0;
            if (b.seg[i].link && b.seg[i].next.length > 0) for (int j = 0; j < b.seg.length; j++) if (j != i && b.seg[j].link && b.seg[j].next.length > 0 && b.seg[j].next[0] == b.seg[i].next[0]) n++;
            sib[i] = new int[n]; n = 0;
            if (b.seg[i].link && b.seg[i].next.length > 0) for (int j = 0; j < b.seg.length; j++) if (j != i && b.seg[j].link && b.seg[j].next.length > 0 && b.seg[j].next[0] == b.seg[i].next[0]) sib[i][n++] = j;
        }
        spawnIn = new float[b.seg.length]; backlog = new int[b.seg.length]; armed = new boolean[b.seg.length]; owner = new Car[b.seg.length];
        lineCost = new float[b.seg.length]; lineN = new int[b.seg.length]; lineAt = new double[b.seg.length];
        slip = new boolean[b.seg.length];
        for (int i = 0; i < b.nLane; i++) for (int q = 0; q < b.seg[i].next.length; q++) {
            Board.Seg link = b.seg[b.seg[i].next[q]], to = b.seg[link.next[0]];
            if (link.turn == 'L' && to.inner && to.end == Board.END_GIVEWAY) slip[i] = true;
        }
        statN = new int[b.seg.length]; statAsked = new int[b.seg.length]; statLost = new int[b.seg.length]; statTime = new float[b.seg.length]; statClear = new float[b.seg.length];
        claim = new int[b.cross.length]; asked = new int[b.cross.length];
        int n = b.stA.length;
        parked = new boolean[n]; parkColour = new int[n]; parkFade = new float[n]; parkOrder = new int[n];
    }

    // ------------------------------------------------------------------ time, and how busy things are

    private void clock(long nowMs) {
        now = nowMs / 1000.0;
        cal.setTimeInMillis(nowMs);
        int dow = cal.get(Calendar.DAY_OF_WEEK);
        dayType = dow == Calendar.SATURDAY ? 1 : dow == Calendar.SUNDAY ? 2 : 0;
        hour = cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60f + cal.get(Calendar.SECOND) / 3600f;
        wm = Board.weekMinute(cal);
    }

    /** Vehicles a second arriving on a lane right now (measured approaches by their own counts, side streets by a share). */
    private float arrivals(int seg) {
        int bin = Math.min(95, (int) (hour * 4f));
        for (int k = 0; k < b.flowSeg.length; k++) if (b.flowSeg[k] == seg) return b.flowQ[dayType][k][bin] / 900f * FLOW_SCALE * live[k];
        float all = 0f, day = 0f;
        for (int k = 0; k < b.flowSeg.length; k++) { all += b.flowQ[dayType][k][bin]; for (int i = 0; i < 96; i += 4) day += b.flowQ[dayType][k][i] * 4f; }
        return day <= 0f ? 0f : b.minorPerDay * (all / day) / 900f * FLOW_SCALE;
    }
    /** How many of the bays are taken at this hour: a commuter car park on weekdays, a quiet one otherwise. */
    private float parkShare() {
        float h = hour;
        if (dayType == 0) {
            if (h < 5.5f) return 0.05f;
            if (h < 9.25f) return 0.05f + 0.88f * smooth((h - 5.5f) / 3.75f);
            if (h < 15f) return 0.93f - 0.05f * (h - 9.25f) / 5.75f;
            if (h < 19.75f) return 0.88f - 0.74f * smooth((h - 15f) / 4.75f);
            return Math.max(0.05f, 0.14f - 0.09f * (h - 19.75f) / 4.25f);
        }
        float top = dayType == 1 ? 0.42f : 0.30f;
        if (h < 7f) return 0.05f;
        if (h < 12f) return 0.05f + (top - 0.05f) * smooth((h - 7f) / 5f);
        if (h < 21f) return top - (top - 0.07f) * smooth((h - 12f) / 9f);
        return 0.06f;
    }
    private static float smooth(float t) { t = t < 0 ? 0 : t > 1 ? 1 : t; return t * t * (3f - 2f * t); }
    /** How many people an hour of each kind use the trail (riders, runners, walkers), from typical trail-counter days. */
    private float trailRate(int type) {
        float h = hour, k;
        if (type == BIKE) k = dayType == 0 ? 0.25f + 1.9f * bump(h, 7.4f, 1.1f) + 1.7f * bump(h, 17.3f, 1.3f) + 0.5f * bump(h, 12.5f, 3f) : 0.2f + 1.9f * bump(h, 10f, 2.2f) + 0.7f * bump(h, 15.5f, 2.5f);
        else if (type == RUN) k = 0.1f + 1.6f * bump(h, 6.8f, 1.1f) + 1.3f * bump(h, 18.2f, 1.4f) + (dayType == 0 ? 0.2f : 1.0f * bump(h, 9.5f, 1.8f));
        else k = 0.15f + 1.0f * bump(h, 8.3f, 1.4f) + 1.0f * bump(h, 17.3f, 1.8f) + 0.9f * bump(h, 12.5f, 3.2f);
        if (h < 5f || h > 22.5f) k *= 0.15f;
        float perHour = (type == BIKE ? 34f : type == RUN ? 14f : 30f) * k;
        return perHour * (1f - (type == WALK ? 0.55f : 0.75f) * wet);
    }
    private static float bump(float h, float mid, float wide) { float d = (h - mid) / wide; return (float) Math.exp(-d * d); }

    // ------------------------------------------------------------------ starting up

    /** Empty everything and run the place forward so the board opens on streets already in use. */
    void reset(long nowMs, ArrayList<StationView.Veh> vehs) {
        cars.clear(); men.clear(); later.clear();
        for (ArrayList<Car> l : on) l.clear();
        java.util.Arrays.fill(claim, 0); java.util.Arrays.fill(asked, 0); java.util.Arrays.fill(backlog, 0); java.util.Arrays.fill(owner, null);
        for (StationView.Veh v : vehs) { v.car = null; v.pax = false; v.riders = false; v.sent = false; }
        firstOpen = true;
        clock(nowMs - 75000L);
        signals(0f); signalsAt(now);
        for (int i = 0; i < spawnIn.length; i++) { spawnIn[i] = rnd.nextFloat() * 6f; armed[i] = false; lineN[i] = 0; }
        // the car park: the same bays fill in the same order all day, nearest the station first
        Random pr = new Random(cal.get(Calendar.DAY_OF_YEAR) * 31L + 7);
        int n = parked.length; final float[] key = new float[n]; Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) { idx[i] = i; key[i] = Math.abs(b.stA[i] - 5f) + pr.nextFloat() * 90f; parkColour[i] = paint(pr); }
        java.util.Arrays.sort(idx, new java.util.Comparator<Integer>() { public int compare(Integer x, Integer y) { return Float.compare(key[x], key[y]); } });
        int want = Math.round(parkShare() * n);
        for (int i = 0; i < n; i++) { parkOrder[i] = idx[i]; parked[idx[i]] = i < want; parkFade[idx[i]] = i < want ? 1f : 0f; }
        parkStamp++;
        long t = nowMs - 75000L;
        for (int i = 0; i < 300; i++) { t += 250; step(0.25f, t, vehs); }
    }

    // ------------------------------------------------------------------ one step

    void step(float dt, long nowMs, ArrayList<StationView.Veh> vehs) {
        clock(nowMs);
        signals(dt);
        traffic(dt, vehs);
        people(dt, vehs);
        parking(dt);
    }

    // ------------------------------------------------------------------ traffic

    private void traffic(float dt, ArrayList<StationView.Veh> vehs) {
        stepDt = dt;
        // --- arrivals
        for (int e = 0; e < b.nLane; e++) {
            Board.Seg s = b.seg[e];
            if (!s.entry) continue;
            spawnIn[e] -= dt;
            if (spawnIn[e] > 0f && backlog[e] == 0) continue;
            if (spawnIn[e] <= 0f) {                                           // arrivals are random (Poisson) at the measured rate
                if (armed[e]) { statAsked[e]++; if (backlog[e] >= 6) statLost[e]++; backlog[e] = Math.min(6, backlog[e] + 1); }
                float lam = arrivals(e), wait = lam < 1e-6f ? 1e9f : (float) (-Math.log(1.0 - rnd.nextFloat() * 0.999) / lam);
                armed[e] = wait <= 60f; spawnIn[e] = Math.min(60f, wait);       // look again within a minute: the rate moves with the clock
            }
            if (backlog[e] > 0 && cars.size() < MAX_CARS && room(e, b.auto.len)) {
                backlog[e]--;
                Car c = new Car(); c.len = b.auto.len; c.colour = paint(rnd); c.v0f = 0.9f + rnd.nextFloat() * 0.2f;
                c.from = e; enter(c, e, 0.6f); c.v = Math.min(s.v * c.v0f, lead(c) * 0.6f);
                cars.add(c);
            }
        }
        buses(vehs);
        // --- every driver decides
        junction();
        for (int i = 0; i < cars.size(); i++) drive(cars.get(i));
        // --- and moves
        for (int i = cars.size() - 1; i >= 0; i--) {
            Car c = cars.get(i);
            c.v = Math.max(0f, c.v + c.acc * dt);
            c.s += c.v * dt;
            c.wait = c.v < 0.4f ? c.wait + dt : 0f;
            Board.Seg s = b.seg[c.seg];
            c.life += dt; c.segT += dt; c.clear += c.v * dt / Math.max(1f, s.v);
            while (!c.dead && c.s > s.len) {
                on[c.seg].remove(c);
                if (!c.bus && !s.link && s.end == Board.END_SIGNALS && c.segS0 < 4f) {      // what this stop line cost it
                    float lost = Math.max(0f, c.segT - s.len / Math.max(1f, s.v));
                    lineCost[c.seg] = lineN[c.seg] == 0 ? lost : lineCost[c.seg] * 0.8f + lost * 0.2f;
                    lineN[c.seg]++; lineAt[c.seg] = now;
                }
                if (c.next < 0) { c.dead = true; break; }
                float over = c.s - s.len;
                enter(c, c.next, over);
                s = b.seg[c.seg];
            }
            if (c.dead) {
                if (c.veh != null) c.veh.car = null;
                if (!c.bus) { statN[c.from]++; statTime[c.from] += c.life; statClear[c.from] += c.clear; }
                if (DEBUG_LOG && c.life > 240f && !c.bus) System.out.println("   slow from L" + b.seg[c.from].id + " life " + (int) c.life + ": " + c.log);
                cars.remove(i); continue;
            }
            place(c);
        }
        // where the road is two lanes wide one lane passes the other: keep every lane's list front to back
        for (int g = 0; g < on.length; g++) {
            ArrayList<Car> l = on[g];
            for (int i = 1; i < l.size(); i++) {
                Car c = l.get(i); int j = i;
                while (j > 0 && l.get(j - 1).s < c.s) { l.set(j, l.get(j - 1)); j--; }
                if (j != i) l.set(j, c);
            }
        }
    }

    /** A car colour, in about the proportions cars come in (the sheet has white, silver, dark grey, red, blue). */
    private int paint(Random r) {
        float u = r.nextFloat(); int k = u < 0.34f ? 0 : u < 0.60f ? 1 : u < 0.84f ? 2 : u < 0.91f ? 3 : 4;
        return Math.min(k, Math.max(0, b.auto.colours - 1));
    }

    /** Is there space to put a vehicle down at the start of this lane? (Looks on through the short lanes and links ahead.) */
    private boolean room(int seg, float len) {
        float dist = 0f;
        for (int hop = 0; hop < 6 && seg >= 0 && dist < 26f; hop++) {
            ArrayList<Car> l = on[seg];
            if (!l.isEmpty()) { Car last = l.get(l.size() - 1); return dist + last.s - last.len > len * 0.5f + 5f; }
            Board.Seg sg = b.seg[seg];
            dist += sg.len;
            int nx = -1;
            for (int q = 0; q < sg.next.length && nx < 0; q++) if (sg.link || b.seg[sg.next[q]].turn == 'S') nx = sg.next[q];
            seg = nx >= 0 ? nx : sg.next.length > 0 ? sg.next[0] : -1;
        }
        return true;
    }

    /** Put a car onto a lane or link, and settle where it goes after that. */
    private void enter(Car c, int seg, float s) {
        Board.Seg sg = b.seg[seg];
        if (DEBUG_LOG) { if (c.log == null) c.log = new StringBuilder(); c.log.append(b.seg[seg].link ? "t" + b.seg[b.seg[seg].from].id + ">" + b.seg[b.seg[seg].next[0]].id : "L" + b.seg[seg].id).append('@').append((int) c.life).append(' '); }
        c.seg_was = c.seg;
        boolean keep = c.life > 0f && b.seg[c.seg].two > 0f && sg.wide(0f);          // straight through from two lanes into two lanes: stay put
        boolean merge = keep && !sg.link && sg.two != Board.Seg.FULL;             // ...which then merge into one
        c.seg = seg; c.s = s; c.segT = 0f; c.segS0 = s;
        ArrayList<Car> l = on[seg];
        int at = l.size();
        while (at > 0 && l.get(at - 1).s < s) at--;             // front first
        l.add(at, c);
        if (sg.link) c.next = sg.next[0];
        else if (sg.next.length == 0) c.next = -1;
        else {
            c.next = -1;
            if (c.route != null) {                               // a bus keeps to its route
                while (c.ri < c.route.segs.length && c.route.segs[c.ri] != seg) c.ri++;
                c.next = c.ri + 1 < c.route.segs.length ? c.route.segs[c.ri + 1] : -1;
            }
            if (c.next < 0 && c.plan >= 0) for (int q = 0; q < sg.next.length; q++) if (sg.next[q] == c.plan) c.next = c.plan;      // as it had planned
            if (c.next < 0) {
                float r = rnd.nextFloat(), acc = 0f; c.next = sg.next[sg.next.length - 1];
                for (int q = 0; q < sg.next.length; q++) { acc += sg.nextP[q]; if (r < acc) { c.next = sg.next[q]; break; } }
            }
            c.plan = -1;
        }
        // Where the way ahead runs through a scrap of lane a few metres long (the map draws some junctions that way),
        // settle now which way it will go from there, so that it looks along its own path and not just straight on.
        if (c.next >= 0 && c.route == null) {
            Board.Seg nx = b.seg[c.next]; int lane = nx.link ? nx.next[0] : -1;
            if (lane >= 0 && b.seg[lane].len < 14f && b.seg[lane].next.length > 0 && c.plan < 0) {
                Board.Seg d = b.seg[lane]; float r = rnd.nextFloat(), acc = 0f; c.plan = d.next[d.next.length - 1];
                for (int q = 0; q < d.next.length; q++) { acc += d.nextP[q]; if (r < acc) { c.plan = d.next[q]; break; } }
            }
        }
        if (merge) { /* stays in its lane until the two run together */ }
        else if (sg.link) {
            // A turn starts where the car is (in its own lane of the road it is leaving) and ends in the lane it will be
            // in: two cars side by side at the line never swing through each other.
            Board.Seg fr = b.seg[sg.from]; c.latIn = fr.wide(fr.len) ? side(c.file) : 0f;
            if (sg.two <= 0f) c.file = (byte) (b.seg[sg.next[0]].wide(0f) ? pick(sg, c) : 0);       // a turn out into two lanes: settle now which one
            c.latOut = b.seg[sg.next[0]].wide(0f) ? side(c.file) : 0f;
        } else if (sg.wide(0f) && c.life > 0f && b.seg[c.seg_was].link) {
            // in the lane it came out in; move over for the next turn if there is nobody alongside
            char turn = turnOf(c); int want = turn == 'L' || c.bus ? 0 : turn == 'R' || slip[seg] ? 1 : c.file;
            if (want != c.file) { Car o = tail(seg, want); if ((o == null || o.s - o.len > s + 3f) && beside(c, l, want)) c.file = (byte) want; }
        } else if (sg.two <= 0f) c.file = 0;
        else {                                                   // which lane: the centre one to turn right, the kerb one to turn left or for a bus
            char turn = turnOf(c);
            if (c.bus || turn == 'L') c.file = 0;
            else if (turn == 'R' || slip[seg]) c.file = 1;                    // (beside a slip lane, the kerb lane is for the left turn alone)
            else c.file = (byte) (queued(seg, 0) <= queued(seg, 1) + 2 * turners(seg) + 1 ? 0 : 1);       // straight on: the shorter queue, counting anyone who will turn right as three
        }
    }
    /**
     * The lane a vehicle about to take this link will come out in, where the road beyond is two lanes wide: out of
     * two lanes, the one it is already in (kerb lane to kerb lane, centre to centre); out of one, the nearer.
     */
    private int pick(Board.Seg link, Car c) {
        int to = link.next[0]; Board.Seg from = b.seg[link.from];
        if (link.two > 0f || from.wide(from.len)) return c.file;
        return link.turn == 'R' ? 1 : link.turn == 'L' || c.bus ? 0 : queued(to, 0) <= queued(to, 1) + 1 ? 0 : 1;
    }
    /** How far left of the lane's line each of two lanes runs: the kerb lane 3 m, the centre lane on it. */
    private static float side(int file) { return file == 0 ? 3.0f : -0.1f; }
    /** Which way a car turns next: at the end of its lane or, where it goes straight on into a scrap of lane inside a
     *  junction, the turn it has planned out of that. */
    private char turnOf(Car c) {
        if (c.next < 0) return 'S';
        char t = b.seg[c.next].turn;
        if (!X_PLAN || t != 'S' || c.plan < 0) return t;
        Board.Seg pl = b.seg[c.plan];
        return DUAL && pl.turn != 'S' && b.seg[pl.from].wide(b.seg[pl.from].len) && b.seg[pl.next[0]].wide(0f) ? 'S' : pl.turn;      // (every turn on the map is one lane wide: taken from its own lane)
    }
    private int turners(int seg) {
        int n = 0; ArrayList<Car> l = on[seg];
        for (int q = 0; q < l.size(); q++) { Car o = l.get(q); if (o.file == 1 && turnOf(o) == 'R') n++; }
        return n;
    }
    private boolean turning(int seg) {
        ArrayList<Car> l = on[seg];
        for (int q = 0; q < l.size(); q++) { Car o = l.get(q); if (o.file == 1 && turnOf(o) == 'R') return true; }
        return false;
    }
    private int queued(int seg, int file) {
        int n = 0; ArrayList<Car> l = on[seg]; Board.Seg sg = b.seg[seg];
        for (int q = 0; q < l.size(); q++) { Car o = l.get(q); if (o.file == file && sg.wide(o.s)) n++; }
        return n;
    }
    /** The vehicle a car has to follow on its own lane (the next one ahead that is not in the other lane), or null. */
    private Car ahead(Car c, ArrayList<Car> l, int i, Board.Seg sg) {
        boolean merging = sg.twoIn > 0f && c.s > sg.twoIn - 26f;   // two lanes running into one: whoever is in front goes first (settled in good time)
        for (int q = i - 1; q >= 0; q--) {
            Car o = l.get(q);
            if (o.pull > 0.8f && !sg.wide(o.s)) continue;        // a bus standing in at the kerb (on a two-lane road it stands in the kerb lane)
            if (X_TRACK && sg.link) {                            // on a turn: in the way if, where its tail is, the two paths are less than a car apart
                float at = Math.max(0f, o.s - o.len);
                if (Math.abs(latOn(sg.len, o.latIn, o.latOut, at) - latOn(sg.len, c.latIn, c.latOut, at)) > 1.6f
                        && Math.abs(latOn(sg.len, o.latIn, o.latOut, o.s) - latOn(sg.len, c.latIn, c.latOut, o.s)) > 1.6f) continue;
                return o;
            }
            if (o.file != c.file && sg.wide(o.s) && !(merging && o.s < sg.twoIn + 1f) && Math.abs(o.lat - c.lat) > 2.1f) continue;      // (another lane: unless either has already moved across)
            return o;
        }
        return null;
    }
    /** Is there room to move over into the other lane: nobody alongside, nobody closing from behind (two seconds'
     *  worth of the difference in speed), and, near the start of the lane, nobody about to come round a turn into it? */
    private boolean beside(Car c, ArrayList<Car> l, int file) {
        for (int q = 0; q < l.size(); q++) {
            Car o = l.get(q);
            if (o == c || o.file != file) continue;
            float behind = c.s - c.len - o.s;                                // how far its nose is behind my tail
            if (o.s - o.len < c.s + 2.5f + Math.max(0f, c.v - o.v) * 2f && behind < 2.5f + Math.max(0f, o.v - c.v) * 2f) return false;      // room ahead to slow down in, room behind for it to
        }
        Board.Seg me = b.seg[c.seg];
        if (!me.link && me.len - c.s < 8f) {                                  // someone who has started a turn out of that lane, tail still here
            for (int k = 0; k < me.next.length; k++) {
                ArrayList<Car> ol = on[me.next[k]];
                for (int q = 0; q < ol.size(); q++) {
                    Car o = ol.get(q);
                    if (o.s - o.len < 0.5f && Math.abs(o.latIn - side(file)) < 1.5f && me.len + o.s - o.len < c.s + 2.5f) return false;
                }
            }
        }
        if (c.s - c.len < 14f && !b.seg[c.seg].link) {
            for (int k = 0; k < feed[c.seg].length; k++) {
                int u = feed[c.seg][k]; ArrayList<Car> ul = on[u];
                for (int q = 0; q < ul.size(); q++) {
                    Car o = ul.get(q);
                    if (o.file != file && b.seg[c.seg].wide(0f)) continue;
                    float behind = c.s - c.len + b.seg[u].len - o.s;
                    if (behind < 2.5f + Math.max(0f, o.v - c.v) * 2f) return false;
                }
            }
        }
        return true;
    }
    /** The last vehicle on a lane or link that someone arriving in `file` would come up behind, or null. */
    private Car tail(int seg, int file) {
        ArrayList<Car> l = on[seg]; Board.Seg sg = b.seg[seg]; boolean wide = sg.wide(0f);
        for (int q = l.size() - 1; q >= 0; q--) {
            Car o = l.get(q);
            if ((o.pull > 0.8f && !sg.wide(o.s)) || (wide && o.file != file)) continue;
            return o;
        }
        return null;
    }

    /** The last vehicle on a turn that someone coming off the lane before it, in `file`, would come up behind: one
     *  that left from the same lane and whose tail has not yet swung clear, or one bound for the same lane. */
    private Car tailOn(int link, int file, Board.Seg unused) {
        ArrayList<Car> l = on[link]; Board.Seg k = b.seg[link], fr = b.seg[k.from], to = b.seg[k.next[0]];
        float in = fr.wide(fr.len) ? side(file) : 0f; boolean wideOut = to.wide(0f);
        boolean wideIn = fr.wide(fr.len);
        for (int q = l.size() - 1; q >= 0; q--) {
            Car o = l.get(q);
            if (!wideIn || Math.abs(o.latIn - in) < 1.5f || !wideOut) return o;      // left from my lane, or bound for the one lane there is
        }
        return null;
    }

    /** Clear road ahead of a car that has just been put down (metres per second it can safely be doing). */
    private float lead(Car c) {
        ArrayList<Car> l = on[c.seg];
        Car f = ahead(c, l, l.indexOf(c), b.seg[c.seg]);
        return f == null ? 99f : Math.max(0f, (f.s - f.len - c.s - S0) / T_HEAD);
    }

    private float idm(Car c, float v0, float gap, float dv) {
        float a = c.bus ? 1.0f : A_MAX, bb = c.bus ? 1.5f : B_COMF, th = c.bus ? 1.6f : T_HEAD;
        float star = S0 + Math.max(0f, c.v * th + c.v * dv / (2f * (float) Math.sqrt(a * bb)));
        float r = c.v / Math.max(0.5f, v0), free = 1f - r * r * r * r;
        float inter = gap > 0.1f ? (star / gap) * (star / gap) : 60f;
        float acc = a * (free - inter);
        return acc < -6f ? -6f : acc;
    }

    private void drive(Car c) {
        Board.Seg s = b.seg[c.seg];
        float v0 = s.v * c.v0f;
        if (c.bus) v0 = Math.min(v0, 11.8f);
        // humps and raised crossings
        for (int q = 0; q < s.markS.length; q++) {
            float d = s.markS[q] - c.s;
            if (s.markK[q] == Board.M_HUMP && d > -c.len && d < 9f) v0 = Math.min(v0, 5.2f);
        }
        float gap = 1e6f, dv = 0f;
        // --- whoever is ahead
        ArrayList<Car> l = on[c.seg]; int i = l.indexOf(c);
        Car lead = ahead(c, l, i, s);
        if (lead != null) { gap = lead.s - lead.len - c.s; dv = c.v - lead.v; }
        else {
            float dist = s.len - c.s; int n = c.next, file = c.file; Board.Seg from = s;
            for (int hop = 0; hop < 9 && n >= 0 && dist < 70f; hop++) {            // (the map breaks some stretches into pieces a few metres long)
                from = b.seg[n];
                boolean hit = false;
                if (b.seg[n].link && div[n].length > 0) {                      // someone taking another turn out of the same lane, still across my way
                    Board.Seg fl = b.seg[b.seg[n].from]; float mine = fl.wide(fl.len) ? side(file) : 0f;
                    for (int k = 0; k < div[n].length; k++) {
                        ArrayList<Car> ol = on[div[n][k]];
                        for (int q = 0; q < ol.size(); q++) {
                            Car o = ol.get(q);
                            if (Math.abs(o.latIn - mine) > 1.5f || o.s - o.len > 7.5f) continue;
                            float g = dist + o.s - o.len;
                            if (g < gap) { gap = Math.max(0.05f, g); dv = c.v - o.v; hit = true; }
                        }
                    }
                }
                Car f = X_TRACK && b.seg[n].link ? tailOn(n, file, null) : tail(n, file);
                if (f != null) {
                    float g = dist + f.s - f.len;
                    // coming round a corner onto a lane whose last car has not yet drawn clear of the corner: its tail
                    // is still in the junction, across the end of my turn, so stop short of it
                    if (!b.seg[n].link && f.s - f.len < 1.5f && (s.link ? s.turn != 'S' : c.next >= 0 && b.seg[c.next].turn != 'S')) g -= 4.5f;
                    if (g < gap) { gap = g; dv = c.v - f.v; }
                    break;
                }
                if (hit) break;
                dist += b.seg[n].len;
                Board.Seg nx = b.seg[n];
                if (nx.link) n = nx.next[0];
                else if (nx.len < 14f && nx.next.length > 0) {                // a scrap of lane: look on along its own way, or straight ahead
                    int straight = nx.next[0];
                    for (int q = 0; q < nx.next.length; q++) if (b.seg[nx.next[q]].turn == 'S') straight = nx.next[q];
                    for (int q = 0; q < nx.next.length; q++) if (nx.next[q] == c.plan) straight = c.plan;
                    if (c.route != null) for (int q = c.ri; q + 1 < c.route.segs.length; q++) if (c.route.segs[q] == n) { straight = c.route.segs[q + 1]; break; }
                    n = straight;
                } else n = -1;
            }
        }
        // someone just ahead who is taking a different turn out of the same lane: the two paths lie on top of each other
        // for the first few metres
        { int lk = s.link ? c.seg : -1;
          if (lk >= 0) {
            float base = -c.s, mine = c.latIn;
            for (int k = 0; k < div[lk].length; k++) {
                ArrayList<Car> ol = on[div[lk][k]];
                for (int q = 0; q < ol.size(); q++) {
                    Car o = ol.get(q);
                    if (Math.abs(o.latIn - mine) > 1.5f || o.s - o.len > 7.5f) continue;
                    float g = base + o.s - o.len;
                    if (g > -o.len && g < gap) { gap = Math.max(0.05f, g); dv = c.v - o.v; }
                }
            }
          } }
        if (s.link && s.next.length > 0) {
            int to = s.next[0]; boolean twoOut = b.seg[to].wide(0f); float rc = s.len - c.s;
            for (int k = 0; k < sib[c.seg].length; k++) {
                ArrayList<Car> ol = on[sib[c.seg][k]]; float ml = b.seg[sib[c.seg][k]].len;
                for (int q = 0; q < ol.size(); q++) {
                    Car o = ol.get(q);
                    if (twoOut && o.file != c.file) continue;                // each into its own lane
                    float ro = ml - o.s;
                    if (ro > rc + 0.01f || (Math.abs(ro - rc) <= 0.01f && System.identityHashCode(o) > System.identityHashCode(c))) continue;
                    float g = rc - ro - o.len;
                    if (g < gap) { gap = Math.max(0.05f, g); dv = c.v - o.v; }
                }
            }
        }
        if (!c.bus && !s.link && s.wide(c.s)) {                              // a bus turning out of the next lane swings wide: stay behind it
            for (int q = 0; q < l.size(); q++) {
                Car o = l.get(q);
                if (!o.bus || o.file == c.file || o.s < c.s - 2f || o.next < 0 || b.seg[o.next].turn == 'S' || s.len - o.s > 30f) continue;
                float g = o.s - o.len - c.s;
                if (g < gap) { gap = Math.max(0.05f, g); dv = c.v - o.v; }
            }
            for (int k = 0; k < s.next.length; k++) {
                ArrayList<Car> ol = on[s.next[k]];
                for (int q = 0; q < ol.size(); q++) {
                    Car o = ol.get(q);
                    if (!o.bus || o.s - o.len > 3f) continue;
                    float g = s.len - c.s + o.s - o.len;
                    if (g < gap) { gap = Math.max(0.05f, g); dv = c.v - o.v; }
                }
            }
        }
        if (!s.link && !c.bus && c.next >= 0 && s.wide(c.s)) {               // two lanes: get into the right one for the turn ahead
            char turn = turnOf(c); int want = turn == 'L' ? 0 : turn == 'R' || slip[c.seg] ? 1 : c.file;
            if (turn == 'S' && !slip[c.seg] && c.file == 1 && lead != null && lead.v < 0.5f && turnOf(lead) == 'R') want = 0;       // out from behind a right-turner
            if (turn != 'L' && c.file == 0 && lead != null && lead.bus && lead.pull > 0.5f && !lead.served) want = 1;       // out round a bus at its stop
            if (want != c.file && beside(c, l, want)) {
                c.file = (byte) want;
                lead = ahead(c, l, i, s); gap = 1e6f; dv = 0f;
                if (lead != null) { gap = lead.s - lead.len - c.s; dv = c.v - lead.v; }
            }
        }
        if (!s.link && !c.bus && c.next >= 0 && s.wide(c.s) && s.len - c.s < 14f) {      // at the line in the wrong lane, and nobody let it across:
            char turn = turnOf(c);                                           // it goes the way its lane goes (and does not sit there blocking it)
            char must = turn == 'R' && c.file == 0 ? 'S' : turn == 'L' && c.file == 1 ? 'S' : turn == 'S' && c.file == 0 && slip[c.seg] ? 'L' : 0;
            if (must != 0 && b.seg[c.next].turn == 'S' && c.plan >= 0) {       // the turn was to be made just beyond: straight on there instead
                Board.Seg d = b.seg[b.seg[c.next].next[0]];
                for (int q = 0; q < d.next.length; q++) if (b.seg[d.next[q]].turn == must) { c.plan = d.next[q]; break; }
            } else
            for (int q = 0; must != 0 && q < s.next.length; q++) if (b.seg[s.next[q]].turn == must) { c.next = s.next[q]; break; }
        }
        // --- the junction rule (see zone()): never into the patch of road where this path meets another while someone
        // is on it, and give way for it by the road rules
        float zstop = 1e6f; c.zBy = null;
        if (X_ZONE && c.ji >= 0 && c.wait < ESCAPE + 10f) {
            int L = jLink[c.ji], code = jCode[c.ji], myRank = rank(L); float f = jFront[c.ji], lenL = b.seg[L].len;
            float waitAt = b.seg[L].hold >= 0f ? holdAt(L) : -0.4f;
            for (int k = 0; k < nj; k++) {
                if (k == c.ji) continue;
                Car o = jCar[k]; int M = jLink[k];
                if (M == L) continue;
                // out of the same lane in the same file: one is simply behind the other, which following takes care of
                // (the patch there is the stretch where both are still in that lane)
                if (b.seg[M].from == b.seg[L].from && jCode[k] / 3 == code / 3) continue;
                float[] z = zone(L, code, M, jCode[k]);
                if (z.length == 0 || f > z[0]) continue;                     // no meeting; or my front is already there: the patch is mine
                float fo = jFront[k], lenM = b.seg[M].len;
                if (fo - o.len >= z[3]) continue;                            // it is through
                float dz = z[0] - f;
                boolean merge = b.seg[L].next[0] == b.seg[M].next[0] && code % 3 == jCode[k] % 3 && z[1] >= lenL - 1f && z[3] >= lenM - 1f;
                if (merge) {                                                 // two turns into one lane: whoever is nearer its end is the one in front
                    float rc = lenL - f, ro = lenM - fo;
                    boolean behind = ro < rc || (ro == rc && o.uid < c.uid);
                    if (rank(M) < myRank && fo < z[2]) behind = false;          // one that must give way to me, not yet where we join: it is not in front
                    if (fo > 0f && behind && (dz < 14f || fo > z[2])) {       // (only one that is on its turn: who goes first off the lanes is settled at the line)
                        float g = rc - ro - o.len;
                        if (g < gap) { gap = Math.max(0.05f, g); dv = c.v - o.v; }
                    }
                    if (behind || !X_STEM || rank(M) <= myRank) continue;    // (a car from a give-way line must also leave the others room: below)
                }
                boolean yield; float target = Math.max(0f, dz - 1.0f);
                if (fo > z[2]) yield = true;                                 // it is on the patch now
                else {
                    // Giving way is done from where a car waits: at the line, or (a right turn) at its place in the middle,
                    // which is short of every stream it gives way to. Once past that it is on its way and only keeps off
                    // patches that are taken.
                    if (f > waitAt + 0.4f) continue;
                    if (!X_ETA || !jGo[k] || c.wait > PATIENCE || rank(M) <= myRank) continue;      // only for those I must give way to (and not for ever: then it noses out, onto a clear patch only)
                    if (o.v < 0.3f && o.wait > 1f) continue;                 // standing: when it does move it will find me on the patch, and wait
                    float eo = eta(o.v, z[2] - fo), lo = eta(o.v, z[3] - fo + o.len);       // when it gets there, and when it is clear
                    float slack = c.wait > PATIENCE * 0.5f ? 0f : 0.6f;       // (a tighter gap will do once it has waited a while)
                    float ec = eta(c.v, dz), lc = eta(c.v, z[1] - f + c.len) + slack;
                    if (eo > lc || ec > lo + slack) continue;                // we shall not meet
                    yield = true; target = Math.max(0f, waitAt - f);
                }
                if (yield && target < zstop) { zstop = target; c.zBy = o; c.zBody = fo > z[2]; }
            }
        }
        if (s.link) v0 = Math.min(v0, vTurn[c.seg]);
        c.lead = lead; c.lastGap = gap;
        float acc = idm(c, v0, gap, dv);
        if (!s.link && c.next >= 0 && vTurn[c.next] < 50f && c.v > vTurn[c.next]) {       // slowing for the turn ahead
            float need = (c.v * c.v - vTurn[c.next] * vTurn[c.next]) / (2f * Math.max(1.5f, s.len - c.s));
            if (need > 0.9f) acc = Math.min(acc, -Math.min(4.5f, need));
        }
        if (s.link && c.plan >= 0 && vTurn[c.plan] < 50f && c.v > vTurn[c.plan]) {       // (a turn straight after a scrap of lane)
            float need = (c.v * c.v - vTurn[c.plan] * vTurn[c.plan]) / (2f * Math.max(1.5f, s.len - c.s + b.seg[s.next[0]].len));
            if (need > 0.9f) acc = Math.min(acc, -Math.min(4.5f, need));
        }
        // --- things to stop for
        float stop = 1e6f;
        for (int q = 0; q < s.markS.length; q++) {                           // crossings along the lane
            float d = s.markS[q] - 2.4f - c.s; int x = s.markX[q];
            if (d < -1.2f || x < 0 || x >= b.cross.length) continue;
            boolean hold = false;
            if (s.markK[q] == Board.M_ZEBRA || s.markK[q] == Board.M_TRAILX) hold = claim[x] > 0;
            else if (s.markK[q] == Board.M_PEDSIG) hold = claim[x] > 0 || allRed();      // a push-button crossing: traffic is held only for the walk
            if (hold) stop = Math.min(stop, Math.max(0f, d));
        }
        for (int q = 0; q < s.xS.length; q++) {                              // and the ones a turn runs over
            float d = s.xS[q] - 2.4f - c.s;
            if (d >= -1.2f && claim[s.xI[q]] > 0) stop = Math.min(stop, Math.max(0f, d));
        }
        if (c.bus && !c.served && c.route != null && c.seg == c.route.stopSeg) {       // the bus stop
            float d = Math.max(c.route.stopS, c.len + 2f) - c.s;                // the whole bus clear of the junction behind it
            c.pull = d < 22f ? Math.min(1f, (22f - Math.max(0f, d)) / 16f) : 0f;      // easing in to the kerb, out of the way of the traffic
            if (d > -1.5f) {
                stop = Math.min(stop, Math.max(0f, d));
                if (d < 1.2f && c.v < 0.3f) {
                    if (c.stopAt == 0) c.stopAt = now;
                    c.dwell += stepDt;
                    if (c.veh == null || (now >= c.veh.when / 1000.0 && c.dwell > 6f)) c.served = true;
                }
            }
        }
        if (s.link && s.hold >= 0f && c.s < holdAt(c.seg) + 0.4f && !gap(c, s)) stop = Math.min(stop, Math.max(0f, holdAt(c.seg) - c.s));       // turning right: wait in the junction for a gap
        if (lead == null && !s.link && s.end != Board.END_EXIT && c.next >= 0) {   // the end of the lane
            float d = s.len - c.s - 0.4f;
            if (d < 60f) {
                boolean go = true;
                if (s.end == Board.END_SIGNALS) {
                    int st = state(s.ph); go = st == GREEN || (st == AMBER && c.v * c.v / 5.2f > d);
                    Board.Seg to = b.seg[b.seg[c.next].next[0]];
                    if (!go && to.inner && to.end == Board.END_GIVEWAY) go = true;       // the slip lane round the corner is not held by the lights
                }
                if (go && d < 25f) go = clear(c, s, b.seg[c.next], d);
                if (!go) stop = Math.min(stop, Math.max(0f, d));
            }
        }
        stop = Math.min(stop, zstop);
        if (stop < 1e5f) acc = Math.min(acc, idm(c, v0, stop + S0 * 0.5f, c.v));
        c.acc = acc;
    }

    // ------------------------------------------------------------------ the junction rule
    // Where two turns' paths come within a car's width of each other there is a patch of road only one of them can be
    // on. zone() finds it for a pair of turns (and for which lane each car leaves and arrives in): the stretch of each
    // path that lies within ZW of the other. A car's body covers its path from its front back to its tail, so it is on
    // the patch while its front is past the start and its tail short of the end. junction() lists, each step, every car
    // on a turn or coming up to one; drive() then keeps each car off any patch that someone is on, and makes it give
    // way for a patch someone else will reach while it would be there: a car from a give-way line gives way to
    // everyone, a right turn to everything else, and equals go in the order they arrive.
    private static final float ZW = 2.75f;
    static boolean ETA_RULE = System.getenv("ETA") != null;
    static float TURN_G = System.getenv("TURN_G") != null ? Float.parseFloat(System.getenv("TURN_G")) : 3.2f, TURN_MIN = System.getenv("TURN_MIN") != null ? Float.parseFloat(System.getenv("TURN_MIN")) : 4.2f;
    static final boolean X_ZONE = System.getenv("NOZONE") == null, X_HOLD = System.getenv("NOHOLD") == null, X_TRACK = System.getenv("NOTRACK") == null, X_PLAN = System.getenv("NOPLAN") == null;
    static final boolean DEBUG_LOG = System.getenv("CARLOG") != null;
    static final boolean X_LAT = System.getenv("NOLAT") == null, X_ETA = System.getenv("ETA") != null, X_STEM = System.getenv("NOSTEM") == null;
    static int ROOM = System.getenv("ROOM") != null ? Integer.parseInt(System.getenv("ROOM")) : 3;
    static float ESCAPE = System.getenv("ESCAPE") != null ? Float.parseFloat(System.getenv("ESCAPE")) : 50f;
    static float B_LANE = System.getenv("B_LANE") != null ? Float.parseFloat(System.getenv("B_LANE")) : 0.9f;
    static final boolean DUAL = System.getenv("DUAL") != null;
    static float GAP_M = System.getenv("GAP_M") != null ? Float.parseFloat(System.getenv("GAP_M")) : 0.8f;
    static float PATIENCE = System.getenv("PATIENCE") != null ? Float.parseFloat(System.getenv("PATIENCE")) : 8f;
    static float LATE2 = System.getenv("LATE2") != null ? Float.parseFloat(System.getenv("LATE2")) : 0f;
    static float LATE = System.getenv("LATE") != null ? Float.parseFloat(System.getenv("LATE")) : 0.45f;
    static float C_GAIN = System.getenv("C_GAIN") != null ? Float.parseFloat(System.getenv("C_GAIN")) : 1f;
    private static final float[] NO_ZONE = new float[0];
    private static final int MAXJ = 160;
    private final Car[] jCar = new Car[MAXJ]; private final int[] jLink = new int[MAXJ], jCode = new int[MAXJ];
    private final float[] jFront = new float[MAXJ]; private final boolean[] jGo = new boolean[MAXJ]; private int nj;
    private final float[] zt = new float[3];
    private static int latIdx(float v) { return v > 1.5f ? 1 : v < -0.05f ? 2 : 0; }
    private static float latVal(int i) { return i == 1 ? 3.0f : i == 2 ? -0.1f : 0f; }
    /** How far left of a turn's line a car is at `s` along it: out of its own lane late, into its new lane early. */
    private static float latOn(float len, float in, float out, float s) {
        float u = Math.max(0f, Math.min(1f, s / Math.max(1f, len)));
        u = Math.abs(in) > Math.abs(out) ? Math.max(0f, (u - 0.5f) / 0.5f) : Math.min(1f, u / 0.6f);
        u = u * u * (3f - 2f * u);
        return in + (out - in) * u;
    }
    /** Seconds to cover d metres from speed v, pulling away as a car does. */
    private static float eta(float v, float d) { return d <= 0f ? 0f : (float) ((-v + Math.sqrt(v * v + 2.0 * A_MAX * d)) / A_MAX); }
    private int rank(int link) {
        Board.Seg k = b.seg[link];
        return b.seg[k.from].end == Board.END_GIVEWAY ? 0 : k.turn == 'R' ? 1 : 2;
    }
    private void path(Board.Seg g, int code, float[] xs, float[] ys) {
        float in = latVal(code / 3), out = latVal(code % 3); int n = xs.length;
        for (int i = 0; i < n; i++) {
            float d = g.len * i / (n - 1); g.at(d, zt); float lat = latOn(g.len, in, out, d);
            xs[i] = zt[0] - (float) Math.sin(zt[2]) * lat; ys[i] = zt[1] + (float) Math.cos(zt[2]) * lat;
        }
    }
    /** {start, end} of the patch along turn p, then along turn q; empty if the two never come within a car's width. */
    private float[] zone(int p, int cp, int q, int cq) {
        if (b.zoneTab == null) {
            b.linkNo = new int[b.seg.length]; b.nLink = 0;
            for (int i = 0; i < b.seg.length; i++) b.linkNo[i] = b.seg[i].link ? b.nLink++ : -1;
            b.zoneTab = new float[b.nLink * b.nLink * 81][];
        }
        int key = ((b.linkNo[p] * b.nLink + b.linkNo[q]) * 9 + cp) * 9 + cq;
        float[] z = b.zoneTab[key];
        if (z != null) return z;
        Board.Seg P = b.seg[p], Q = b.seg[q];
        if (b.box == null) {                                                  // each turn's extent, with room for a car either side
            b.box = new float[b.seg.length][];
            for (int i = 0; i < b.seg.length; i++) {
                Board.Seg g = b.seg[i]; float x0 = 1e9f, y0 = 1e9f, x1 = -1e9f, y1 = -1e9f;
                for (int k = 0; k < g.a.length; k++) { x0 = Math.min(x0, g.a[k]); x1 = Math.max(x1, g.a[k]); y0 = Math.min(y0, g.c[k]); y1 = Math.max(y1, g.c[k]); }
                b.box[i] = new float[]{x0 - 3.5f, y0 - 3.5f, x1 + 3.5f, y1 + 3.5f};
            }
        }
        float[] bp = b.box[p], bq = b.box[q];
        if (bp[0] > bq[2] + ZW || bq[0] > bp[2] + ZW || bp[1] > bq[3] + ZW || bq[1] > bp[3] + ZW) return b.zoneTab[key] = NO_ZONE;      // nowhere near each other
        int np = Math.max(2, (int) (P.len / 0.6f) + 2), nq = Math.max(2, (int) (Q.len / 0.6f) + 2);
        float[] ax = new float[np], ay = new float[np], bx = new float[nq], by = new float[nq];
        path(P, cp, ax, ay); path(Q, cq, bx, by);
        float z0 = -1f, z1 = -1f, w0 = -1f, w1 = -1f;
        for (int i = 0; i < np; i++) for (int j = 0; j < nq; j++) {
            float dx = ax[i] - bx[j], dy = ay[i] - by[j];
            if (dx * dx + dy * dy > ZW * ZW) continue;
            float si = P.len * i / (np - 1), sj = Q.len * j / (nq - 1);
            if (z0 < 0f || si < z0) z0 = si; if (si > z1) z1 = si;
            if (w0 < 0f || sj < w0) w0 = sj; if (sj > w1) w1 = sj;
        }
        z = z0 < 0f ? NO_ZONE : new float[]{z0 - 0.5f, z1 + 0.5f, w0 - 0.5f, w1 + 0.5f};
        b.zoneTab[key] = z;
        return z;
    }
    /** Work out the junction tables for this board ahead of time (they are kept with the board), so that the first car
     *  to use a turn does not hold up a frame while they are worked out. Call off the drawing thread. */
    static void warm(Board m) { new Town(m).warmJunctions(); }
    /** (Also for the test harness: say how long it took.) */
    long warmJunctions() {
        long t = System.nanoTime();
        for (int i = 0; i < b.seg.length; i++) if (b.seg[i].link && b.seg[i].next.length > 0 && b.seg[i].hold >= 0f) holdAt(i);
        return (System.nanoTime() - t) / 1000000L;
    }
    /** Where a right turn waits inside the junction: short of the first patch it shares with a stream it gives way
     *  to (in whichever lanes either might be), and no further in than the map's own figure. */
    private float holdAt(int link) {
        if (b.holdTab == null) { b.holdTab = new float[b.seg.length]; java.util.Arrays.fill(b.holdTab, -2f); }
        if (b.holdTab[link] > -1.5f) return b.holdTab[link];
        if (!X_HOLD) return b.holdTab[link] = b.seg[link].hold;
        Board.Seg p = b.seg[link]; float h = p.hold; int mine = rank(link);
        int[] pc = codes(link);
        for (int q = 0; q < b.seg.length && h >= 0f; q++) {
            Board.Seg o = b.seg[q];
            if (q == link || !o.link || o.next.length == 0 || o.from == p.from || rank(q) <= mine) continue;
            if (!together(b.seg[p.from], b.seg[o.from])) continue;           // never green at the same time: nothing to wait for
            int[] qc = codes(q);
            for (int i = 0; i < pc.length; i++) for (int j = 0; j < qc.length; j++) {
                float[] z = zone(link, pc[i], q, qc[j]);
                if (z.length > 0 && z[0] - 0.8f < h) h = Math.max(0.3f, z[0] - 0.8f);
            }
        }
        return b.holdTab[link] = h;
    }
    /** Can traffic from these two lanes be in the junction at the same time? (Not if both are held by signals whose
     *  phases never run together.) */
    private static boolean together(Board.Seg a, Board.Seg c) {
        if (a.end != Board.END_SIGNALS || c.end != Board.END_SIGNALS) return true;
        return (phases(a.ph) & phases(c.ph)) != 0;
    }
    private static int phases(char ph) { return ph == 'A' || ph == 'E' ? 1 : ph == 'B' ? 2 : ph == 'C' || ph == 'D' ? 4 : ph == 'S' ? 3 : ph == 'N' ? 5 : 7; }
    /** The lane-pairs (leaving, arriving) a car on this turn can be in. */
    private int[] codes(int link) {
        Board.Seg k = b.seg[link], fr = b.seg[k.from], to = b.seg[k.next[0]];
        boolean wi = fr.wide(fr.len), wo = to.wide(0f);
        if (wi && wo) return new int[]{1 * 3 + 1, 2 * 3 + 2, 1 * 3 + 2, 2 * 3 + 1};
        if (wi) return new int[]{1 * 3, 2 * 3};
        if (wo) return new int[]{1, 2};
        return new int[]{0};
    }
    /** Every car on a turn, or within 45 m of one it is about to take: which turn, how far its front is along it
     *  (negative: still short of it), which lanes it leaves and arrives in, and whether anything is holding it back. */
    private void junction() {
        nj = 0;
        for (int i = 0; i < cars.size(); i++) {
            Car c = cars.get(i); c.ji = -1;
            if (nj >= MAXJ) continue;
            Board.Seg s = b.seg[c.seg];
            if (s.link) {
                if (s.next.length == 0) continue;
                jLink[nj] = c.seg; jFront[nj] = c.s; jCode[nj] = latIdx(c.latIn) * 3 + latIdx(c.latOut); jGo[nj] = true;
            } else {
                if (c.next < 0 || !b.seg[c.next].link || s.len - c.s > 45f) continue;
                Board.Seg lk = b.seg[c.next];
                if (lk.next.length == 0) continue;
                Board.Seg to = b.seg[lk.next[0]];
                int out = lk.two <= 0f ? (to.wide(0f) ? pick(lk, c) : 0) : c.file;
                jLink[nj] = c.next; jFront[nj] = c.s - s.len;
                jCode[nj] = latIdx(s.wide(s.len) ? side(c.file) : 0f) * 3 + latIdx(to.wide(0f) ? side(out) : 0f);
                jGo[nj] = !(s.end == Board.END_SIGNALS && state(s.ph) != GREEN);
            }
            jCar[nj] = c; c.ji = nj++;
        }
    }

    /** Is something coming down this lane that will take this link, close enough that it should not be cut across? */
    private Car asking;                                                       // (who is asking coming(), if anyone)
    private boolean coming(int link, float secs) { return coming(link, secs, -1); }
    private boolean coming(int link, float secs, int lane) {
        Board.Seg other = b.seg[link], src = b.seg[other.from];
        if (src.end == Board.END_SIGNALS && state(src.ph) != GREEN) return false;          // held at a red
        ArrayList<Car> l = on[other.from];
        for (int q = 0; q < l.size(); q++) {
            Car o = l.get(q);
            if (o.next != link || (lane >= 0 && pick(other, o) != lane)) continue;
            if (asking != null && o.zBy == asking) continue;                 // it is waiting for me: it is not coming
            float d = src.len - o.s;
            if (d < 4f + o.v * secs && (o.v > 0.8f || d < 5f)) return true;
        }
        if (src.len < 60f) {                                                 // a short lane: whoever is already on a turn into it
            for (int k = 0; k < feed[other.from].length; k++) {
                int u = feed[other.from][k]; ArrayList<Car> ul = on[u];
                for (int q = 0; q < ul.size(); q++) {
                    Car o = ul.get(q);
                    if (o.plan >= 0 && o.plan != link) continue;             // it has said it is going another way
                    float d = b.seg[u].len - o.s + src.len;
                    if (d < 4f + o.v * secs && o.v > 0.8f) return true;
                }
                Board.Seg back = b.seg[b.seg[u].from];                           // and whoever is about to take that turn
                if (back.end == Board.END_SIGNALS && state(back.ph) != GREEN) continue;
                ArrayList<Car> bl = on[b.seg[u].from];
                for (int q = 0; q < bl.size(); q++) {
                    Car o = bl.get(q);
                    if (o.next != u || (o.plan >= 0 && o.plan != link)) continue;
                    float d = back.len - o.s + b.seg[u].len + src.len;
                    if (d < 4f + o.v * secs && o.v > 0.8f) return true;
                }
            }
        }
        return false;
    }

    /** May this car pull out of its lane into the junction along this link? */
    private boolean clear(Car c, Board.Seg lane, Board.Seg link, float d) {
        Board.Seg target = b.seg[link.next[0]];
        // Never stop across a junction: there must be room for this car beyond it, in the first real lane on its way
        // (the scraps of lane inside a junction do not count), after everyone already in the junction and bound for the
        // same lane has taken theirs.
        boolean room;
        if (ROOM == 0 || ROOM == 3) {
            // the lane it will come out in: its own, where two lanes go through side by side; either, off a single-lane turn
            room = false;
            boolean either = target.wide(0f) && link.two <= 0f; int own = target.wide(0f) ? c.file : 0;
            for (int f = 0; f < (either ? 2 : 1) && !room; f++) {
                Car last = tail(link.next[0], either ? f : own);
                room = last == null || last.v >= 1.5f || (!target.inner && last.s - last.len >= c.len + 1.5f);
            }
            if (room && ROOM == 3 && !target.inner && target.len >= 14f) room = roomIn(c, link.next[0], either ? -1 : own);
        } else room = roomBeyond(c, link);
        if (!room) return false;
        if (link.two <= 0f) {                                                 // two lanes into one way through: one at a time
            Car in = tail(c.next, 0);
            if (in != null && in.s - in.len < 2.5f) return false;             // the last one in has not cleared the line yet
            Car o = owner[c.next];
            boolean live = o != null && o != c && !o.dead && o.pull < 0.5f           // (a bus standing at a stop by the corner is not waiting to go)
                    && (o.seg == c.next ? o.s - o.len < 2.5f
                        : o.next == c.next && o.seg == c.seg && b.seg[o.seg].len - o.s < 9f && o.s > c.s - 0.5f);       // (one that has dropped behind me has lost its turn)
            if (live && c.wait <= 45f) return false;                          // nobody sits there for ever
            if (d < 9f) owner[c.next] = c;
        }
        if (c.wait > ESCAPE + 20f) return true;                              // (likewise)
        boolean pushy = c.wait > 45f;                                        // nobody sits there for ever: after that it will go in front of anything slow that has room to let it
        boolean stem = lane.end == Board.END_GIVEWAY;
        boolean lanes = target.wide(0f); int mine = pick(link, c);
        for (int k = 0; k < link.foe.length; k++) {
            int f = link.foe[k]; Board.Seg other = b.seg[f];
            boolean inside = link.hold >= 0f && !link.foeMerge[k] && other.turn != 'R';     // a stream I will wait for inside the junction instead
            boolean side = lanes && link.foeMerge[k];                                       // joining a two-lane road: only whoever is headed for my lane matters
            ArrayList<Car> l = on[f];
            for (int q = 0; q < l.size() && !inside; q++) {                   // someone in the junction whose path meets mine
                Car o = l.get(q);
                if (side && o.file != mine) continue;                         // (on a link, a vehicle's lane is the one it will come out in)
                if (o.s - o.len > link.foeTheirs[k] + 1.2f) continue;         // already past where we meet
                if (other.hold >= 0f && o.s <= holdAt(f) + 0.6f) continue;          // waiting in the middle to turn: it gives way to me
                if (pushy && o.v < 2f && o.s < link.foeTheirs[k] - 4f) continue;    // crawling, and well short of where we meet
                return false;
            }
            if (stem && !pushy && b.seg[other.from].end != Board.END_GIVEWAY && coming(f, c.wait < 24f ? 4.4f : 3.4f, side ? mine : -1)) return false;      // the stem of a T waits for the road it joins
        }
        return true;
    }

    /** (For the test harness: the car this one is following, and the clear distance to it, as last decided.) */
    Car leaderOf(Car c) { return c.lead; }
    float lastGap(Car c) { return c.lastGap; }
    /** Room in this lane for one more, once everyone already crossing the junction into it has arrived? (Otherwise
     *  several streams each see the same free space, all go, and the last of them is left standing in the junction.) */
    private boolean roomIn(Car c, int d, int file) {
        Board.Seg dest = b.seg[d]; boolean two = dest.wide(0f) && file < 0; float space = 0f;
        for (int f = 0; f < (two ? 2 : 1); f++) {
            Car last = tail(d, file >= 0 ? file : f);
            float sp = last == null ? dest.len : last.s - last.len + (last.v >= 3f ? 1.5f * last.v : 0f);   // (a queue that is moving off makes room as it goes)
            space += Math.min(sp, dest.len);
        }
        float taken = 0f;
        for (int k = 0; k < feed[d].length; k++) {
            ArrayList<Car> ul = on[feed[d][k]];
            for (int q = 0; q < ul.size(); q++) { Car o = ul.get(q); if (o != c && (file < 0 || Math.abs(o.latOut - side(file)) < 1.5f || !dest.wide(0f))) taken += o.len + 2f; }
        }
        return space - taken >= c.len + 2f;
    }
    private boolean roomBeyond(Car c, Board.Seg link) {
        int d = link.next[0]; Board.Seg dest = b.seg[d]; int via = -1;
        for (int hop = 0; hop < 4 && dest.len < 14f && dest.next.length > 0; hop++) {      // through a scrap of lane to the lane beyond
            int nx = -1;
            for (int q = 0; q < dest.next.length; q++) if (dest.next[q] == c.plan) nx = c.plan;
            if (nx < 0 && c.route != null) for (int q = c.ri; q + 1 < c.route.segs.length; q++) if (c.route.segs[q] == d) { nx = c.route.segs[q + 1]; break; }
            for (int q = 0; q < dest.next.length && nx < 0; q++) if (b.seg[dest.next[q]].turn == 'S') nx = dest.next[q];
            if (nx < 0) nx = dest.next[0];
            via = nx; d = b.seg[nx].next[0]; dest = b.seg[d];
        }
        if (dest.len < 14f || (dest.end == Board.END_EXIT && dest.len > 60f)) return true;       // the open road (or nothing but scraps: off the board)
        boolean two = dest.wide(0f); float space = 0f;
        for (int f = 0; f < (two ? 2 : 1); f++) {
            Car last = tail(d, f);
            float sp = last == null ? dest.len : ROOM == 1 && last.v >= 6f ? Math.max(last.s - last.len, c.len + 4f) : last.s - last.len;
            space += Math.min(sp, dest.len);
        }
        float taken = 0f;                                                    // those already on their way there
        for (int k = 0; k < feed[d].length; k++) {
            int u = feed[d][k]; ArrayList<Car> ul = on[u];
            for (int q = 0; q < ul.size(); q++) taken += ul.get(q).len + 2f;
            int fl = b.seg[u].from;
            if (b.seg[fl].len < 14f) {
                ArrayList<Car> il = on[fl];
                for (int q = 0; q < il.size(); q++) if (il.get(q) != c && il.get(q).next == u) taken += il.get(q).len + 2f;
                for (int w = 0; w < feed[fl].length; w++) {
                    ArrayList<Car> wl = on[feed[fl][w]];
                    for (int q = 0; q < wl.size(); q++) { Car o = wl.get(q); if (o.plan == u || (o.plan < 0 && b.seg[u].turn == 'S')) taken += o.len + 2f; }
                }
            }
        }
        if (DEBUG_LOG && space - taken < c.len + 2f && c.wait > 20f && c.wait < 20.2f) System.out.println("   noroom for car on L" + b.seg[c.seg].id + " dest L" + dest.id + " len " + dest.len + " two " + two + " space " + space + " taken " + taken + " inner " + dest.inner);
        return space - taken >= c.len + 2f;
    }

    /** Turning right and waiting in the middle of the junction: is there a gap in what it has to cross (and, out of a side street, in what it is joining)? */
    private boolean gap(Car c, Board.Seg link) {
        if (c.wait > ESCAPE) return true;                                      // a lock nobody can get out of otherwise: it goes (and may be driven through)
        boolean tired = c.wait > 30f;                                          // (after half a minute it will take a queue that has stopped short of its path)
        boolean stem = b.seg[link.from].end == Board.END_GIVEWAY;
        for (int k = 0; k < link.xI.length; k++) if (claim[link.xI[k]] > 0) return false;      // someone is on the crossing it turns over: wait here, out of the way
        for (int k = 0; k < link.foe.length; k++) {
            int f = link.foe[k]; Board.Seg other = b.seg[f];
            if (other.turn == 'R' || b.seg[other.from].end == Board.END_GIVEWAY) continue;
            if (link.foeMerge[k] && !stem) continue;                         // joining a stream that has its own lane to give
            ArrayList<Car> l = on[f];
            int myCode = latIdx(c.latIn) * 3 + latIdx(c.latOut);
            for (int q = 0; q < l.size(); q++) {
                Car o = l.get(q);
                float[] z = zone(c.seg, myCode, f, latIdx(o.latIn) * 3 + latIdx(o.latOut));
                if (z.length == 0) continue;                                 // (in the lane that never comes near mine)
                if (o.zBy == c && o.v < 0.5f) continue;                      // standing still for me
                if (o.s - o.len > z[3] + 0.3f) continue;                     // its tail is clear of where our paths meet
                if (tired && o.v < 0.2f && o.s < z[2] - 1.0f) continue;      // standing short of it
                return false;
            }
            // Long enough to get clear of their path from where it is (pulling away at A_MAX: from a stand that is about four
            // seconds), with a margin; once it has waited a long time it accepts a little less margin, never less time.
            float clearM = Math.max(3f, link.foeAt[k] + 2.2f + c.len - c.s);
            float need = (float) Math.sqrt(2.0 * clearM / A_MAX) + (tired ? GAP_M * 0.5f : GAP_M);
            asking = c; boolean comes = coming(f, Math.min(need, 6f)); asking = null;
            if (comes) return false;
        }
        return true;
    }

    ArrayList<Car> onSeg(int i) { return on[i]; }

    /** Why a car at the head of its lane is not moving (for the log and the test harness). */
    String blocked(Car c) {
        Board.Seg s = b.seg[c.seg];
        ArrayList<Car> l = on[c.seg];
        if (ahead(c, l, l.indexOf(c), s) != null) return "behind another";
        if (s.link) return "in the junction (" + s.turn + " from lane " + b.seg[s.from].id + " to lane " + b.seg[s.next[0]].id + (s.hold >= 0 ? ", waiting for a gap" : "") + ")";
        if (s.end == Board.END_EXIT || c.next < 0) return "leaving";
        Board.Seg link = b.seg[c.next];
        if (s.end == Board.END_SIGNALS && state(s.ph) != GREEN) return "red (" + s.ph + ")";
        if (!clear(c, s, link, s.len - c.s)) return "junction busy or giving way (turn " + link.turn + " to lane " + b.seg[link.next[0]].id + ")";
        return "giving way / stopping for a crossing (turn " + link.turn + " to lane " + b.seg[link.next[0]].id + ")";
    }

    private void place(Car c) {
        Board.Seg s = b.seg[c.seg];
        float d = c.s - c.len / 2f;
        s.at(Math.max(0f, d), at);
        if (d < 0f) { at[0] += Math.cos(at[2]) * d; at[1] += Math.sin(at[2]) * d; }
        if (c.bus) {
            if (c.served && c.pull > 0f) c.pull = Math.max(0f, c.pull - stepDt * 0.45f);     // pulling out again
            float in = (s.wide(c.s) ? 0.35f : 2.7f) * c.pull;                // the kerb is on the left
            at[0] -= Math.sin(at[2]) * in; at[1] += Math.cos(at[2]) * in;
        }
        float want = (s.two > 0f && s.wide(c.s + 12f)) || c.s < s.twoIn - 9f ? side(c.file) : 0f;      // two lanes: the kerb lane is 3 m to the left
        float rate = 1.7f;
        if (X_LAT && !s.link && want == 0f && Math.abs(c.lat) > 0.3f) {      // two lanes running into one: not across while someone is alongside
            ArrayList<Car> l = on[c.seg];
            for (int q = 0; q < l.size(); q++) {
                Car o = l.get(q);
                if (o != c && Math.abs(o.lat - c.lat) > 1.2f && o.s - o.len < c.s + 1.5f && o.s > c.s - c.len - 1.5f) { want = c.lat; break; }
            }
        }
        if (s.link) { want = latOn(s.len, c.latIn, c.latOut, c.s); rate = 4f; }      // on a turn: out of its own lane late, into its new lane early
        c.lat += Math.max(-rate * stepDt, Math.min(rate * stepDt, want - c.lat));
        at[0] -= Math.sin(at[2]) * c.lat; at[1] += Math.cos(at[2]) * c.lat;
        c.a = at[0]; c.c = at[1]; c.ang = at[2];
        c.hd = b.heading((float) Math.cos(at[2]), (float) Math.sin(at[2]));
        c.alpha = b.edge(c.a, c.c, 12f);
    }

    /** Send each bus on the departure board in at the right moment to make its stop on time. */
    private void buses(ArrayList<StationView.Veh> vehs) {
        for (int i = 0; i < vehs.size(); i++) {
            StationView.Veh v = vehs.get(i);
            if (v.row < Transit.TRAIN_ROWS || v.car != null || v.sent) continue;
            Board.BusRoute br = b.busRoute.get(v.row + ":" + v.route);
            if (br == null) continue;
            float t = (float) (v.when / 1000.0 - now);                       // seconds until it leaves the stop
            if (t < -4f || t > 900f) continue;
            // how long the run in takes: the road at bus speed, plus what the signals usually cost
            float run = 14f, dist = 0f;
            for (int q = 0; q < br.segs.length; q++) {
                Board.Seg s = b.seg[br.segs[q]];
                float len = br.segs[q] == br.stopSeg ? Math.max(br.stopS, b.bus.len + 2f) : s.len;
                run += len / Math.min(s.v, 11.8f); dist += len;
                if (!s.link && s.end == Board.END_SIGNALS && br.segs[q] != br.stopSeg) run += lineCost(br.segs[q]);
                if (br.segs[q] == br.stopSeg) break;
            }
            float arrive = t - 10f;                                          // doors open ten seconds before it goes
            if (arrive > run + 3f) continue;
            Car c = new Car(); c.bus = true; c.len = b.bus.len; c.veh = v; c.route = br; c.v0f = 1f;
            if (arrive >= run - 8f || !firstOpen) { if (!room(br.segs[0], c.len)) continue; enter(c, br.segs[0], 0.8f); c.v = Math.min(8f, lead(c)); }
            else {                                                           // the board has just opened: it is already part of the way in
                float back = Math.max(0f, arrive) * 9.5f, acc = dist - back; int q = 0; float s0 = Math.max(1f, acc);
                for (; q < br.segs.length; q++) { float len = b.seg[br.segs[q]].len; if (s0 <= len || br.segs[q] == br.stopSeg) break; s0 -= len; }
                if (q >= br.segs.length) q = br.segs.length - 1;
                if (br.segs[q] == br.stopSeg) s0 = Math.min(s0, Math.max(br.stopS, b.bus.len + 2f));
                c.ri = q; enter(c, br.segs[q], Math.min(s0, b.seg[br.segs[q]].len - 0.5f)); c.v = arrive <= 0f ? 0f : Math.min(8f, lead(c));
            }
            place(c); cars.add(c); v.car = c; v.sent = true;
        }
        for (int i = 0; i < cars.size(); i++) {                              // a bus running early eases off; one running late does not dawdle
            Car c = cars.get(i);
            if (!c.bus || c.served || c.veh == null || c.route == null) continue;
            float t = (float) (c.veh.when / 1000.0 - now) - 10f, left = 0f, cost = 0f; boolean past = true;
            for (int q = c.ri; q < c.route.segs.length; q++) {
                Board.Seg s = b.seg[c.route.segs[q]]; boolean cur = c.route.segs[q] == c.seg, stopHere = c.route.segs[q] == c.route.stopSeg;
                if (cur) past = false;
                if (past) continue;
                float len = (stopHere ? Math.max(c.route.stopS, c.len + 2f) : s.len) - (cur ? c.s : 0f);
                left += Math.max(0f, len); cost += Math.max(0f, len) / Math.min(s.v, 11.8f);
                if (!s.link && s.end == Board.END_SIGNALS && !stopHere) cost += lineCost(c.route.segs[q]) * (cur ? Math.max(0f, 1f - c.s / Math.max(1f, s.len)) : 1f);
                if (stopHere) break;
            }
            c.v0f = left < 20f ? 1f : Math.max(0.6f, Math.min(1.15f, cost / Math.max(4f, t)));
        }
        firstOpen = false;
    }
    /**
     * What this stop line is costing right now, seconds: the average over the cars that have just been through it
     * (so it grows with the queue), or the usual figure for its phase until enough have.
     */
    private float lineCost(int seg) {
        float usual = redCost(b.seg[seg].ph);
        if (lineN[seg] < 4 || now - lineAt[seg] > 600.0) return usual;
        return Math.max(usual * 0.4f, Math.min(180f, lineCost[seg] * 1.1f + 4f));     // (a bus is slower away than a car)
    }
    /** What a stop line of this kind costs on average with nobody queued: red squared over twice the cycle, from the plan now running. */
    private float redCost(char ph) {
        float cyc = green[PH_A] + green[PH_B] + green[PH_C] + 3f * (AMBER_S + CLEAR_S);
        float g = ph == 'A' ? green[PH_A] : ph == 'B' ? green[PH_B] : ph == 'C' ? green[PH_C] : ph == 'D' ? green[PH_C] * (1f - LATE) : ph == 'E' ? green[PH_A] * (1f - LATE2)
                : ph == 'S' ? green[PH_A] + green[PH_B] + AMBER_S + CLEAR_S : ph == 'N' ? green[PH_A] + green[PH_C] : cyc;
        float red = Math.max(0f, cyc - g);
        return red * red / (2f * cyc) * 1.2f + 3f;
    }
    private boolean firstOpen = true;                    // just reset: buses already on their way in are put where they would be

    // ------------------------------------------------------------------ people

    private int portal(boolean trail) {
        if (b.portals.length == 0) return -1;
        for (int tries = 0; tries < 24; tries++) { int i = rnd.nextInt(b.portals.length); if (b.portalTrail[i] == trail) return b.portals[i]; }
        return b.portals[rnd.nextInt(b.portals.length)];
    }
    private int otherPortal(int not, boolean trail) {
        for (int tries = 0; tries < 12; tries++) { int p = portal(trail); if (p != not) return p; }
        return -1;
    }
    private int openShop() {
        if (b.pois.length == 0) return -1;
        for (int tries = 0; tries < 14; tries++) {
            Board.Poi p = b.pois[rnd.nextInt(b.pois.length)];
            if (p.node < 0) continue;
            int st = Board.openFor(p, wm);
            if (st > 5) return p.node;
            if (st == 0 && hour > 9.5f && hour < 17f && dayType != 2 && rnd.nextFloat() < 0.5f) return p.node;    // hours unknown: assume shop hours
        }
        return -1;
    }
    private int takenBay() {
        if (parked.length == 0) return -1;
        for (int tries = 0; tries < 10; tries++) { int i = rnd.nextInt(parked.length); if (parked[i] && b.stNode[i] >= 0) return i; }
        return -1;
    }
    private int freeBay() {
        for (int q = 0; q < parkOrder.length; q++) { int i = parkOrder[q]; if (!parked[i] && b.stNode[i] >= 0) return i; }
        return -1;
    }

    private Man send(byte type, int from, int to, byte goal) {
        if (from < 0 || to < 0 || from == to || men.size() >= MAX_MEN) return null;
        int[] path = b.route(from, to);
        if (path == null || path.length < 2) return null;
        Man m = new Man();
        m.type = type; m.goal = goal; m.path = path; m.k = 0; m.t = 0f;
        m.v = type == BIKE ? 4.6f + rnd.nextFloat() * 1.8f : type == RUN ? 2.7f + rnd.nextFloat() * 0.8f : 1.2f + rnd.nextFloat() * 0.35f;
        m.side = type == BIKE ? 0.65f : 0.4f + rnd.nextFloat() * 0.25f;
        m.look = rnd.nextInt(LOOKS); m.ph = rnd.nextFloat() * 8f;
        leg(m);
        men.add(m);
        return m;
    }
    private void leg(Man m) {
        int u = m.path[m.k], v = m.path[m.k + 1];
        m.fa = b.pa[u]; m.fc = b.pc[u]; m.fz = b.pz[u];
        m.len = Math.max(0.05f, (float) Math.hypot(b.pa[v] - b.pa[u], b.pc[v] - b.pc[u]));
    }
    /** Put someone part of the way along their walk already (for the first moments after the board opens). */
    private void advance(Man m, float metres) {
        while (metres > 0f && !m.dead && m.state == 0 && !m.last) {
            float room = m.len - m.t;
            if (metres < room) { m.t += metres; return; }
            metres -= room; m.t = m.len;
            if (m.k + 2 >= m.path.length) return;
            m.k++; m.t = 0f; leg(m);
        }
    }

    private void people(float dt, ArrayList<StationView.Veh> vehs) {
        // --- those due to set out
        for (int i = later.size() - 1; i >= 0; i--) {
            Later l = later.get(i);
            if (l.at > now) continue;
            later.remove(i);
            Man m = send(l.type, l.from, l.to, l.goal);
            if (m == null) continue;
            m.veh = l.veh; m.bay = l.bay; m.row = l.row; m.la = l.la; m.lc = l.lc;
            if (l.goal == G_TRAIN && l.bay >= 0 && !parked[l.bay]) { parked[l.bay] = true; parkStamp++; }       // their car has just pulled in
            if (l.at < now - 2.0) advance(m, (float) (now - l.at) * m.v);
        }
        trains(vehs);
        busRiders(vehs);
        // --- the trail
        trailIn -= dt;
        if (trailIn <= 0f) {
            float rb = trailRate(BIKE), rr = trailRate(RUN), rw = trailRate(WALK), all = rb + rr + rw;
            trailIn = all < 0.5f ? 90f : Math.min(180f, (float) (-Math.log(1.0 - rnd.nextFloat() * 0.999) * 3600.0 / all));
            float r = rnd.nextFloat() * all; byte type = r < rb ? BIKE : r < rb + rr ? RUN : WALK;
            int from = portal(true), to = rnd.nextFloat() < 0.86f ? otherPortal(from, true) : otherPortal(from, false);
            if (all >= 0.5f) send(type, from, to, G_GONE);
        }
        // --- the shops
        shopIn -= dt;
        if (shopIn <= 0f) {
            int open = 0;
            for (Board.Poi p : b.pois) { int st = Board.openFor(p, wm); if (st > 0 || (st == 0 && hour > 9.5f && hour < 17f && dayType != 2)) open++; }
            float perHour = open * 2.6f * (1f - 0.4f * wet);
            shopIn = perHour < 1f ? 60f : Math.min(150f, (float) (-Math.log(1.0 - rnd.nextFloat() * 0.999) * 3600.0 / perHour));
            int shop = openShop();
            if (shop >= 0 && perHour >= 1f) {
                float r = rnd.nextFloat(); int from; int bay = -1;
                if (r < 0.2f && (bay = takenBay()) >= 0) from = b.stNode[bay]; else from = portal(false);
                Man m = send(WALK, from, shop, G_SHOP);
                if (m != null) m.bay = bay;
            }
        }
        // --- people just walking through
        streetIn -= dt;
        if (streetIn <= 0f) {
            float perHour = 46f * (0.12f + bump(hour, 8.3f, 1.6f) + bump(hour, 12.8f, 2.6f) + bump(hour, 17.4f, 2.0f)) * (1f - 0.5f * wet);
            if (hour < 5.5f || hour > 22.5f) perHour *= 0.15f;
            streetIn = Math.min(200f, (float) (-Math.log(1.0 - rnd.nextFloat() * 0.999) * 3600.0 / Math.max(1f, perHour)));
            int from = portal(false);
            send(WALK, from, otherPortal(from, false), G_GONE);
        }
        // --- everybody takes a step
        for (int i = men.size() - 1; i >= 0; i--) {
            Man m = men.get(i);
            walk(m, dt);
            if (m.dead) { gone(m); men.remove(i); }
        }
    }

    /** Is something bearing down on this crossing too fast to stop? */
    private boolean danger(int x) {
        for (int q = 0; q < cars.size(); q++) {
            Car c = cars.get(q); Board.Seg s = b.seg[c.seg];
            for (int k = 0; k < s.markS.length; k++) {
                if (s.markX[k] != x) continue;
                float d = s.markS[k] - 2.4f - c.s;
                if (d > -6f && d < c.v * c.v / 6.5f + 1.5f && c.v > 1.5f) return true;
            }
            for (int k = 0; k < s.xS.length; k++) {
                if (s.xI[k] != x) continue;
                float d = s.xS[k] - 2.4f - c.s;
                if (d > -6f && d < c.v * c.v / 6.5f + 1.5f && c.v > 1.5f) return true;
            }
        }
        return false;
    }
    private boolean trafficNear(Board.Cross x) {
        for (int q = 0; q < cars.size(); q++) {
            Car c = cars.get(q);
            if (c.v > 2f && Math.hypot(c.a - x.ma, c.c - x.mc) < 26f) return true;
        }
        return false;
    }

    private void walk(Man m, float dt) {
        if (m.state == 2) { waiting(m, dt); return; }
        if (m.last) {                                                        // the last straight leg, off the footpaths
            float d = (float) Math.hypot(m.la - m.a, m.lc - m.c);
            if (d < 0.35f) { arrive(m); return; }
            float st = Math.min(d, m.v * dt), da = (m.la - m.a) / d, dc = (m.lc - m.c) / d;
            m.a += da * st; m.c += dc * st; m.hd = b.heading(da, dc); m.ph += st / pace(m);
            m.alpha = b.edge(m.a, m.c, 4f);
            return;
        }
        int u = m.path[m.k], v = m.path[m.k + 1];
        if (m.t <= 0f) {                                                     // at the start of a leg: is it a crossing?
            int x = b.crossOf(u, v);
            if (x < 0) { release(m); m.crossing = false; }
            else if (!m.crossing) {
                Board.Cross cx = b.cross[x]; boolean go;
                if (cx.kind == Board.X_SIGNALS) go = walk(cx);
                else if (cx.kind == Board.X_UNMARKED) go = !trafficNear(cx) || m.hold > 14f;
                else {                                                        // a zebra or a trail crossing: step up, be seen, then go
                    if (m.held != x) { release(m); claim[x]++; m.held = x; m.hold = 0f; }
                    go = m.hold > 0.7f && (!danger(x) || m.hold > 5f);
                }
                if (!go) {
                    if (cx.kind == Board.X_SIGNALS && !m.pressed) { asked[x]++; m.pressed = true; m.at = x; }       // the button
                    m.state = 1; m.hold += dt; pose(m, 0f); return;
                }
                if (m.pressed) { asked[m.at]--; m.pressed = false; }
                if (m.held != x) { release(m); claim[x]++; m.held = x; }
                m.crossing = true; m.hold = 0f;
            }
            m.state = 0;
        }
        byte kind = b.kindOf(u, v);
        float sp = m.v * (kind == Board.P_STEPS ? 0.55f : kind == Board.P_ESCALATOR ? 0.6f : kind == Board.P_LIFT ? 0.3f : 1f);
        m.t += sp * dt;
        pose(m, sp * dt);
        if (m.t >= m.len) {
            if (m.k + 2 < m.path.length) { m.k++; m.t = 0f; leg(m); return; }
            release(m);
            if (!Float.isNaN(m.la)) { m.last = true; return; }               // a bay, off the path
            arrive(m);
        }
    }

    private void release(Man m) { if (m.held >= 0) { claim[m.held]--; m.held = -1; } }
    private void gone(Man m) { release(m); if (m.pressed) { asked[m.at]--; m.pressed = false; } }

    private void pose(Man m, float step) {
        int u = m.path[m.k], v = m.path[m.k + 1];
        float f = Math.max(0f, Math.min(1f, m.t / m.len)), da = b.pa[v] - m.fa, dc = b.pc[v] - m.fc, L = (float) Math.hypot(da, dc);
        if (L < 1e-3f) { da = 1f; dc = 0f; L = 1f; }
        da /= L; dc /= L;
        m.a = m.fa + (b.pa[v] - m.fa) * f - dc * m.side; m.c = m.fc + (b.pc[v] - m.fc) * f + da * m.side;
        m.z = m.fz + (b.pz[v] - m.fz) * f;
        if (step > 0f) { m.hd = b.heading(da, dc); m.ph += step / pace(m); }
        m.alpha = b.edge(m.a, m.c, 4f);
    }

    private void arrive(Man m) {
        switch (m.goal) {
            case G_TRAIN:
            case G_BUS:
                m.state = 2; m.hold = 0f; break;
            case G_SHOP:                                                     // in for a while, then away again
                Later l = new Later(); l.at = now + 180 + rnd.nextInt(1300); l.type = WALK; l.goal = m.bay >= 0 ? G_BAY : G_GONE;
                l.from = m.path[m.path.length - 1]; l.to = m.bay >= 0 ? b.stNode[m.bay] : portal(false); l.bay = m.bay;
                if (m.bay >= 0) { l.la = b.stA[m.bay]; l.lc = b.stC[m.bay]; }
                if (later.size() < 60) later.add(l);
                m.dead = true; break;
            case G_BAY:                                                      // into the car and off
                if (m.bay >= 0 && parked[m.bay]) { parked[m.bay] = false; parkStamp++; }
                m.dead = true; break;
            default:
                m.dead = true;
        }
    }

    /**
     * Metres of ground to one frame of the figure's animation: a stride of two steps (or a turn of the pedals) spread
     * over however many frames its sheet has. The figures are drawn well over scale, so their strides are too.
     */
    private float pace(Man m) {
        Board.Sheet sh = m.type == BIKE ? b.bike : m.type == RUN ? b.run : b.ped;
        return (m.type == BIKE ? 3.0f : m.type == RUN ? 3.6f : 2.3f) / Math.max(1, sh.frames);
    }

    /** Standing on the platform or at the stop until the train or bus is there, then on board. */
    private void waiting(Man m, float dt) {
        m.hold += dt;
        if (m.veh == null) { m.dead = true; return; }
        float t = (float) (m.veh.when / 1000.0 - now);
        if (m.goal == G_TRAIN) {
            if (t < 20f && t > -3f) {                                         // doors open: across the platform and in
                float edge = m.row == 0 ? -4.9f : 4.9f, d = edge - m.c;
                if (Math.abs(d) < 0.25f) { m.dead = true; return; }
                float st = Math.min(Math.abs(d), 1.3f * dt) * Math.signum(d);
                m.c += st; m.hd = b.heading(0f, st); m.ph += Math.abs(st) / pace(m);
            } else if (t <= -3f || m.veh.gone) m.dead = true;
        } else {
            Car bus = m.veh.car;
            if (bus != null && bus.v < 0.4f && Math.hypot(bus.a - m.a, bus.c - m.c) < 16f && t < 14f) m.dead = true;
            else if (t < -25f || m.veh.gone) m.dead = true;
        }
    }

    /** Each train within a few minutes: the people coming to catch it, and (when it stops) the people it puts down. */
    private void trains(ArrayList<StationView.Veh> vehs) {
        for (int i = 0; i < vehs.size(); i++) {
            StationView.Veh v = vehs.get(i);
            if (v.row >= Transit.TRAIN_ROWS || v.pax) continue;
            float t = (float) (v.when / 1000.0 - now);
            if (t > 400f || t < 14f) continue;
            v.pax = true;
            cal.setTimeInMillis((long) v.when);
            int h = cal.get(Calendar.HOUR_OF_DAY), dir = v.row;               // row 0 runs to the city ("up"), row 1 away from it
            float per = Math.max(1f, b.pax[dayType][dir][2][h]);
            float on = b.pax[dayType][dir][0][h] / per, off = b.pax[dayType][dir][1][h] / per;
            int nOn = count(on / PAX_SCALE, 14), nOff = count(off / PAX_SCALE, 14);
            int[] face = dir == 0 ? b.platU : b.platD;
            if (face.length == 0) continue;
            for (int q = 0; q < nOn; q++) {                                    // boarders: on the platform between half a minute and five minutes early
                float r = rnd.nextFloat(); int from, bay = -1;
                boolean morning = hour < 11f && dayType == 0;
                if (r < (morning ? 0.24f : 0.08f) && (bay = freeBay()) >= 0) from = b.stNode[bay];
                else if (r < 0.34f) { from = openShop(); if (from < 0) from = portal(false); bay = -1; }
                else { from = portal(false); bay = -1; }
                int spot = face[Math.max(0, Math.min(face.length - 1, face.length * 2 / 5 + (int) Math.round(rnd.nextGaussian() * face.length * 0.2)))];
                int[] path = b.route(from, spot);
                if (path == null) continue;
                float walkS = b.routeLen(path) / 1.35f + 22f, onPlat = 25f + rnd.nextFloat() * Math.min(300f, t - 14f);
                Later l = new Later(); l.at = now + t - onPlat - walkS; l.type = WALK; l.goal = G_TRAIN; l.from = from; l.to = spot; l.veh = v; l.row = v.row;
                l.bay = bay;
                later.add(l);
            }
            for (int q = 0; q < nOff; q++) {                                   // alighters: out of the doors as it stops, and away
                int spot = face[rnd.nextInt(face.length)];
                float r = rnd.nextFloat(); int to, bay = -1;
                boolean evening = hour >= 14.5f && dayType == 0;
                if (r < (evening ? 0.24f : 0.08f) && (bay = takenBay()) >= 0) to = b.stNode[bay];
                else if (r < 0.34f) { to = openShop(); if (to < 0) to = portal(false); bay = -1; }
                else { to = portal(false); bay = -1; }
                Later l = new Later(); l.at = now + t - 20f + rnd.nextFloat() * 14f; l.type = WALK; l.from = spot; l.to = to; l.bay = bay;
                l.goal = bay >= 0 ? G_BAY : to >= 0 && isShop(to) ? G_SHOP : G_GONE;
                if (bay >= 0) { l.la = b.stA[bay]; l.lc = b.stC[bay]; }
                later.add(l);
            }
        }
    }
    private boolean isShop(int node) { for (Board.Poi p : b.pois) if (p.node == node) return true; return false; }
    private int count(float mean, int cap) {
        float v = mean + (float) rnd.nextGaussian() * (float) Math.sqrt(Math.max(0.2f, mean)) * 0.6f;
        int n = (int) v; if (rnd.nextFloat() < v - n) n++;
        return Math.max(0, Math.min(cap, n));
    }

    /** A few people at each bus stop before its bus, and a few off it. */
    private void busRiders(ArrayList<StationView.Veh> vehs) {
        for (int i = 0; i < vehs.size(); i++) {
            StationView.Veh v = vehs.get(i);
            if (v.row < Transit.TRAIN_ROWS || v.riders) continue;
            float t = (float) (v.when / 1000.0 - now);
            if (t > 330f || t < 12f) continue;
            v.riders = true;
            Integer stop = b.stopNode.get(StationView.STOP_OF_ROW[v.row]);
            if (stop == null) continue;
            float busy = 0.25f + bump(hour, 8.2f, 1.5f) + bump(hour, 16.6f, 2.2f) + 0.4f * bump(hour, 12.5f, 3f);
            int nOn = count(1.3f * busy, 4), nOff = count(1.1f * busy, 4);
            for (int q = 0; q < nOn; q++) {
                int from = rnd.nextFloat() < 0.3f && b.platU.length > 0 ? b.platU[rnd.nextInt(b.platU.length)] : portal(false);
                int[] path = b.route(from, stop);
                if (path == null) continue;
                Later l = new Later(); l.at = now + t - 20f - rnd.nextFloat() * Math.min(240f, t - 12f) - b.routeLen(path) / 1.35f;
                l.type = WALK; l.goal = G_BUS; l.from = from; l.to = stop; l.veh = v; l.row = v.row; later.add(l);
            }
            for (int q = 0; q < nOff; q++) {
                Later l = new Later(); l.at = now + t - 6f + rnd.nextFloat() * 5f; l.type = WALK; l.goal = G_GONE; l.from = stop;
                l.to = rnd.nextFloat() < 0.35f && b.platU.length > 0 ? b.platU[rnd.nextInt(b.platU.length)] : portal(false);
                later.add(l);
            }
        }
    }

    // ------------------------------------------------------------------ the car park

    private void parking(float dt) {
        for (int i = 0; i < parkFade.length; i++) {
            float want = parked[i] ? 1f : 0f;
            if (parkFade[i] != want) { parkFade[i] += Math.signum(want - parkFade[i]) * dt * 1.6f; if (Math.abs(parkFade[i] - want) < 0.05f) parkFade[i] = want; }
        }
        parkIn -= dt;
        if (parkIn > 0f) return;
        parkIn = 5f + rnd.nextFloat() * 6f;
        int n = parked.length, have = 0;
        for (boolean p : parked) if (p) have++;
        int want = Math.round(parkShare() * n);
        if (have < want - 1) { int i = freeBay(); if (i >= 0) { parked[i] = true; parkStamp++; } }
        else if (have > want + 1) {
            for (int q = parkOrder.length - 1; q >= 0; q--) { int i = parkOrder[q]; if (parked[i]) { parked[i] = false; parkStamp++; break; } }
        }
    }
}
