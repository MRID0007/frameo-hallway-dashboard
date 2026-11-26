package com.example.hallwayframe;

import android.content.Context;
import android.util.Log;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * Departures for the station: the published timetable (bundled, assets/timetable.txt) overlaid with
 * live predictions from the Transport Victoria GTFS-Realtime feeds (protobuf, decoded by hand). The rows, their
 * stops, routes and walks, the line names and the feed addresses are in assets/frame_config.json ({@link FrameConfig}).
 *
 * Trip ids are read the Transport Victoria way: a bus trip's route is the text between its first two dashes, and a
 * train trip id carries its line's code as "-<code>-". Stops are matched by stop_id.
 *
 * The live feed only lists a bus once its trip is under way, and drops individual trips in and out
 * between snapshots — so every row starts from the timetable, and a departure becomes "live" when a
 * prediction for the same trip id is (or recently was) in the feed. Cancelled / skipped trips are
 * removed. Only polls while active (screen awake): trains every 30 s, buses every 120 s (~1.6 MB).
 */
public class Transit {

    public interface Listener { void onTransit(); }

    /** One departure from one row's stop. */
    public static final class Dep {
        public long when;            // departure, epoch ms
        public boolean live;         // has a live prediction (otherwise timetable only)
        public boolean hasDelay;
        public int delay;            // seconds late (negative = early), when hasDelay
        public long cityAt;          // trains to the city: predicted arrival at the city, or 0
        public long arrAt;           // town centre buses: arrival at the town centre (timetable + live delay), or 0
        public boolean cancelled;    // in the timetable but cancelled / not stopping here today
        public String trip = "";
        public int perHour;          // how many services an hour this row has around its time today (from the timetable)
        public int occ = -1;         // live GTFS-Realtime occupancy status of its vehicle, or -1: the feeds carry none at present
        int row; long seen;

        /** The line's name for trains ("LINE A"), the route number for buses. */
        public String line() { return Anon.line(realLine()); }        // (only ever shown, so the demo names it here)
        private String realLine() {
            for (int i = 0; i < C.lineCodes.length; i++) if (trip.contains("-" + C.lineCodes[i] + "-")) return C.lineNames[i];
            int a = trip.indexOf('-'), c = a < 0 ? -1 : trip.indexOf('-', a + 1);
            return row >= TRAIN_ROWS && c > a ? trip.substring(a + 1, c) : "";
        }
    }

    /** Board rows (frame_config.json transit.rows): the train rows first, then the buses. */
    private static final FrameConfig C = FrameConfig.get();
    public static final String[] DEST = C.dest.clone();
    public static final String[][] ROUTES = C.routes.clone();
    public static final String[] WHERE = C.where.clone();
    public static final int TRAIN_ROWS = C.trainRows, ROWS = C.dest.length;

    /** A service alert that touches our train lines. */
    public static final class Alert {
        public String header = "";
        public long start, end;      // active period (0 / Long.MAX_VALUE if open-ended)
        public boolean activeNow() { long n = System.currentTimeMillis(); return start <= n && n <= end; }
    }
    /** timetable.txt numbers its rows per stop+route (tools/build_timetable.py); this maps them onto board rows. */
    private static final int[] ASSET_ROW = C.timetableRows;
    private static int assetRow(int i) { return i >= 0 && i < ASSET_ROW.length && ASSET_ROW[i] < ROWS ? ASSET_ROW[i] : -1; }

    /** Door-to-stop time per row, seconds (frame_config.json: walk_s). */
    public static final int[] WALK_S = C.walkS;

    private static final String KEY = Secrets.TRANSIT_KEY;     // secrets.properties: your Transport Victoria Open Data API key
    private static final long TRAIN_MS = 30000, BUS_MS = 120000, RETRY_MS = 20000, FRESH_MS = 300000;
    private static final long TRAIN_KEEP = 300000, BUS_KEEP = 480000, HORIZON_MS = 20L * 3600000L;
    private static final int KEEP_PER_ROW = 8;
    private static final long ALERT_MS = 300000, TT_CHECK_MS = 6L * 3600000L;
    /** Refreshed timetable published by the home server (see tools/refresh_timetable.sh); replaces the bundled asset. */
    private static final String TIMETABLE_URL = Net.HOME_URL + C.timetablePath;       // Home Assistant's /local, through Cloudflare

    /** Each row's stop ids, and the stops whose arrival time the city row also shows (frame_config.json transit.city). */
    private static final byte[][][] STOPS = bytes(C.stops);
    private static final byte[][] CITY = bytes(new String[][]{C.cityStops})[0];
    private static byte[][][] bytes(String[][] s) {
        byte[][][] b = new byte[s.length][][];
        for (int i = 0; i < s.length; i++) { b[i] = new byte[s[i].length][]; for (int k = 0; k < s[i].length; k++) b[i][k] = s[i][k].getBytes(); }
        return b;
    }

    private final Listener listener;
    private volatile Dep[][] board = new Dep[ROWS][0];
    private volatile long trainOk = 0, busOk = 0;
    private long trainNext = 0, busNext = 0;
    private volatile boolean active = true, running = true;

