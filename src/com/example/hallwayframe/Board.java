package com.example.hallwayframe;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Everything the station board knows about the precinct, read once from assets/st_board.json (tools/board.py, not in the public copy).
 *
 * All positions are in board metres: a = along the railway (east positive), c = across it (north positive),
 * z = height. The picture is an orthographic view from 35 degrees up, so a point lands on picture pixel
 * ({@link #px}, {@link #py}) and stands {@link #gd} metres back from the camera's ground line. That depth is what
 * decides who is in front: every object in the picture (each house, tree, pier, roof) is also stored cut out,
 * with the depth of its front edge column by column, and {@link #patches} lists the pieces of cut-out to lay
 * back over a sprite that is standing behind them.
 */
final class Board {

    static final float R2 = 0.70710678f;
    static final int CELL = 48;

    // ------------------------------------------------------------------ the picture
    int w, h;
    float ppm, u0, v1, sin, cos, ang, deck, top, a0, a1, c0, c1;
    final float[] hullX = new float[4], hullY = new float[4];

    float px(float a, float c) { return ((a + c) * R2 - u0) * ppm; }
    float py(float a, float c, float z) { return (v1 - (sin * (c - a) * R2 + cos * z)) * ppm; }
    static float gd(float a, float c) { return (c - a) * R2; }
    /** Compass-free heading of a movement (da, dc), in the degrees the sprite sheets are indexed by. */
    float heading(float da, float dc) { return (float) Math.toDegrees(ang + Math.atan2(dc, da)); }
    boolean on(float a, float c, float m) { return a >= a0 - m && a <= a1 + m && c >= c0 - m && c <= c1 + m; }
    /** 0 at the board's edge (or beyond), 1 once `over` metres inside: things fade in and out across it. */
    float edge(float a, float c, float over) {
        float d = Math.min(Math.min(a - a0, a1 - a), Math.min(c - c0, c1 - c)) / over;
        return d < 0f ? 0f : d > 1f ? 1f : d;
    }

    // ------------------------------------------------------------------ sprite sheets
    static final class Sheet { int cw, ch, n = 1, cols = 1, frames = 1, colours = 1; float ox, oy, len; }
    final Sheet bus = new Sheet(), auto = new Sheet(), ped = new Sheet(), run = new Sheet(), bike = new Sheet();
    /** The trains: 0 the metro train (HCMT), 1 the V/Line train that runs through. Each has a sheet of its kinds of car,
     *  the distance from one car to the next, and which kind each car of a set is, from the western end. */
    static final int HCMT = 0, VLINE = 1;
    final Sheet[] fleet = {new Sheet(), new Sheet()};
    final float[] fleetPitch = new float[2]; final int[][] fleetLayout = {new int[0], new int[0]};
    /** What stands in front of a train on each track: a band of the board picture cut into columns `frontCw` wide (with
     *  `frontPad` spare pixels each side), each drawn with its top at frontY[track][column]. */
    int frontCw = 64, frontPad = 1; final int[] frontH = new int[2]; final int[][] frontY = new int[2][];

    // ------------------------------------------------------------------ cut-outs
    static final byte K_OTHER = 0, K_PLATFORM = 1, K_SHELL = 2;
    int nObj, cutW, cutH;
    // The atlas is laid out in pages stacked one under another, one for each part of the board (a grid of cutGX x cutGY):
    // at double size each page is a picture of its own, so only those for the part on screen need be on the GPU.
    int[] cutPageY = {0}, cutPageH = {0}; int cutGX = 1, cutGY = 1;
    /** The page an atlas row belongs to. */
    int cutPage(int ay) {
        for (int i = cutPageY.length - 1; i > 0; i--) if (cutPageH[i] > 0 && ay >= cutPageY[i]) return i;
        return 0;
    }
    int[] ox, oy, ow, oh, oax, oay;
    float[][] og;
    byte[] okind;
    private int gw, gh;
    private int[][] grid;
    private int[] seen; private int stamp = 0;

    /**
     * The pieces of cut-out that stand in front of a sprite drawn over picture rectangle (l, t, r, b) whose feet
     * are at ground depth g. Each piece is six ints in `out`: destination x0, y0, x1, y1 and atlas x, y.
     * Objects of kind `ignore` are skipped (someone on the platform is not behind the platform).
     */
    synchronized int patches(float l, float t, float r, float b, float g, byte ignore, int[] out) {
        int n = 0;
        int il = (int) Math.floor(l), it = (int) Math.floor(t), ir = (int) Math.ceil(r), ib = (int) Math.ceil(b);
        if (ir <= 0 || ib <= 0 || il >= w || it >= h) return 0;
        int cx0 = Math.max(0, il / CELL), cx1 = Math.min(gw - 1, (ir - 1) / CELL), cy0 = Math.max(0, it / CELL), cy1 = Math.min(gh - 1, (ib - 1) / CELL);
        stamp++;
        for (int cy = cy0; cy <= cy1; cy++) for (int cx = cx0; cx <= cx1; cx++) {
            int[] cell = grid[cy * gw + cx];
            for (int q = 0; q < cell.length; q++) {
                int k = cell[q];
                if (seen[k] == stamp) continue;
                seen[k] = stamp;
                if (ignore != K_OTHER && okind[k] == ignore) continue;
                int x0 = Math.max(il, ox[k]), x1 = Math.min(ir, ox[k] + ow[k]), y0 = Math.max(it, oy[k]), y1 = Math.min(ib, oy[k] + oh[k]);
                if (x1 <= x0 || y1 <= y0) continue;
                float[] e = og[k];
                int s0 = (x0 - ox[k]) >> 2, s1 = Math.min(e.length - 1, (x1 - 1 - ox[k]) >> 2), from = -1;
                for (int i = s0; i <= s1 + 1; i++) {
                    boolean front = i <= s1 && e[i] < g - 0.35f;
                    if (front) { if (from < 0) from = i; }
                    else if (from >= 0) {
                        int rx0 = Math.max(x0, ox[k] + from * 4), rx1 = Math.min(x1, ox[k] + i * 4);
                        if (rx1 > rx0 && n + 6 <= out.length) {
                            out[n++] = rx0; out[n++] = y0; out[n++] = rx1; out[n++] = y1; out[n++] = oax[k] + rx0 - ox[k]; out[n++] = oay[k] + y0 - oy[k];
                        }
                        from = -1;
                    }
                }
            }
        }
        return n / 6;
    }

    // ------------------------------------------------------------------ the railway and the walks
    static final class Track {
        boolean train; float[] x, y, s, h, g; float stop, len; String routeImg; int rx, ry;
    }
    final Track[] tracks = new Track[Transit.ROWS];

    static final class Walk { float[] x, y, s; boolean[] vis; float m; }
    final Walk[] walk = new Walk[Transit.ROWS];
    final float[] stopX = new float[Transit.ROWS], stopY = new float[Transit.ROWS];
    float homeX, homeY, homeA, homeC;

    // ------------------------------------------------------------------ roads: lanes, and the links that join them through junctions
    static final byte END_FREE = 0, END_GIVEWAY = 1, END_SIGNALS = 2, END_EXIT = 3;
    static final byte M_ZEBRA = 0, M_PEDSIG = 1, M_TRAILX = 2, M_HUMP = 3;
    static final class Seg {
        int id; boolean link, entry, inner; float[] a, c, s; float len, v; byte end; char ph = ' '; char turn = 'S';
        int[] next = new int[0]; float[] nextP = new float[0];     // a lane's links out (and their shares); a link's one lane
        int from = -1;                                             // a link's lane in
        float[] markS = new float[0]; byte[] markK = new byte[0]; int[] markX = new int[0];
        int[] foe = new int[0];                                    // links whose path crosses or joins this link's
        float[] foeAt = new float[0], foeTheirs = new float[0];    // where along this link the two meet, and where along theirs
        boolean[] foeMerge = new boolean[0];                       // they join (run into the same lane) rather than cross
        float hold = -1f;                                          // a right turn: how far into the junction to wait for a gap in the oncoming traffic
        float two = 0f;                                            // the last `two` metres are two lanes wide (FULL = all of it)
        float twoIn = 0f;                                          // and so are the first `twoIn` metres: two lanes come out of the junction and merge
        static final float FULL = 1e6f;
        boolean wide(float at) { return (two > 0f && at >= len - two) || at < twoIn; }
        float[] xS = new float[0]; int[] xI = new int[0];          // crossings this link runs over: where, which
        String road = "";
        /** Position `d` metres along -> out[0] = a, out[1] = c, out[2] = heading (radians, board frame). */
        void at(float d, float[] out) {
            int n = s.length;
            if (d <= 0f) { out[0] = a[0]; out[1] = c[0]; out[2] = (float) Math.atan2(c[1] - c[0], a[1] - a[0]); return; }
            if (d >= len) { out[0] = a[n - 1]; out[1] = c[n - 1]; out[2] = (float) Math.atan2(c[n - 1] - c[n - 2], a[n - 1] - a[n - 2]); return; }
            int lo = 0, hi = n - 1;
            while (hi - lo > 1) { int mid = (lo + hi) >>> 1; if (s[mid] <= d) lo = mid; else hi = mid; }
            float f = (d - s[lo]) / (s[hi] - s[lo]);
            out[0] = a[lo] + (a[hi] - a[lo]) * f; out[1] = c[lo] + (c[hi] - c[lo]) * f; out[2] = (float) Math.atan2(c[hi] - c[lo], a[hi] - a[lo]);
        }
    }
    Seg[] seg = new Seg[0];
    int nLane;
    private final HashMap<Integer, Integer> laneIdx = new HashMap<Integer, Integer>();
    int lane(int id) { Integer i = laneIdx.get(id); return i == null ? -1 : i; }

    static final byte X_ZEBRA = 0, X_SIGNALS = 1, X_TRAILX = 2, X_UNMARKED = 3;
    static final class Cross { byte kind; char ph = ' '; float w, len, ma, mc; float[] a, c; }
    Cross[] cross = new Cross[0];

    /** Signal lanterns: where to draw the light (picture px), and which lane's stop line or which crossing it is for. */
    float[] sigX = new float[0], sigY = new float[0]; int[] sigSeg = new int[0], sigCross = new int[0];
    float[] sigDy = new float[0];                                // how far apart a lantern's aspects are, in board pixels (red above, green below)

    static final class BusRoute { int[] segs; int stopSeg; float stopS; }
    final HashMap<String, BusRoute> busRoute = new HashMap<String, BusRoute>();

    // ------------------------------------------------------------------ footpaths
    static final byte P_SIDEWALK = 0, P_PATH = 1, P_TRAIL = 2, P_ZEBRA = 3, P_SIGNALS = 4, P_TRAILX = 5, P_UNMARKED = 6, P_STEPS = 7, P_ESCALATOR = 8,
            P_STATION = 9, P_LANE = 10, P_LIFT = 11, P_PLATFORM = 12, P_YARD = 13;
    private static final String[] P_NAMES = {"sidewalk", "path", "trail", "zebra", "signals", "trailx", "unmarked", "steps", "escalator", "station", "lane", "lift", "platform", "yard"};
    private static final float[] P_RATE = {1f, 1f, 0.9f, 1f, 1f, 1f, 1f, 1.25f, 1.25f, 1f, 1.7f, 1f, 1f, 1f};
    private static final float[] P_FIXED = {0f, 0f, 0f, 4f, 22f, 4f, 14f, 6f, 6f, 0f, 0f, 40f, 0f, 0f};
    int pn;
    float[] pa = new float[0], pc = new float[0], pz = new float[0];
    int[][] padj = new int[0][]; byte[][] pkind = new byte[0][]; int[][] pcross = new int[0][];
    private float[][] pcost = new float[0][];
    int[] portals = new int[0]; boolean[] portalTrail = new boolean[0];
    int homeNode = -1, doorNode = -1;
    final HashMap<String, Integer> stopNode = new HashMap<String, Integer>();
    int[] platU = new int[0], platD = new int[0];
    private final HashMap<Integer, int[]> routes = new HashMap<Integer, int[]>();
    private float[] dj; private int[] prev; private boolean[] done;

    /** The cheapest way on foot from one footpath node to another (a list of nodes), or null. */
    int[] route(int from, int to) {
        if (from < 0 || to < 0 || from >= pn || to >= pn) return null;
        int key = from * 4096 + to;
        int[] r = routes.get(key);
        if (r != null) return r.length == 0 ? null : r;
        if (dj == null) { dj = new float[pn]; prev = new int[pn]; done = new boolean[pn]; }
        java.util.Arrays.fill(dj, Float.MAX_VALUE); java.util.Arrays.fill(done, false);
        dj[from] = 0f; prev[from] = -1;
        while (true) {
            int u = -1; float best = Float.MAX_VALUE;
            for (int i = 0; i < pn; i++) if (!done[i] && dj[i] < best) { best = dj[i]; u = i; }
            if (u < 0 || u == to) break;
            done[u] = true;
            int[] nb = padj[u]; float[] cs = pcost[u];
            for (int q = 0; q < nb.length; q++) { float d = best + cs[q]; if (d < dj[nb[q]]) { dj[nb[q]] = d; prev[nb[q]] = u; } }
        }
        if (dj[to] == Float.MAX_VALUE) { routes.put(key, new int[0]); return null; }
        int n = 1; for (int u = to; prev[u] >= 0; u = prev[u]) n++;
        r = new int[n];
        for (int u = to, i = n - 1; i >= 0; u = prev[u], i--) r[i] = u;
        if (routes.size() > 600) routes.clear();
        routes.put(key, r);
        return r;
    }
    /** Metres along a route. */
    float routeLen(int[] r) {
        float d = 0f;
        if (r != null) for (int i = 1; i < r.length; i++) d += (float) Math.hypot(pa[r[i]] - pa[r[i - 1]], pc[r[i]] - pc[r[i - 1]]);
        return d;
    }
    /** What kind of path joins two neighbouring nodes (P_*), and the crossing it is, if it is one (-1 otherwise). */
    byte kindOf(int u, int v) { int[] nb = padj[u]; for (int q = 0; q < nb.length; q++) if (nb[q] == v) return pkind[u][q]; return P_PATH; }
    int crossOf(int u, int v) { int[] nb = padj[u]; for (int q = 0; q < nb.length; q++) if (nb[q] == v) return pcross[u][q]; return -1; }

    // ------------------------------------------------------------------ parking bays, places, measured flows
    float[] stA = new float[0], stC = new float[0], stH = new float[0]; int[] stNode = new int[0];

    static final class Poi {
        String name = "", kind = "", addr = "", phone = "", web = "", conf = "", note = "";
        float a, c, z, x, y; int node = -1;
        int[][][] hours;                 // [day Mon..Sun][span][open, close] in minutes, or null when nobody has listed them
    }
    Poi[] pois = new Poi[0];

    /** Vehicles entering per quarter hour on the five measured approaches: [day type 0 weekday, 1 Saturday, 2 Sunday][approach][96]. */
    static final String[] APPROACH = {"hs_n", "hs_s", "pr_e", "pr_w", "ms_w"};
    int hi = 1;                          // 2 when every picture also exists at twice the size (st_*2.png)
    // How full the trains usually are when they leave here (people on board, by quarter of an hour: weekday / Saturday /
    // Sunday, to the city / outbound), and how many trains an hour were running when that was measured.
    final float[][][] loadMean = new float[3][2][96], loadRate = new float[3][2][96];
    int seats = 502, comfort = 1100; boolean hasLoad = false;
    /**
     * How full a train leaving at a given time is likely to be, 1..4 (plenty of seats, seats, standing, crowded), or 0 if
     * unknown. `perHour` is how many trains an hour run around then today: the usual number of people is shared among them.
     */
    int loadLevel(int day, int dir, int minuteOfDay, int perHour) {
        if (!hasLoad || day < 0 || day > 2 || dir < 0 || dir > 1) return 0;
        int q = Math.max(0, Math.min(95, minuteOfDay / 15));
        float load = loadMean[day][dir][q], then = loadRate[day][dir][q];
        if (load <= 0f) return 0;
        if (perHour > 0 && then > 0.2f) load *= Math.max(0.4f, Math.min(1.6f, then / perHour));
        return load <= seats * 0.5f ? 1 : load <= seats ? 2 : load <= (seats + comfort) * 0.5f ? 3 : 4;
    }
    /** The same four steps from a live GTFS-Realtime occupancy status (0 if it says nothing useful). */
    static int levelOf(int occupancyStatus) {
        switch (occupancyStatus) { case 0: case 1: return 1; case 2: return 2; case 3: return 3; case 4: case 5: case 6: return 4; default: return 0; }
    }
    final float[][][] flowQ = new float[3][APPROACH.length][96];
    // junction tables, worked out by Town (see Town.zone and Town.holdAt) and kept with the board
    float[][] zoneTab; int[] linkNo; int nLink; float[] holdTab; float[][] box;
    final int[] flowSeg = new int[APPROACH.length], liveLink = new int[APPROACH.length];
    int[] minorSeg = new int[0]; float minorPerDay = 300f;
    /** Train passengers per hour: [day type][0 citybound, 1 outbound][0 on, 1 off, 2 trains][24]. */
    final float[][][][] pax = new float[3][2][3][24];

    // ------------------------------------------------------------------ reading it

    private static float[] col(JSONArray pts, int k) throws Exception {
        float[] o = new float[pts.length()];
        for (int i = 0; i < o.length; i++) o[i] = (float) pts.getJSONArray(i).getDouble(k);
        return o;
    }
    private static float[] run(float[] a, float[] c) {
        float[] s = new float[a.length];
        for (int i = 1; i < a.length; i++) s[i] = s[i - 1] + (float) Math.hypot(a[i] - a[i - 1], c[i] - c[i - 1]);
        return s;
    }
    private static void sheet(Sheet s, JSONObject j) throws Exception {
        s.cw = j.getJSONArray("cell").getInt(0); s.ch = j.getJSONArray("cell").getInt(1);
        s.ox = (float) j.getJSONArray("origin").getDouble(0); s.oy = (float) j.getJSONArray("origin").getDouble(1);
        s.n = j.optInt("n", 1); s.cols = j.optInt("cols", 1); s.frames = j.optInt("frames", 1); s.colours = j.optInt("colours", 1); s.len = (float) j.optDouble("len", 0);
    }
    private static boolean cuts(float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy) {
        float d1 = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax), d2 = (bx - ax) * (dy - ay) - (by - ay) * (dx - ax);
        float d3 = (dx - cx) * (ay - cy) - (dy - cy) * (ax - cx), d4 = (dx - cx) * (by - cy) - (dy - cy) * (bx - cx);
        return d1 * d2 < 0f && d3 * d4 < 0f;
    }
    /** Where along polyline (pa, pc) it first crosses polyline (qa, qc): metres along the first, or -1. */
    private static float crossing(float[] a, float[] c, float[] s, float[] qa, float[] qc) {
        for (int i = 1; i < a.length; i++) for (int j = 1; j < qa.length; j++) {
            if (!cuts(a[i - 1], c[i - 1], a[i], c[i], qa[j - 1], qc[j - 1], qa[j], qc[j])) continue;
            float rx = a[i] - a[i - 1], ry = c[i] - c[i - 1], sx = qa[j] - qa[j - 1], sy = qc[j] - qc[j - 1];
            float den = rx * sy - ry * sx;
            float t = den == 0f ? 0f : ((qa[j - 1] - a[i - 1]) * sy - (qc[j - 1] - c[i - 1]) * sx) / den;
            return s[i - 1] + (s[i] - s[i - 1]) * t;
        }
        return -1f;
    }

    static Board load(Context ctx) throws Exception {
        InputStream is = ctx.getAssets().open("st_board.json");
        ByteArrayOutputStream bo = new ByteArrayOutputStream(262144);
        byte[] buf = new byte[32768]; int n;
        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        is.close();
        JSONObject j = new JSONObject(new String(bo.toByteArray(), "UTF-8"));
        Board b = new Board();
        b.w = j.getJSONArray("size").getInt(0); b.h = j.getJSONArray("size").getInt(1);
        b.hi = j.optInt("hi", 1);
        JSONObject ld = j.optJSONObject("load");
        if (ld != null) {
            b.seats = ld.optInt("seats", 502); b.comfort = ld.optInt("comfort", 1100);
            JSONObject lq = ld.getJSONObject("q"); String[] dk = {"wd", "sa", "su"}, dr = {"U", "D"};
            for (int d = 0; d < 3; d++) for (int r = 0; r < 2; r++) {
                JSONObject o = lq.getJSONObject(dk[d]).getJSONObject(dr[r]); JSONArray la = o.getJSONArray("load"), ra = o.getJSONArray("rate");
                for (int i = 0; i < 96 && i < la.length(); i++) { b.loadMean[d][r][i] = (float) la.getDouble(i); b.loadRate[d][r][i] = (float) ra.getDouble(i); }
            }
            b.hasLoad = true;
        }
        b.ppm = (float) j.getDouble("ppm"); b.ang = (float) j.getDouble("ang"); b.deck = (float) j.getDouble("deck"); b.top = (float) j.getDouble("top");
        JSONObject cam = j.getJSONObject("cam"), brd = j.getJSONObject("board");
        b.u0 = (float) cam.getDouble("u0"); b.v1 = (float) cam.getDouble("v1"); b.sin = (float) cam.getDouble("sin"); b.cos = (float) cam.getDouble("cos");
        b.a0 = (float) brd.getDouble("a0"); b.a1 = (float) brd.getDouble("a1"); b.c0 = (float) brd.getDouble("c0"); b.c1 = (float) brd.getDouble("c1");
        JSONArray cn = j.getJSONArray("corners");
        for (int i = 0; i < 4; i++) { b.hullX[i] = (float) cn.getJSONArray(i).getDouble(0); b.hullY[i] = (float) cn.getJSONArray(i).getDouble(1); }

        JSONObject veh = j.getJSONObject("veh"), ppl = j.getJSONObject("people");
        sheet(b.bus, veh.getJSONObject("bus")); sheet(b.auto, veh.getJSONObject("auto")); 
        String[] fleets = {"hcmt", "vloc"};
        for (int i = 0; i < 2; i++) {
            JSONObject fj = veh.getJSONObject(fleets[i]); sheet(b.fleet[i], fj);
            b.fleetPitch[i] = (float) fj.getDouble("pitch");
            JSONArray la = fj.getJSONArray("layout"); b.fleetLayout[i] = new int[la.length()];
            for (int q = 0; q < la.length(); q++) b.fleetLayout[i][q] = la.getInt(q);
        }
        JSONObject fr = j.optJSONObject("fronts");
        for (int i = 0; i < 2 && fr != null; i++) {
            JSONObject o = fr.optJSONObject(String.valueOf(i));
            if (o == null) continue;
            b.frontCw = o.getInt("cw"); b.frontPad = o.optInt("pad", 1); b.frontH[i] = o.getInt("h");
            JSONArray ya = o.getJSONArray("y"); b.frontY[i] = new int[ya.length()];
            for (int q = 0; q < ya.length(); q++) b.frontY[i][q] = ya.getInt(q);
        }
        sheet(b.ped, ppl.getJSONObject("ped")); sheet(b.run, ppl.getJSONObject("run")); sheet(b.bike, ppl.getJSONObject("bike"));

        // --- cut-outs, and a grid to find the ones near a sprite
        JSONObject cut = j.getJSONObject("cut"); JSONArray objs = cut.getJSONArray("objs");
        b.cutW = cut.getJSONArray("size").getInt(0); b.cutH = cut.getJSONArray("size").getInt(1);
        b.cutPageY = new int[]{0}; b.cutPageH = new int[]{b.cutH};
        JSONArray pg = cut.optJSONArray("pages"), grid = cut.optJSONArray("grid");
        if (pg != null && grid != null && pg.length() == grid.getInt(0) * grid.getInt(1)) {
            b.cutGX = grid.getInt(0); b.cutGY = grid.getInt(1);
            b.cutPageY = new int[pg.length()]; b.cutPageH = new int[pg.length()];
            for (int i = 0; i < pg.length(); i++) { b.cutPageY[i] = pg.getJSONArray(i).getInt(0); b.cutPageH[i] = pg.getJSONArray(i).getInt(1); }
        }
        b.nObj = objs.length();
        b.ox = new int[b.nObj]; b.oy = new int[b.nObj]; b.ow = new int[b.nObj]; b.oh = new int[b.nObj]; b.oax = new int[b.nObj]; b.oay = new int[b.nObj];
        b.og = new float[b.nObj][]; b.okind = new byte[b.nObj]; b.seen = new int[b.nObj];
        b.gw = (b.w + CELL - 1) / CELL; b.gh = (b.h + CELL - 1) / CELL;
        ArrayList<ArrayList<Integer>> cells = new ArrayList<ArrayList<Integer>>();
        for (int i = 0; i < b.gw * b.gh; i++) cells.add(new ArrayList<Integer>());
        for (int k = 0; k < b.nObj; k++) {
            JSONObject o = objs.getJSONObject(k); JSONArray at = o.getJSONArray("at"), aa = o.getJSONArray("a"), g = o.getJSONArray("g");
            b.ox[k] = at.getInt(0); b.oy[k] = at.getInt(1); b.ow[k] = at.getInt(2); b.oh[k] = at.getInt(3); b.oax[k] = aa.getInt(0); b.oay[k] = aa.getInt(1);
            float[] e = new float[g.length()];
            for (int i = 0; i < e.length; i++) e[i] = (float) g.getDouble(i);
            b.og[k] = e;
            String kind = o.optString("k");
            b.okind[k] = "platform".equals(kind) || "escalator".equals(kind) ? K_PLATFORM : "shell".equals(kind) ? K_SHELL : K_OTHER;
            for (int cy = b.oy[k] / CELL; cy <= Math.min(b.gh - 1, (b.oy[k] + b.oh[k] - 1) / CELL); cy++)
                for (int cx = b.ox[k] / CELL; cx <= Math.min(b.gw - 1, (b.ox[k] + b.ow[k] - 1) / CELL); cx++) cells.get(cy * b.gw + cx).add(k);
        }
        b.grid = new int[b.gw * b.gh][];
        for (int i = 0; i < b.grid.length; i++) { ArrayList<Integer> l = cells.get(i); b.grid[i] = new int[l.size()]; for (int q = 0; q < l.size(); q++) b.grid[i][q] = l.get(q); }

        // --- tracks, stops, walks
        JSONObject tr = j.getJSONObject("tracks"), walks = j.getJSONObject("walks"), stops = j.getJSONObject("stops"), rs = j.getJSONObject("row_stop"), plat = j.getJSONObject("plat");
        for (int r = 0; r < Transit.ROWS; r++) {
            JSONObject t = tr.optJSONObject(String.valueOf(r));
            if (t == null) continue;
            Track k = new Track();
            k.train = "train".equals(t.getString("kind"));
            float z = (float) t.getDouble("z");
            float[] a = col(t.getJSONArray("pts"), 0), c = col(t.getJSONArray("pts"), 1);
            int np = a.length;
            k.s = run(a, c); k.len = k.s[np - 1]; k.stop = (float) t.getDouble("stop");
            k.x = new float[np]; k.y = new float[np]; k.h = new float[np]; k.g = new float[np];
            for (int i = 0; i < np; i++) {
                k.x[i] = b.px(a[i], c[i]); k.y[i] = b.py(a[i], c[i], z); k.g[i] = gd(a[i], c[i]);
                int p = Math.max(0, i - 2), q = Math.min(np - 1, i + 2);
                k.h[i] = ((b.heading(a[q] - a[p], c[q] - c[p]) % 360f) + 360f) % 360f;
            }
            JSONObject rt = t.getJSONObject("route");
            k.routeImg = rt.getString("img"); k.rx = rt.getJSONArray("at").getInt(0); k.ry = rt.getJSONArray("at").getInt(1);
            b.tracks[r] = k;
            String wk = k.train ? (r == 0 ? "plat7" : "plat8") : rs.getString(String.valueOf(r));
            JSONObject wo = walks.optJSONObject(wk);
            if (wo != null) {
                JSONArray wp = wo.getJSONArray("pts"); String vis = wo.getString("vis");
                Walk wl = new Walk(); int nw = wp.length();
                wl.x = new float[nw]; wl.y = new float[nw]; wl.s = new float[nw]; wl.vis = new boolean[nw]; wl.m = (float) wo.getDouble("m");
                float pa0 = 0, pc0 = 0, pz0 = 0;
                for (int i = 0; i < nw; i++) {
                    JSONArray q = wp.getJSONArray(i);
                    float a_ = (float) q.getDouble(0), c_ = (float) q.getDouble(1), z_ = (float) q.getDouble(2);
                    wl.x[i] = b.px(a_, c_); wl.y[i] = b.py(a_, c_, z_ + 0.25f); wl.vis[i] = i < vis.length() && vis.charAt(i) == '1';
                    if (i > 0) wl.s[i] = wl.s[i - 1] + (float) Math.sqrt((a_ - pa0) * (a_ - pa0) + (c_ - pc0) * (c_ - pc0) + (z_ - pz0) * (z_ - pz0));
                    pa0 = a_; pc0 = c_; pz0 = z_;
                }
                b.walk[r] = wl;
            }
            if (k.train) {
                JSONArray sp = plat.getJSONArray(String.valueOf(r));
                b.stopX[r] = b.px((float) sp.getDouble(0), (float) sp.getDouble(1)); b.stopY[r] = b.py((float) sp.getDouble(0), (float) sp.getDouble(1), b.top);
            } else {
                JSONArray sp = stops.getJSONArray(wk);
                b.stopX[r] = b.px((float) sp.getDouble(0), (float) sp.getDouble(1)); b.stopY[r] = b.py((float) sp.getDouble(0), (float) sp.getDouble(1), 0f);
            }
        }
        JSONObject home = j.getJSONObject("home");
        b.homeA = (float) home.getJSONArray("at").getDouble(0); b.homeC = (float) home.getJSONArray("at").getDouble(1);
        b.homeX = b.px(b.homeA, b.homeC); b.homeY = b.py(b.homeA, b.homeC, (float) home.getDouble("top"));
        b.homeNode = home.optInt("node", -1); b.doorNode = home.optInt("door", -1);

        // --- lanes, then the links through the junctions
        JSONArray lanes = j.getJSONArray("lanes"), links = j.getJSONArray("links");
        b.nLane = lanes.length();
        b.seg = new Seg[b.nLane + links.length()];
        for (int i = 0; i < b.nLane; i++) {
            JSONObject l = lanes.getJSONObject(i); Seg s = new Seg();
            s.id = l.getInt("id"); s.a = col(l.getJSONArray("pts"), 0); s.c = col(l.getJSONArray("pts"), 1); s.s = run(s.a, s.c); s.len = s.s[s.s.length - 1];
            s.v = (float) l.getDouble("v"); s.entry = l.optBoolean("entry"); s.inner = l.optBoolean("inner"); s.road = l.optString("road");
            s.two = (float) l.optDouble("two", 0);
            if (s.two > s.len - 1f) s.two = Seg.FULL;
            String e = l.getString("end");
            s.end = "signals".equals(e) ? END_SIGNALS : "giveway".equals(e) ? END_GIVEWAY : "exit".equals(e) ? END_EXIT : END_FREE;
            String ph = l.optString("ph"); if (ph.length() > 0) s.ph = ph.charAt(0);
            JSONArray mk = l.getJSONArray("marks");
            s.markS = new float[mk.length()]; s.markK = new byte[mk.length()]; s.markX = new int[mk.length()];
            for (int q = 0; q < mk.length(); q++) {
                JSONObject m = mk.getJSONObject(q); String kd = m.getString("kind");
                s.markS[q] = (float) m.getDouble("s"); s.markX[q] = m.optInt("x", -1);
                s.markK[q] = "zebra".equals(kd) ? M_ZEBRA : "pedsig".equals(kd) ? M_PEDSIG : "trailx".equals(kd) ? M_TRAILX : M_HUMP;
            }
            b.seg[i] = s; b.laneIdx.put(s.id, i);
        }
        ArrayList<ArrayList<Integer>> outs = new ArrayList<ArrayList<Integer>>();
        for (int i = 0; i < b.nLane; i++) outs.add(new ArrayList<Integer>());
        for (int i = 0; i < links.length(); i++) {
            JSONObject l = links.getJSONObject(i); Seg s = new Seg(); int k = b.nLane + i;
            s.link = true; s.id = k; s.a = col(l.getJSONArray("pts"), 0); s.c = col(l.getJSONArray("pts"), 1); s.s = run(s.a, s.c); s.len = Math.max(0.5f, s.s[s.s.length - 1]);
            s.from = b.lane(l.getInt("from")); int to = b.lane(l.getInt("to"));
            s.turn = l.getString("turn").charAt(0); s.next = new int[]{to}; s.nextP = new float[]{(float) l.getDouble("p")};
            s.v = s.turn == 'S' ? Math.min(b.seg[s.from].v, b.seg[to].v) : 5.2f; s.end = END_FREE;
            if (s.turn == 'S' && b.seg[s.from].two > 0f) {                 // straight on out of two lanes: two abreast through the junction,
                s.two = Seg.FULL;                                             // merging over the first 30 m beyond if the road there is one lane
                if (b.seg[to].two != Seg.FULL) b.seg[to].twoIn = Math.min(30f, b.seg[to].len * 0.5f);
            }
            b.seg[k] = s; outs.get(s.from).add(k);
        }
        for (int i = 0; i < b.nLane; i++) {
            ArrayList<Integer> o = outs.get(i); Seg s = b.seg[i];
            s.next = new int[o.size()]; s.nextP = new float[o.size()];
            for (int q = 0; q < o.size(); q++) { s.next[q] = o.get(q); s.nextP[q] = b.seg[o.get(q)].nextP[0]; }
            if (s.next.length == 0) s.end = END_EXIT;
        }
        // which links get in each other's way: their paths cross, or they run into the same lane from different ones
        for (int i = b.nLane; i < b.seg.length; i++) {
            Seg p = b.seg[i]; ArrayList<float[]> foe = new ArrayList<float[]>();
            for (int k = b.nLane; k < b.seg.length; k++) {
                Seg q = b.seg[k];
                if (k == i || q.from == p.from) continue;
                if (Math.hypot(p.a[0] - q.a[0], p.c[0] - q.c[0]) > 60f) continue;
                boolean merge = q.next[0] == p.next[0];
                float at = crossing(p.a, p.c, p.s, q.a, q.c), theirs = crossing(q.a, q.c, q.s, p.a, p.c);
                if (merge) { at = at < 0f ? p.len : at; theirs = theirs < 0f ? q.len : theirs; }
                else if (at < 0f || theirs < 0f) continue;
                foe.add(new float[]{k, at, theirs, merge ? 1f : 0f});
                // a right turn waits inside the junction, just short of the first oncoming stream it has to cross
                // (where that stream is two lanes wide its kerb lane runs 3 m to the left of the path measured here, which
                // may be the nearer side: stand clear of both)
                if (p.turn == 'R' && !merge && q.turn != 'R') {
                    Seg qs = b.seg[q.from], qd = b.seg[q.next[0]]; float back = (q.two > 0f || qs.two > 0f || qd.two > 0f || qd.twoIn > 0f) ? 6.6f : 3.4f;
                    p.hold = p.hold < 0f ? Math.max(0.5f, at - back) : Math.min(p.hold, Math.max(0.5f, at - back));
                }
            }
            int n2 = foe.size();
            p.foe = new int[n2]; p.foeAt = new float[n2]; p.foeTheirs = new float[n2]; p.foeMerge = new boolean[n2];
            for (int q = 0; q < n2; q++) { float[] f = foe.get(q); p.foe[q] = (int) f[0]; p.foeAt[q] = f[1]; p.foeTheirs[q] = f[2]; p.foeMerge[q] = f[3] > 0f; }
        }

        // --- crossings; the ones a link runs over
        JSONArray cr = j.getJSONArray("cross");
        b.cross = new Cross[cr.length()];
        for (int i = 0; i < b.cross.length; i++) {
            JSONObject o = cr.getJSONObject(i); Cross x = new Cross(); String kd = o.getString("kind");
            x.kind = "zebra".equals(kd) ? X_ZEBRA : "signals".equals(kd) ? X_SIGNALS : "trailx".equals(kd) ? X_TRAILX : X_UNMARKED;
            String ph = o.optString("ph"); if (ph.length() > 0) x.ph = ph.charAt(0);
            x.w = (float) o.getDouble("w"); x.a = col(o.getJSONArray("pts"), 0); x.c = col(o.getJSONArray("pts"), 1);
            x.len = run(x.a, x.c)[x.a.length - 1]; x.ma = (x.a[0] + x.a[x.a.length - 1]) / 2f; x.mc = (x.c[0] + x.c[x.c.length - 1]) / 2f;
            b.cross[i] = x;
        }
        for (int i = 0; i < b.seg.length; i++) {
            Seg p = b.seg[i]; ArrayList<Float> xs = new ArrayList<Float>(); ArrayList<Integer> xi = new ArrayList<Integer>();
            for (int k = 0; k < b.cross.length; k++) {
                if (b.cross[k].kind == X_UNMARKED) continue;
                boolean marked = false;
                for (int q = 0; q < p.markX.length; q++) if (p.markX[q] == k) marked = true;
                if (marked) continue;
                float d = crossing(p.a, p.c, p.s, b.cross[k].a, b.cross[k].c);
                if (d >= 0f) { xs.add(d); xi.add(k); }
            }
            p.xS = new float[xs.size()]; p.xI = new int[xs.size()];
            for (int q = 0; q < p.xS.length; q++) { p.xS[q] = xs.get(q); p.xI[q] = xi.get(q); }
        }
        JSONArray sg = j.getJSONArray("signals");
        b.sigX = new float[sg.length()]; b.sigY = new float[sg.length()]; b.sigSeg = new int[sg.length()]; b.sigCross = new int[sg.length()];
        b.sigDy = new float[sg.length()];
        for (int i = 0; i < sg.length(); i++) {
            JSONObject o = sg.getJSONObject(i); JSONArray at = o.getJSONArray("at"); float z = (float) o.getDouble("z");
            b.sigX[i] = b.px((float) at.getDouble(0), (float) at.getDouble(1)); b.sigY[i] = b.py((float) at.getDouble(0), (float) at.getDouble(1), z);
            b.sigSeg[i] = o.has("lane") ? b.lane(o.getInt("lane")) : -1; b.sigCross[i] = o.optInt("cross", -1);
            b.sigDy[i] = (float) o.optDouble("h", 0.0) * b.cos * b.ppm;
        }
        // --- bus routes: the lanes in order, with the link between each pair
        JSONObject bu = j.getJSONObject("bus");
        for (java.util.Iterator<String> it = bu.keys(); it.hasNext(); ) {
            String key = it.next(); JSONObject o = bu.getJSONObject(key); JSONArray ls = o.getJSONArray("lanes");
            ArrayList<Integer> seq = new ArrayList<Integer>(); boolean ok = true;
            for (int q = 0; q < ls.length() && ok; q++) {
                int li = b.lane(ls.getInt(q));
                if (li < 0) { ok = false; break; }
                if (q > 0) {
                    int prevLane = seq.get(seq.size() - 1), via = -1;
                    for (int k : b.seg[prevLane].next) if (b.seg[k].next[0] == li) via = k;
                    if (via < 0) { ok = false; break; }
                    seq.add(via);
                }
                seq.add(li);
            }
            if (!ok) continue;
            BusRoute br = new BusRoute();
            br.segs = new int[seq.size()];
            for (int q = 0; q < br.segs.length; q++) br.segs[q] = seq.get(q);
            br.stopSeg = b.lane(o.getJSONArray("stop").getInt(0)); br.stopS = (float) o.getJSONArray("stop").getDouble(1);
            b.busRoute.put(key, br);
        }

        // --- footpaths
        JSONObject ped = j.getJSONObject("ped"); JSONArray nodes = ped.getJSONArray("nodes"), edges = ped.getJSONArray("edges");
        b.pn = nodes.length();
        b.pa = col(nodes, 0); b.pc = col(nodes, 1); b.pz = col(nodes, 2);
        ArrayList<ArrayList<int[]>> adj = new ArrayList<ArrayList<int[]>>();
        for (int i = 0; i < b.pn; i++) adj.add(new ArrayList<int[]>());
        for (int i = 0; i < edges.length(); i++) {
            JSONArray e = edges.getJSONArray(i); int u = e.getInt(0), v = e.getInt(1); String kd = e.getString(2);
            int kind = P_PATH;
            for (int q = 0; q < P_NAMES.length; q++) if (P_NAMES[q].equals(kd)) kind = q;
            int xc = -1;
            if (kind == P_ZEBRA || kind == P_SIGNALS || kind == P_TRAILX || kind == P_UNMARKED) {       // which crossing this stretch is
                float ma = (b.pa[u] + b.pa[v]) / 2f, mc = (b.pc[u] + b.pc[v]) / 2f, best = 9f;
                for (int k = 0; k < b.cross.length; k++) {
                    float d = (float) Math.hypot(b.cross[k].ma - ma, b.cross[k].mc - mc);
                    if (d < best) { best = d; xc = k; }
                }
            }
            adj.get(u).add(new int[]{v, kind, xc}); adj.get(v).add(new int[]{u, kind, xc});
        }
        b.padj = new int[b.pn][]; b.pkind = new byte[b.pn][]; b.pcross = new int[b.pn][]; b.pcost = new float[b.pn][];
        for (int i = 0; i < b.pn; i++) {
            ArrayList<int[]> l = adj.get(i); int m = l.size();
            b.padj[i] = new int[m]; b.pkind[i] = new byte[m]; b.pcross[i] = new int[m]; b.pcost[i] = new float[m];
            for (int q = 0; q < m; q++) {
                int v = l.get(q)[0], kind = l.get(q)[1];
                b.padj[i][q] = v; b.pkind[i][q] = (byte) kind; b.pcross[i][q] = l.get(q)[2];
                b.pcost[i][q] = (float) Math.hypot(b.pa[v] - b.pa[i], b.pc[v] - b.pc[i]) * P_RATE[kind] + P_FIXED[kind];
            }
        }
        JSONArray po = ped.getJSONArray("portals");
        b.portals = new int[po.length()]; b.portalTrail = new boolean[po.length()];
        for (int i = 0; i < po.length(); i++) { b.portals[i] = po.getJSONObject(i).getInt("node"); b.portalTrail[i] = "trail".equals(po.getJSONObject(i).optString("kind")); }
        JSONObject ps = ped.getJSONObject("stops");
        for (java.util.Iterator<String> it = ps.keys(); it.hasNext(); ) { String key = it.next(); b.stopNode.put(key, ps.getInt(key)); }
        JSONArray pu = ped.getJSONObject("plat").getJSONArray("U"), pd = ped.getJSONObject("plat").getJSONArray("D");
        b.platU = new int[pu.length()]; b.platD = new int[pd.length()];
        for (int i = 0; i < b.platU.length; i++) b.platU[i] = pu.getInt(i);
        for (int i = 0; i < b.platD.length; i++) b.platD[i] = pd.getInt(i);

        // --- bays and places
        JSONArray st = j.getJSONArray("stalls");
        b.stA = col(st, 0); b.stC = col(st, 1); b.stH = col(st, 2); b.stNode = new int[st.length()];
        for (int i = 0; i < st.length(); i++) b.stNode[i] = st.getJSONArray(i).getInt(3);
        JSONArray pj = j.getJSONArray("pois");
        b.pois = new Poi[pj.length()];
        for (int i = 0; i < b.pois.length; i++) {
            JSONObject o = pj.getJSONObject(i); Poi p = new Poi();
            p.name = o.getString("n"); p.kind = o.optString("k"); p.addr = o.optString("addr"); p.phone = o.optString("ph"); p.web = o.optString("web");
            p.conf = o.optString("conf"); p.note = o.optString("note"); p.node = o.optInt("node", -1);
            p.a = (float) o.getJSONArray("at").getDouble(0); p.c = (float) o.getJSONArray("at").getDouble(1); p.z = (float) o.optDouble("z", 5.0);
            p.x = b.px(p.a, p.c); p.y = b.py(p.a, p.c, p.z);
            JSONArray hw = o.optJSONArray("h");
            if (hw != null && hw.length() == 7) {
                p.hours = new int[7][][];
                for (int d = 0; d < 7; d++) {
                    JSONArray sp = hw.getJSONArray(d); p.hours[d] = new int[sp.length()][2];
                    for (int q = 0; q < sp.length(); q++) { p.hours[d][q][0] = sp.getJSONArray(q).getInt(0); p.hours[d][q][1] = sp.getJSONArray(q).getInt(1); }
                }
            }
            b.pois[i] = p;
        }

        // --- measured traffic and train loads
        JSONObject fl = j.getJSONObject("flow"), fq = fl.getJSONObject("q"), fln = fl.getJSONObject("lane"), flv = fl.optJSONObject("live");
        String[] days = {"wd", "sa", "su"};
        for (int k = 0; k < APPROACH.length; k++) {
            b.flowSeg[k] = fln.has(APPROACH[k]) ? b.lane(fln.getInt(APPROACH[k])) : -1;
            b.liveLink[k] = flv == null ? 0 : flv.optInt(APPROACH[k], 0);
            for (int d = 0; d < 3; d++) {
                JSONArray q = fq.getJSONObject(days[d]).optJSONArray(APPROACH[k]);
                if (q != null) for (int i = 0; i < 96 && i < q.length(); i++) b.flowQ[d][k][i] = (float) q.getDouble(i);
            }
        }
        JSONArray mn = fl.getJSONArray("minor");
        ArrayList<Integer> ml = new ArrayList<Integer>();
        for (int i = 0; i < mn.length(); i++) { int li = b.lane(mn.getInt(i)); if (li >= 0) ml.add(li); }
        b.minorSeg = new int[ml.size()];
        for (int i = 0; i < b.minorSeg.length; i++) b.minorSeg[i] = ml.get(i);
        b.minorPerDay = (float) fl.optDouble("minor_per_day", 300);
        JSONObject px = j.optJSONObject("pax");
        String[] dir = {"U", "D"}, what = {"on", "off", "trains"};
        if (px != null) for (int d = 0; d < 3; d++) {
            JSONObject day = px.optJSONObject(days[d]);
            if (day == null) continue;
            for (int u = 0; u < 2; u++) for (int f = 0; f < 3; f++) {
                JSONArray q = day.getJSONObject(dir[u]).getJSONArray(what[f]);
                for (int i = 0; i < 24; i++) b.pax[d][u][f][i] = (float) q.getDouble(i);
            }
        }
        return b;
    }

    // ------------------------------------------------------------------ opening hours

    /** Minutes into the week (Monday 0:00 = 0) for a calendar. */
    static int weekMinute(java.util.Calendar cal) {
        int d = (cal.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7;       // Monday = 0
        return d * 1440 + cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE);
    }
    /**
     * Is a place open at this minute of the week? Returns the minutes until it next changes: positive = open and
     * closing in that many, negative = closed and opening in that many, 0 = hours unknown, Integer.MIN_VALUE =
     * closed with nothing listed in the week ahead.
     */
    static int openFor(Poi p, int wm) {
        if (p.hours == null) return 0;
        int day = wm / 1440, min = wm % 1440;
        for (int back = 0; back <= 1; back++) {                           // today's spans, and yesterday's that run past midnight
            int d = (day - back + 7) % 7, m = min + back * 1440;
            for (int[] sp : p.hours[d]) if (m >= sp[0] && m < sp[1]) return sp[1] - m;
        }
        for (int ahead = 0; ahead < 8; ahead++) {
            int d = (day + ahead) % 7; int best = Integer.MAX_VALUE;
            for (int[] sp : p.hours[d]) { int until = ahead * 1440 + sp[0] - min; if (until > 0 && until < best) best = until; }
            if (best != Integer.MAX_VALUE) return -best;
        }
        return Integer.MIN_VALUE;
    }
}