    // bundled timetable
    private final HashMap<String, HashSet<Integer>> services = new HashMap<String, HashSet<Integer>>();   // yyyymmdd -> active services
    private int[] tRow = new int[0], tSvc = new int[0], tMin = new int[0], tArr = new int[0];
    // V/Line trains that run through without stopping (the regional services): which services run each day, and when
    // each passes the middle of the platforms (worked out by tools/build_timetable.py)
    private final HashMap<String, HashSet<Integer>> vServices = new HashMap<String, HashSet<Integer>>();
    private int[] pRow = new int[0], pSvc = new int[0], pSec = new int[0], pCars = new int[0];
    private String[] pTrip = new String[0];
    public static final class Pass { public int row, cars; public long when; public String trip; }

    /** The V/Line trains due through within ten minutes either side of now. */
    public synchronized ArrayList<Pass> passes(long now) {
        ArrayList<Pass> out = new ArrayList<Pass>();
        if (pRow.length == 0) return out;
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd", Locale.US);
        Calendar cal = Calendar.getInstance();
        for (int d = -1; d <= 1; d++) {
            cal.setTimeInMillis(now); cal.add(Calendar.DAY_OF_YEAR, d);
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
            HashSet<Integer> svc = vServices.get(fmt.format(cal.getTime()));
            if (svc == null) continue;
            long midnight = cal.getTimeInMillis();
            for (int i = 0; i < pRow.length; i++) {
                if (!svc.contains(pSvc[i])) continue;
                long when = midnight + pSec[i] * 1000L;
                if (Math.abs(when - now) > 600000L) continue;
                Pass x = new Pass(); x.row = pRow[i]; x.cars = pCars[i]; x.when = when; x.trip = pTrip[i]; out.add(x);
            }
        }
        return out;
    }

    /** Read the V/Line lines of a timetable (W: the services of a day; P: a train through); returns how many trains. */
    private int parsePasses(InputStream in) throws IOException {
        ArrayList<int[]> rows = new ArrayList<int[]>(); ArrayList<String> trips = new ArrayList<String>();
        HashMap<String, HashSet<Integer>> days = new HashMap<String, HashSet<Integer>>();
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"), 65536);
            String ln;
            while ((ln = br.readLine()) != null) {
                if (ln.length() < 2 || (ln.charAt(0) != 'W' && ln.charAt(0) != 'P')) continue;
                String[] f = ln.split(" ");
                if (f[0].equals("W")) {
                    HashSet<Integer> sv = new HashSet<Integer>();
                    for (int i = 2; i < f.length; i++) sv.add(Integer.parseInt(f[i]));
                    days.put(f[1], sv);
                } else if (f[0].equals("P") && f.length >= 6) {
                    rows.add(new int[]{Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[5])}); trips.add(f[4]);
                }
            }
            br.close();
        } catch (RuntimeException e) { throw new IOException("bad V/Line lines: " + e); }
        int n = rows.size();
        if (n == 0) return 0;
        int[] r = new int[n], sv = new int[n], sc = new int[n], cr = new int[n];
        for (int i = 0; i < n; i++) { r[i] = rows.get(i)[0] == 0 ? 0 : 1; sv[i] = rows.get(i)[1]; sc[i] = rows.get(i)[2]; cr[i] = rows.get(i)[3]; }
        pRow = r; pSvc = sv; pSec = sc; pCars = cr; pTrip = trips.toArray(new String[n]);
        vServices.clear(); vServices.putAll(days);
        return n;
    }
    private final Context ctx;
    private volatile Alert[] alerts = new Alert[0];
    private long alertNext = 0, ttNext = 0;
    private volatile String timetableSource = "bundled";
    private String[] tTrip = new String[0];

    // live state: key "row|tripId"
    private final HashMap<String, Dep> trainSeen = new HashMap<String, Dep>(), busSeen = new HashMap<String, Dep>();
    private final HashMap<String, Long> done = new HashMap<String, Long>();       // already left: don't resurrect from the timetable
    private HashMap<String, Dep> cur;
    private HashSet<String> gone;                                   // being filled by the parse in progress
    private HashSet<String> goneTrain = new HashSet<String>(), goneBus = new HashSet<String>();   // cancelled / skipping us, per last snapshot

    private boolean isGone(String trip) { return goneTrain.contains(trip) || goneBus.contains(trip); }

    private byte[] b;
    private int pos;

    public Transit(Context c, Listener l) {
        listener = l; ctx = c.getApplicationContext();
        loadTimetable();
        rebuild(true, System.currentTimeMillis()); rebuild(false, System.currentTimeMillis());
    }

    public void setActive(boolean a) { active = a; }
    /** The system clock has been set (it starts months out after a cold boot): everything scheduled against the old one is due now. */
    public void clockChanged() { trainNext = 0; busNext = 0; alertNext = 0; ttNext = 0; }
    /** Per row: upcoming departures, soonest first (live where known, otherwise timetable). */
    public Dep[][] board() { return board; }
    public boolean trainFresh() { return System.currentTimeMillis() - trainOk < FRESH_MS; }
    public boolean busFresh() { return System.currentTimeMillis() - busOk < FRESH_MS; }
    /** Alerts on the Line A / Line B lines, current ones first (station car-park notices and the like are dropped). */
    public Alert[] alerts() { return Anon.on ? new Alert[0] : alerts; }      // (the demo leaves them out: they name stations)
    public String timetableSource() { return timetableSource; }

    /**
     * The latest departure in a row that still arrives at the end of its trip by arriveBy (rows that carry
     * arrival times only). Looks through the whole timetable, not just the next few. Null if none can make it.
     */
    public synchronized Dep latestArriving(int row, long arriveBy) {
        long now = System.currentTimeMillis();
        HashMap<String, Dep> all = merged(row, row + 1, now);
        Dep best = null;
        for (Dep d : all.values()) {
            if (d.cancelled || d.arrAt <= 0 || d.arrAt > arriveBy || d.when < now - 20000) continue;
            if (best == null || d.when > best.when) best = d;
        }
        return best;
    }

    /** The first departure in a row from now on, whatever its arrival — used when nothing arrives in time. */
    public synchronized Dep firstArriving(int row, long notBefore) {
        long now = System.currentTimeMillis();
        Dep best = null;
        for (Dep d : merged(row, row + 1, now).values()) {
            if (d.cancelled || d.arrAt <= 0 || d.when < notBefore) continue;
            if (best == null || d.when < best.when) best = d;
        }
        return best;
    }

    public void start() {
        new Thread(new Runnable() { public void run() { loop(); } }, "Transit").start();
    }

    // ---------- live road travel times ----------
    // The same open-data account also serves the State's Bluetooth travel-time links: how long the last five
    // minutes of traffic took along a stretch of road, against the fastest it ever goes and against what is
    // normal for this time. Five of them end at the High Street / Park Road signals (one per approach).
    // Asked for only while the station board is on screen: one small request a minute (the service allows one every ten seconds).

    /** One stretch of road, as last measured. */
    public static final class Road {
        public int id; public float travel, delay, excess, speed; public boolean ok; public long at; long asked;
        /** The delay that is normal here at this time of the week (what the service compares against). */
        public float usual() { return Math.max(0f, delay - excess); }
    }
    private static final String ROADS = C.roadsUrl;
    private volatile int[] roadIds = new int[0];
    private volatile Road[] roads = new Road[0];
    private volatile boolean roadsWanted = false;
    private long roadNext = 0;

    /** Which links to follow, and whether anyone is looking at them right now. */
    public void watchRoads(int[] ids, boolean wanted) { roadIds = ids == null ? new int[0] : ids; roadsWanted = wanted; }
    /** The latest measurement of each watched link (in the order given), or an empty array before the first reply. */
    public Road[] roads() { return roads; }

    /**
     * Ask for one link (the service allows a request only every ten seconds or so): the one never read or read
     * longest ago. Returns how long to wait before the next: 12 s while any is still unread, then a minute, so each
     * link is refreshed about every five minutes (which is how often the service has anything new).
     */
    private long fetchRoad() {
        int[] ids = roadIds;
        if (ids.length == 0) return 5000;
        Road[] cur = roads;
        if (cur.length != ids.length) { cur = new Road[ids.length]; for (int i = 0; i < ids.length; i++) { cur[i] = new Road(); cur[i].id = ids[i]; } }
        int k = -1;
        for (int i = 0; i < ids.length; i++) if (ids[i] > 0 && (k < 0 || cur[i].asked < cur[k].asked)) k = i;
        if (k < 0) return 60000;
        Road r = new Road(); r.id = ids[k]; r.asked = System.currentTimeMillis();
        Road old = cur[k];
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(ROADS + ids[k]).openConnection();
            c.setRequestProperty(C.keyHeader, KEY);
            c.setRequestProperty("User-Agent", "hallway-frame/1.0");
            c.setRequestProperty("Accept", "application/json");
            c.setConnectTimeout(8000); c.setReadTimeout(12000);
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code + (code == 429 ? " (asked too often)" : ""));
            InputStream is = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream(4096);
            byte[] buf = new byte[4096]; int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close();
            org.json.JSONObject st = new org.json.JSONObject(new String(bo.toByteArray(), "UTF-8")).optJSONObject("latest_stats");
            if (st != null) {
                r.travel = (float) st.optDouble("travel_time", 0); r.delay = (float) st.optDouble("delay", 0); r.excess = (float) st.optDouble("excess_delay", 0);
                r.speed = (float) st.optDouble("speed", 0);
                // a reading is believed only if the service had enough probes and the speed is one a street can have
                r.ok = st.optBoolean("enough_data", false) && !st.optBoolean("closed", false) && r.speed >= 4f && r.speed <= 75f && r.travel > 0f;
                r.at = System.currentTimeMillis();
            }
        } catch (Throwable e) {
            Log.w("FRAME", "road link " + ids[k] + " failed: " + e);
            if (old != null && old.ok) { r.travel = old.travel; r.delay = old.delay; r.excess = old.excess; r.speed = old.speed; r.ok = true; r.at = old.at; }      // keep the last good reading
        } finally { if (c != null) c.disconnect(); }
        Road[] out = cur.clone(); out[k] = r;
        roads = out;
        int good = 0; boolean unread = false;
        for (Road q : out) { if (q.ok) good++; if (q.id > 0 && q.asked == 0) unread = true; }
        Log.i("FRAME", "road link " + ids[k] + (r.ok ? " delay " + Math.round(r.delay) + " s (usually " + Math.round(r.usual()) + ")" : " no reading") + "; " + good + "/" + ids.length + " known");
        if (listener != null) listener.onTransit();
        return unread ? 12000 : 60000;
    }

    private void loop() {
        while (running) {
            if (active) {
                long now = System.currentTimeMillis();
                if (now >= trainNext) trainNext = now + (update("metro", true) ? TRAIN_MS : RETRY_MS);
                now = System.currentTimeMillis();
                if (now >= busNext) busNext = now + (update("bus", false) ? BUS_MS : RETRY_MS);
                now = System.currentTimeMillis();
                if (now >= alertNext) { alertNext = now + ALERT_MS; fetchAlerts(); }
                if (now >= ttNext) { ttNext = now + TT_CHECK_MS; refreshTimetable(); }
                if (roadsWanted && now >= roadNext) roadNext = now + fetchRoad();
                if (roadsWanted && now >= occNext) occNext = now + fetchOccupancy();
            }
            try { Thread.sleep(1000); } catch (Exception e) {}
        }
    }

    // ---------- timetable ----------

    private java.io.File downloaded() { return new java.io.File(ctx.getFilesDir(), "timetable.txt"); }

    /** Load the downloaded timetable if there is a sane one, otherwise the copy bundled in the app. */
    private synchronized void loadTimetable() {
        java.io.File f = downloaded();
        boolean got = false;
        try {
            if (f.exists() && parseTimetable(new java.io.FileInputStream(f)) > 1000) { timetableSource = "downloaded"; got = true; }
        } catch (Exception e) { Log.w("FRAME", "downloaded timetable unusable: " + e); }
        if (!got) {
            try { parseTimetable(ctx.getAssets().open("timetable.txt")); timetableSource = "bundled"; }
            catch (Exception e) { Log.w("FRAME", "timetable load failed: " + e); }
        }
        // the V/Line trains through: from the same file if it has them, otherwise from the copy in the app
        int v = 0;
        try { if (got) v = parsePasses(new java.io.FileInputStream(f)); } catch (Exception e) { v = 0; }
        try { if (v == 0) v = parsePasses(ctx.getAssets().open("timetable.txt")); } catch (Exception e) { Log.w("FRAME", "no V/Line times: " + e); }
        Log.i("FRAME", "V/Line trains through in the timetable: " + v);
    }

    /** Fetch a newer timetable from the home server if it has one (the bundled copy runs out after ~3 months). */
    private void refreshTimetable() {
        HttpURLConnection c = null;
        try {
            java.io.File f = downloaded(), tmp = new java.io.File(ctx.getFilesDir(), "timetable.tmp");
            c = Net.open(TIMETABLE_URL);
            c.setConnectTimeout(10000); c.setReadTimeout(30000);
            if (f.exists()) c.setIfModifiedSince(f.lastModified());
            int code = c.getResponseCode();
            if (code != 200) { Log.i("FRAME", "timetable refresh: http " + code + " (using " + timetableSource + ")"); return; }
            InputStream is = c.getInputStream();
            java.io.FileOutputStream os = new java.io.FileOutputStream(tmp);
            byte[] buf = new byte[16384]; int n; long total = 0;
            while ((n = is.read(buf)) > 0) { os.write(buf, 0, n); total += n; }
            os.close(); is.close();
            if (total < 50000 || !tmp.renameTo(f)) { tmp.delete(); Log.w("FRAME", "timetable refresh rejected, bytes=" + total); return; }
            long lm = c.getLastModified();
            if (lm > 0) f.setLastModified(lm);
            loadTimetable();
            long now = System.currentTimeMillis();
            rebuild(true, now); rebuild(false, now);
            Log.i("FRAME", "timetable refreshed from server, bytes=" + total + " source=" + timetableSource);
            if (listener != null) listener.onTransit();
        } catch (Exception e) { Log.i("FRAME", "timetable refresh skipped: " + e);
        } finally { if (c != null) c.disconnect(); }
    }

    /** Parse a timetable stream into the lookup arrays; returns the number of trips read. */
    private int parseTimetable(InputStream in) throws IOException {
        ArrayList<int[]> rows = new ArrayList<int[]>();
        ArrayList<String> trips = new ArrayList<String>();
        HashMap<String, HashSet<Integer>> days = new HashMap<String, HashSet<Integer>>();
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"), 65536);
            String ln;
            while ((ln = br.readLine()) != null) {
                String[] f = ln.split(" ");
                if (f[0].equals("D")) {
                    HashSet<Integer> s = new HashSet<Integer>();
                    for (int i = 2; i < f.length; i++) s.add(Integer.parseInt(f[i]));
                    days.put(f[1], s);
                } else if (f[0].equals("T") && f.length >= 5 && assetRow(Integer.parseInt(f[1])) >= 0) {
                    rows.add(new int[]{assetRow(Integer.parseInt(f[1])), Integer.parseInt(f[2]), Integer.parseInt(f[3]),
                            f.length >= 6 ? Integer.parseInt(f[5]) : -1});
                    trips.add(f[4]);
                }
            }
            br.close();
        } catch (RuntimeException e) { throw new IOException("bad timetable: " + e); }
        int n = rows.size();
        if (n == 0) return 0;
        int[] r = new int[n], sv = new int[n], mn = new int[n], ar = new int[n];
        for (int i = 0; i < n; i++) { r[i] = rows.get(i)[0]; sv[i] = rows.get(i)[1]; mn[i] = rows.get(i)[2]; ar[i] = rows.get(i)[3]; }
        tRow = r; tSvc = sv; tMin = mn; tArr = ar; tTrip = trips.toArray(new String[n]);
        services.clear(); services.putAll(days);
        Log.i("FRAME", "timetable trips=" + n + " days=" + days.size());
        return n;
    }

    /** Timetabled departures for the given rows from now until the horizon (service days: yesterday..tomorrow). */
    private void scheduled(int from, int to, long now, HashMap<String, Dep> out) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd", Locale.US);
        Calendar cal = Calendar.getInstance();
        for (int d = -1; d <= 1; d++) {
            cal.setTimeInMillis(now);
            cal.add(Calendar.DAY_OF_YEAR, d);
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
            HashSet<Integer> svc = services.get(fmt.format(cal.getTime()));
            if (svc == null) continue;
            long midnight = cal.getTimeInMillis();
            for (int i = 0; i < tRow.length; i++) {
                if (tRow[i] < from || tRow[i] >= to || !svc.contains(tSvc[i])) continue;
                long when = midnight + tMin[i] * 60000L;
                if (when < now - 20000 || when > now + HORIZON_MS) continue;
                Dep x = new Dep(); x.when = when; x.row = tRow[i]; x.trip = tTrip[i];
                if (tArr[i] >= 0) x.arrAt = midnight + tArr[i] * 60000L;
                out.put(tRow[i] + "|" + tTrip[i], x);
            }
        }
    }

    // ---------- merge ----------

    private boolean update(String mode, boolean train) {
        try {
            byte[] data = fetch(mode, train, "trip-updates");
            cur = new HashMap<String, Dep>();
            gone = new HashSet<String>();
            parse(data, train);
            b = null;
            long now = System.currentTimeMillis();
            HashMap<String, Dep> seen = train ? trainSeen : busSeen;
            synchronized (this) {                                   // the UI thread plans against these maps
                if (train) goneTrain = gone; else goneBus = gone;
                for (Map.Entry<String, Dep> e : cur.entrySet()) { e.getValue().seen = now; seen.put(e.getKey(), e.getValue()); }
            }
            if (train) trainOk = now; else busOk = now;
            int[] n = rebuild(train, now);
            Log.i("FRAME", "transit " + mode + " ok bytes=" + data.length + " live=" + n[0] + " timetable=" + n[1]);
            if (listener != null) listener.onTransit();
            return true;
        } catch (Throwable e) {
            Log.w("FRAME", "transit " + mode + " failed: " + e);
            rebuild(train, System.currentTimeMillis());            // keep the timetable rolling without the feed
            if (listener != null) listener.onTransit();
            return false;
        }
    }

    /** Timetable + live overlay for one mode's rows. Returns {live count, timetable-only count} of what is kept. */
    private synchronized int[] rebuild(boolean train, long now) {
        HashMap<String, Dep> seen = train ? trainSeen : busSeen;
        long cutoff = now - 20000, keep = train ? TRAIN_KEEP : BUS_KEEP;
        int from = train ? 0 : TRAIN_ROWS, to = train ? TRAIN_ROWS : ROWS;

        for (Iterator<Map.Entry<String, Dep>> it = seen.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Dep> e = it.next(); Dep v = e.getValue();
            if (v.when < cutoff) { done.put(e.getKey(), now + 3 * 3600000L); it.remove(); }
            else if (now - v.seen > keep || isGone(v.trip)) it.remove();
        }
        for (Iterator<Map.Entry<String, Long>> it = done.entrySet().iterator(); it.hasNext(); ) if (it.next().getValue() < now) it.remove();

        HashMap<String, Dep> all = merged(from, to, now);

        ArrayList<Dep>[] acc = lists();
        for (Dep v : all.values()) if (v.row >= from && v.row < to) acc[v.row].add(v);
        Dep[][] next = board.clone();
        int live = 0, tt = 0;
        for (int i = from; i < to; i++) {
            Collections.sort(acc[i], new Comparator<Dep>() {
                public int compare(Dep x, Dep y) { return x.when < y.when ? -1 : x.when > y.when ? 1 : 0; }
            });
            int n = Math.min(KEEP_PER_ROW, acc[i].size());
            Dep[] r = new Dep[n];
            for (int k = 0; k < n; k++) { r[k] = acc[i].get(k); if (r[k].live) live++; else if (!r[k].cancelled) tt++; }
            next[i] = r;
        }
        board = next;
        return new int[]{live, tt};
    }

    /** Timetable for rows [from, to) from now on, overlaid with live predictions; cancelled trips stay, flagged. */
    private HashMap<String, Dep> merged(int from, int to, long now) {
        HashMap<String, Dep> all = new HashMap<String, Dep>();
        scheduled(from, to, now, all);
        for (Iterator<Map.Entry<String, Dep>> it = all.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Dep> e = it.next();
            if (done.containsKey(e.getKey())) it.remove();
            else if (isGone(e.getValue().trip)) e.getValue().cancelled = true;
        }
        for (int m = 0; m < 2; m++) {                               // live predictions replace timetable times
            for (Map.Entry<String, Dep> e : (m == 0 ? trainSeen : busSeen).entrySet()) {
                Dep live = e.getValue();
                if (live.row < from || live.row >= to) continue;
                Dep sch = all.get(e.getKey());
                if (sch != null && sch.arrAt > 0) live.arrAt = sch.arrAt + (live.hasDelay ? live.delay * 1000L : live.when - sch.when);
                all.put(e.getKey(), live);
            }
        }
        HashMap<String, Integer> oc = occ;
        for (Dep d : all.values()) {
            if (d.row < TRAIN_ROWS) d.perHour = perHour(d.row, d.when);
            Integer o = oc.get(d.trip); d.occ = o == null ? -1 : o;
        }
        return all;
    }

    /** Timetabled services of a row within half an hour either side of a moment: an hour's worth, around then. */
    private int perHour(int row, long when) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd", Locale.US);
        Calendar cal = Calendar.getInstance(); int n = 0;
        for (int d = -1; d <= 1; d++) {
            cal.setTimeInMillis(when);
            cal.add(Calendar.DAY_OF_YEAR, d);
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
            HashSet<Integer> svc = services.get(fmt.format(cal.getTime()));
            if (svc == null) continue;
            long midnight = cal.getTimeInMillis();
            for (int i = 0; i < tRow.length; i++)
                if (tRow[i] == row && svc.contains(tSvc[i]) && Math.abs(midnight + tMin[i] * 60000L - when) <= 1800000L) n++;
        }
        return n;
    }

    // ---------- live occupancy ----------
    // The vehicle-position feeds are documented as carrying how full each vehicle is (occupancy_status), but as of
    // November 2026 neither the train nor the bus feed sets it. So this only looks: once when the station board opens
    // and every ten minutes while it stays open; if a feed ever does carry it, it is then read every half minute and
    // shown in place of the usual loads.
    private volatile HashMap<String, Integer> occ = new HashMap<String, Integer>();       // trip id -> occupancy status
    private long occNext = 0; private boolean occSaid = false;

    private long fetchOccupancy() {
        HashMap<String, Integer> out = new HashMap<String, Integer>();
        for (int m = 0; m < 2; m++) {
            try { occupancy(fetch(m == 0 ? "metro" : "bus", m == 0, "vehicle-positions"), out); }
            catch (Throwable e) { Log.i("FRAME", "occupancy (" + (m == 0 ? "trains" : "buses") + ") not read: " + e); }
        }
        boolean had = !occ.isEmpty();
        occ = out;
        if (!occSaid || out.isEmpty() == had) Log.i("FRAME", out.isEmpty() ? "live occupancy: the feeds carry none (showing the usual loads)" : "live occupancy: " + out.size() + " vehicles report it");
        occSaid = true;
        if (!out.isEmpty() && listener != null) listener.onTransit();
        return out.isEmpty() ? 600000 : 30000;
    }

    /** Pick trip id -> occupancy_status out of a GTFS-Realtime vehicle-positions feed (FeedMessage.entity.vehicle{trip.trip_id, occupancy_status}). */
    static void occupancy(byte[] b, HashMap<String, Integer> out) {
        int[] p = {0};
        while (p[0] < b.length) {
            long key = vint(b, p); int f = (int) (key >>> 3), wt = (int) (key & 7);
            if (f != 2 || wt != 2) { skipField(b, p, wt); continue; }
            int eEnd = (int) vint(b, p) + p[0];
            while (p[0] < eEnd) {
                long k2 = vint(b, p); int f2 = (int) (k2 >>> 3), w2 = (int) (k2 & 7);
                if (f2 != 4 || w2 != 2) { skipField(b, p, w2); continue; }
                int vEnd = (int) vint(b, p) + p[0]; String trip = null; int status = -1;
                while (p[0] < vEnd) {
                    long k3 = vint(b, p); int f3 = (int) (k3 >>> 3), w3 = (int) (k3 & 7);
                    if (f3 == 1 && w3 == 2) {
                        int tEnd = (int) vint(b, p) + p[0];
                        while (p[0] < tEnd) {
                            long k4 = vint(b, p); int f4 = (int) (k4 >>> 3), w4 = (int) (k4 & 7);
                            if (f4 == 1 && w4 == 2) { int l = (int) vint(b, p); trip = new String(b, p[0], l); p[0] += l; }
                            else skipField(b, p, w4);
                        }
                        p[0] = tEnd;
                    } else if (f3 == 9 && w3 == 0) status = (int) vint(b, p);
                    else skipField(b, p, w3);
                }
                p[0] = vEnd;
                if (trip != null && status >= 0 && status != 7) out.put(trip, status);      // (7: "no data available")
            }
            p[0] = eEnd;
        }
    }
    private static long vint(byte[] b, int[] p) {
        long r = 0; int sh = 0;
        while (p[0] < b.length) { int c = b[p[0]++] & 0xFF; r |= (long) (c & 0x7F) << sh; if (c < 0x80) break; sh += 7; }
        return r;
    }
    private static void skipField(byte[] b, int[] p, int wt) {
        if (wt == 0) vint(b, p);
        else if (wt == 1) p[0] += 8;
        else if (wt == 2) p[0] += (int) vint(b, p);
        else if (wt == 5) p[0] += 4;
        else p[0] = b.length;                                         // a wire type this reader does not know: stop
    }

    // ---------- service alerts (metro) ----------

    private static final String[] ALERT_NOISE = {"car space", "car park", "carpark", "lift", "escalator", "toilet", "myki", "bike"};

    private void fetchAlerts() {
        try {
            byte[] data = fetch("metro", true, "service-alerts");
            ArrayList<Alert> out = new ArrayList<Alert>();
            b = data; pos = 0;
            while (pos < data.length) {
                long key = rv(); int f = (int) (key >>> 3), wt = (int) (key & 7);
                if (f == 2 && wt == 2) {
                    int e = end();
                    while (pos < e) {
                        long k2 = rv(); int f2 = (int) (k2 >>> 3), w2 = (int) (k2 & 7);
                        if (f2 == 5 && w2 == 2) { int e2 = end(); Alert a = alert(e2); if (a != null) out.add(a); pos = e2; }
                        else skip(w2);
                    }
                    pos = e;
                } else skip(wt);
            }
            b = null;
            Collections.sort(out, new Comparator<Alert>() {
                public int compare(Alert x, Alert y) { return x.start < y.start ? -1 : x.start > y.start ? 1 : 0; }
            });
            alerts = out.toArray(new Alert[out.size()]);
            Log.i("FRAME", "transit alerts ok relevant=" + out.size());
            if (listener != null) listener.onTransit();
        } catch (Throwable e) { Log.w("FRAME", "transit alerts failed: " + e); }
    }

    /** Alert: 1 active_period {1 start, 2 end}, 5 informed_entity {2 route_id}, 10 header_text {1 translation {1 text}}. */
    private Alert alert(int end) {
        Alert a = new Alert(); a.end = Long.MAX_VALUE;
        boolean ours = false, period = false; long now = System.currentTimeMillis();
        long bestS = 0, bestE = Long.MAX_VALUE;
        while (pos < end) {
            long key = rv(); int f = (int) (key >>> 3), wt = (int) (key & 7);
            if (wt != 2) { skip(wt); continue; }
            int e = end();
            if (f == 1) {
                long s = 0, en = Long.MAX_VALUE;
                while (pos < e) {
                    long k = rv(); int ff = (int) (k >>> 3), w = (int) (k & 7);
                    if (ff == 1 && w == 0) s = rv() * 1000L; else if (ff == 2 && w == 0) en = rv() * 1000L; else skip(w);
                }
                // keep the period that matters: the current one, else the next to start
                if (en >= now && (!period || (s <= now && bestS > now) || (bestS > now && s < bestS))) { bestS = s; bestE = en; period = true; }
            } else if (f == 5) {
                while (pos < e) {
                    long k = rv(); int ff = (int) (k >>> 3), w = (int) (k & 7);
                    if (ff == 2 && w == 2) { int l = (int) rv(); String r = new String(b, pos, l); pos += l; for (String lc : C.lineCodes) if (r.contains("-" + lc)) ours = true; }
                    else skip(w);
                }
            } else if (f == 10) {
                while (pos < e) {
                    long k = rv(); int ff = (int) (k >>> 3), w = (int) (k & 7);
                    if (ff == 1 && w == 2) {
                        int e3 = end();
                        while (pos < e3) {
                            long k3 = rv(); int f3 = (int) (k3 >>> 3), w3 = (int) (k3 & 7);
                            if (f3 == 1 && w3 == 2) { int l = (int) rv(); if (a.header.length() == 0) a.header = new String(b, pos, l); pos += l; }
                            else skip(w3);
                        }
                        pos = e3;
                    } else skip(w);
                }
            }
            pos = e;
        }
        if (!ours || a.header.length() == 0) return null;
        if (!period && bestE == Long.MAX_VALUE) { /* open-ended: active */ }
        a.start = bestS; a.end = bestE;
        if (a.end < now || a.start > now + 8L * 86400000L) return null;          // over, or more than a week off
        String low = a.header.toLowerCase(Locale.US);
        for (String n : ALERT_NOISE) if (low.contains(n)) return null;
        return a;
    }

    @SuppressWarnings("unchecked")
    private static ArrayList<Dep>[] lists() {
        ArrayList<Dep>[] a = new ArrayList[ROWS];
        for (int i = 0; i < ROWS; i++) a[i] = new ArrayList<Dep>();
        return a;
    }

    private byte[] fetch(String mode, boolean train, String feed) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL((train ? C.trainFeed : C.busFeed) + "/" + feed).openConnection();
        try {
            c.setRequestProperty(C.keyHeader, KEY);
            c.setRequestProperty("User-Agent", "hallway-frame/1.0");
            c.setRequestProperty("Accept", "*/*");
            c.setConnectTimeout(10000);
            c.setReadTimeout(25000);
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            InputStream is = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream(train ? 131072 : 2097152);
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close();
            return bo.toByteArray();
        } finally { c.disconnect(); }
    }

    // ---------- minimal protobuf reader ----------

    private long rv() {
        long r = 0; int s = 0;
        while (true) {
            int c = b[pos++] & 0xFF;
            r |= (long) (c & 0x7F) << s;
            if (c < 0x80) return r;
            s += 7;
        }
    }

    /** End offset of a length-delimited field (reads the length first, then adds the new position). */
    private int end() { int l = (int) rv(); return pos + l; }

    private void skip(int wt) {
        if (wt == 0) rv();
        else if (wt == 1) pos += 8;
        else if (wt == 2) pos = end();
        else if (wt == 5) pos += 4;
        else throw new IllegalStateException("wire type " + wt);
    }

    private boolean eq(int start, int len, byte[] want) {
        if (len != want.length) return false;
        for (int i = 0; i < len; i++) if (b[start + i] != want[i]) return false;
        return true;
    }

    /** FeedMessage: 2 = entity -> 3 = trip_update. */
    private void parse(byte[] data, boolean train) {
        b = data; pos = 0;
        int n = data.length;
        while (pos < n) {
            long key = rv(); int f = (int) (key >>> 3), wt = (int) (key & 7);
            if (f == 2 && wt == 2) {
                int e = end();
                while (pos < e) {
                    long k2 = rv(); int f2 = (int) (k2 >>> 3), w2 = (int) (k2 & 7);
                    if (f2 == 3 && w2 == 2) { int e2 = end(); tripUpdate(pos, e2, train); pos = e2; }
                    else skip(w2);
                }
                pos = e;
            } else skip(wt);
        }
    }

    /** TripUpdate: 1 = trip {1 trip_id, 4 schedule_relationship}, 2 = stop_time_update {2 arrival, 3 departure, 4 stop_id, 5 rel}. */
    private void tripUpdate(int start, int end, boolean train) {
        String tripId = ""; int rel = 0;
        pos = start;
        while (pos < end) {
            long key = rv(); int f = (int) (key >>> 3), wt = (int) (key & 7);
            if (f == 1 && wt == 2) {
                int e = end();
                while (pos < e) {
                    long k = rv(); int ff = (int) (k >>> 3), w = (int) (k & 7);
                    if (ff == 1 && w == 2) { int l = (int) rv(); tripId = new String(b, pos, l); pos += l; }
                    else if (ff == 4 && w == 0) rel = (int) rv();
                    else skip(w);
                }
                pos = e;
            } else skip(wt);
        }
        if (rel == 3) { gone.add(tripId); return; }             // CANCELED
        Dep hit = null;
        pos = start;
        while (pos < end) {
            long key = rv(); int f = (int) (key >>> 3), wt = (int) (key & 7);
            if (f == 2 && wt == 2) {
                int e = end();
                int sidStart = 0, sidLen = 0, srel = 0, delay = 0; long dep = 0, arr = 0; boolean hasDelay = false;
                while (pos < e) {
                    long k = rv(); int ff = (int) (k >>> 3), w = (int) (k & 7);
                    if (ff == 4 && w == 2) { sidLen = (int) rv(); sidStart = pos; pos += sidLen; }
                    else if ((ff == 2 || ff == 3) && w == 2) {
                        int ee = end(); long tm = 0;
                        while (pos < ee) {
                            long k3 = rv(); int f3 = (int) (k3 >>> 3), w3 = (int) (k3 & 7);
                            if (f3 == 2 && w3 == 0) tm = rv();
                            else if (f3 == 1 && w3 == 0) { delay = (int) rv(); hasDelay = true; }
                            else skip(w3);
                        }
                        if (ff == 3) dep = tm; else arr = tm;
                        pos = ee;
                    } else if (ff == 5 && w == 0) srel = (int) rv();
                    else skip(w);
                }
                pos = e;
                if (sidLen > 0) {
                    long when = dep > 0 ? dep : arr;
                    int row = rowOf(sidStart, sidLen, tripId, train);
                    if (row >= 0) {
                        if (srel == 1) gone.add(tripId);            // SKIPPED: not stopping here
                        else if (when > 0) {
                            hit = new Dep(); hit.when = when * 1000L; hit.row = row; hit.trip = tripId; hit.live = true;
                            hit.hasDelay = hasDelay; hit.delay = delay;
                            cur.put(row + "|" + tripId, hit);
                        }
                    } else if (train && hit != null && hit.row == C.cityRow && any(sidStart, sidLen, CITY)) {
                        long at = arr > 0 ? arr : dep;
                        if (at * 1000L > hit.when) hit.cityAt = at * 1000L;
                    }
                }
            } else skip(wt);
        }
    }

    private boolean any(int s, int l, byte[][] ids) {
        for (byte[] id : ids) if (eq(s, l, id)) return true;
        return false;
    }

    /**
     * The row a stop time belongs to: the first row of the feed's mode (trains or buses) that lists the stop and,
     * if it names routes, the trip's route (taken from the trip id). -1 if none.
     */
    private int rowOf(int s, int l, String tripId, boolean train) {
        String route = null;
        for (int r = train ? 0 : TRAIN_ROWS; r < (train ? TRAIN_ROWS : ROWS); r++) {
            if (!any(s, l, STOPS[r])) continue;
            if (ROUTE_OF[r].length == 0) return r;
            if (route == null) { int a = tripId.indexOf('-'), c = a < 0 ? -1 : tripId.indexOf('-', a + 1); route = c > a ? tripId.substring(a + 1, c) : ""; }
            for (String rt : ROUTE_OF[r]) if (rt.equals(route)) return r;
        }
        return -1;
    }
    private static final String[][] ROUTE_OF = C.routes;          // the real route numbers (ROUTES is what is shown: the demo replaces it)
}
