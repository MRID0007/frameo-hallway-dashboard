package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;

/**
 * The transit view: the whole screen given over to a model of the real station precinct (tools/board.py, not in the public copy:
 * OpenStreetMap, the State's lot boundaries and tree survey, building footprints, the station from its mapped
 * outlines and photographs; rendered in Blender for day and for night), seen from its southern corner with home
 * in the foreground and the line running diagonally through it.
 *
 * Everything that moves is live. Trains and buses are the ones on the departure board, placed so that each
 * pulls up at its stop when it is due. The traffic, the people on the footpaths and the riders on the trail are
 * a simulation driven by measurements of this place ({@link Town}). Whatever is moving passes correctly behind
 * houses, trees, piers and roofs: every object in the picture is kept as a cut-out with the depth of its front
 * edge, and laid back over anything standing behind it ({@link Board#patches}).
 *
 * The chosen service gets its line lit, its stop pinned, and the walk from home marked out along the footpaths
 * and crossings actually used. A dot on each shop shows whether it is open; touching one opens its card.
 *
 * The four corners the board leaves free hold the words: which service (top left), the others to switch
 * to (top right), when to leave and the next departures (bottom left), the clock and DONE (bottom right).
 */
public class StationView extends View {

    interface Host { void stationDone(); }

    private static final int BG = Skin.PANEL, INK = Skin.PANEL_INK, SUB = Skin.PANEL_SUB, TRACK = Skin.PANEL_TRACK;
    private static final FrameConfig C = FrameConfig.get();
    private static final int HOT = 0xFFFF4F3D, GO = 0xFF35D07F, AMBER = 0xFFFFB02E, LINE_TRAIN = C.trainColour, LINE_BUS = C.busColour, HOME = 0xFFFFC533;
    private static final long GO_MS = 120000;
    private static final float IX = 50f, IY = 52f;              // where the board's picture sits (layout px)
    private static final float X0 = 40f, X1 = 984f;
    private static final float LIST_Y0 = 56f, LIST_DY = 26f, LIST_L = 744f;
    private static final float DIGIT_H = 84f, DIGIT_TOP = 434f;
    // how trains move: {dwell at the platform s, cruise m/s, braking m/s2, pulling away m/s2}
    private static final float[] TRAIN_K = {24f, 21f, 0.85f, 0.80f};
    private static final float EDGE_M = 14f;                     // trains fade in / out over this much at the board's edge
    private static final String[] WHERE = C.boardWhere;          // the board's shorter names for the stops
    private static String where(int r) { return (Anon.on ? Anon.STOP : WHERE)[r]; }
    /** The stop each bus row leaves from (its first stop in frame_config.json). */
    static final String[] STOP_OF_ROW = stopOfRow();
    private static String[] stopOfRow() {
        String[] s = new String[C.dest.length];
        for (int r = 0; r < s.length; r++) s[r] = r < C.trainRows || C.stops[r].length == 0 ? "" : C.stops[r][0];
        return s;
    }
    private static final int CITY_ROW = C.cityRow;               // the train row that also shows its arrival in the city
    // what the little people wear
    private static final int[] TOPS = {0xFFF2F2F0, 0xFF2B3A67, 0xFFD64545, 0xFFE8B23A, 0xFF2F8F83, 0xFF8A8F98, 0xFF22252B, 0xFFE58FB0, 0xFF5BA85E, 0xFF6FB6E8, 0xFFEE7B30, 0xFF7A4FA3};
    private static final int[] LEGS = {0xFF27304A, 0xFF3A3D45, 0xFFB7A27A, 0xFF4F6FA5};
    private static final int[] SKIN = {0xFFF0C8A0, 0xFFE0AC7E, 0xFFB98052, 0xFF8A5A3A};

    // ------------------------------------------------------------------ the pictures (shared, decoded off the UI thread)

    private static class Art { boolean night; Bitmap base, cut, bus, auto, ped, run, bike, hcmt, vloc, tf0, tf1; }
    /**
     * The same pictures at twice the size, for the map zoomed in. The frame's GPU keeps at most 24 MB of pictures at
     * once (and collapses to a few frames a second if one frame needs more), so nothing here is drawn whole: the
     * board (`base`) is only ever cut into TILE-sized pieces, and the cut-outs are a picture per page of the atlas.
     */
    private static final class Hi extends Art { Bitmap[] pages; long spriteBytes; }
    private static final int TILE = 256;                          // double-size px to a tile of the board (128 of the picture's)
    private static final long TEX_BUDGET = 22500000L;            // what one frame may ask of the GPU's 24 MB when it draws the sharp set

    private static final Object LOCK = new Object();
    private static volatile Art art;
    private static volatile Hi art2;            // loaded when the map is first zoomed, dropped when the board closes
    private static volatile Board board;
    private static boolean busy, want, busy2;

    private static Bitmap png(Context c, String name) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888; o.inScaled = false;
        InputStream is = c.getAssets().open(name);
        Bitmap b = BitmapFactory.decodeStream(is, null, o);
        is.close();
        if (b == null) throw new Exception("could not decode " + name);
        return b;
    }

    /** Decode the day or the night set in the background; the view picks it up when it is ready. */
    static void preload(Context c, final boolean night) {
        if (!C.board) return;                                       // no board data in this build (FrameConfig)
        synchronized (LOCK) {
            want = night;
            Art a = art;
            if (busy || (a != null && a.night == night)) return;
            busy = true;
        }
        final Context app = c.getApplicationContext();
        Thread th = new Thread(new Runnable() {
            public void run() {
                try {
                    while (true) {
                        boolean n;
                        synchronized (LOCK) {
                            n = want; Art a = art;
                            if (a != null && a.night == n) { busy = false; return; }
                        }
                        long t0 = SystemClock.uptimeMillis();
                        if (board == null) { Board bd = Board.load(app); long tw = SystemClock.uptimeMillis(); try { Town.warm(bd); } catch (Throwable e) { Log.w("FRAME", "junction tables: " + e); } Log.i("FRAME", "junction tables ready in " + (SystemClock.uptimeMillis() - tw) + " ms"); board = bd; }
                        long t1 = SystemClock.uptimeMillis();
                        DigitView.set(app, Math.round(DIGIT_H * Sys.ss));          // the big LEAVE IN numerals, at this view's size
                        String t = n ? "night" : "day";
                        Art old = art;
                        Art a = new Art(); a.night = n;
                        a.base = png(app, "st_" + t + ".png"); a.cut = png(app, "st_cut_" + t + ".png");
                        a.bus = png(app, "st_bus_" + t + ".png"); a.hcmt = png(app, "st_hcmt_" + t + ".png"); a.vloc = png(app, "st_vloc_" + t + ".png"); a.tf0 = png(app, "st_tf0_" + t + ".png"); a.tf1 = png(app, "st_tf1_" + t + ".png"); a.auto = png(app, "st_auto_" + t + ".png");
                        a.ped = old != null ? old.ped : png(app, "st_ped.png"); a.run = old != null ? old.run : png(app, "st_run.png");
                        a.bike = old != null ? old.bike : png(app, "st_bike.png");
                        art = a;
                        Log.i("FRAME", "station art (" + t + ") ready in " + (SystemClock.uptimeMillis() - t0) + " ms (board data " + (t1 - t0) + " ms)");
                    }
                } catch (Throwable e) {
                    Log.w("FRAME", "station art failed: " + e);
                    synchronized (LOCK) { busy = false; }
                }
            }
        }, "StationArt");
        th.setPriority(Thread.MIN_PRIORITY);
        th.start();
    }

    /** Decode the double-size set in the background; until it is ready (and whenever it would not fit) the zoomed map is the ordinary one enlarged. */
    static void preloadHi(Context c, final boolean night) {
        final Board bd = board;
        synchronized (LOCK) {
            Hi h = art2;
            if (busy2 || bd == null || bd.hi < 2 || (h != null && h.night == night)) return;
            busy2 = true;
        }
        final Context app = c.getApplicationContext();
        Thread th = new Thread(new Runnable() {
            public void run() {
                try {
                    long t0 = SystemClock.uptimeMillis();
                    String t = night ? "night" : "day";
                    Hi old = art2;
                    Hi a = new Hi(); a.night = night;
                    a.base = png(app, "st_" + t + "2.png");
                    Bitmap cut = png(app, "st_cut_" + t + "2.png");            // the whole atlas: split into its pages, then let go
                    a.pages = new Bitmap[bd.cutPageY.length];
                    for (int i = 0; i < a.pages.length; i++)
                        if (bd.cutPageH[i] > 0) a.pages[i] = Bitmap.createBitmap(cut, 0, bd.cutPageY[i] * 2, cut.getWidth(), Math.min(bd.cutPageH[i] * 2, cut.getHeight() - bd.cutPageY[i] * 2));
                    cut.recycle();
                    a.bus = png(app, "st_bus_" + t + "2.png"); a.hcmt = png(app, "st_hcmt_" + t + "2.png"); a.vloc = png(app, "st_vloc_" + t + "2.png"); a.tf0 = png(app, "st_tf0_" + t + "2.png"); a.tf1 = png(app, "st_tf1_" + t + "2.png"); a.auto = png(app, "st_auto_" + t + "2.png");
                    a.ped = old != null ? old.ped : png(app, "st_ped2.png"); a.run = old != null ? old.run : png(app, "st_run2.png");
                    a.bike = old != null ? old.bike : png(app, "st_bike2.png");
                    a.spriteBytes = (long) a.bus.getByteCount() + a.hcmt.getByteCount() + a.vloc.getByteCount() + a.tf0.getByteCount() + a.tf1.getByteCount() + a.auto.getByteCount() + a.ped.getByteCount() + a.run.getByteCount() + a.bike.getByteCount();
                    art2 = a;
                    Log.i("FRAME", "station art at double size (" + t + ") ready in " + (SystemClock.uptimeMillis() - t0) + " ms");
                } catch (Throwable e) { Log.w("FRAME", "double-size station art failed: " + e); }
                synchronized (LOCK) { busy2 = false; }
            }
        }, "StationArtHi");
        th.setPriority(Thread.MIN_PRIORITY);
        th.start();
    }

    // ------------------------------------------------------------------ state

    /** A train or bus on the departure board, and what the board has done about it. */
    static final class Veh {
        int row; String trip, route; double when; long target, seen;
        int fleet, cars;                 // (train) Board.HCMT or Board.VLINE; how many cars (0: a whole set)
        Town.Car car;                    // the bus itself, once it has been sent in
        int level;                       // how full: 1 plenty of seats .. 4 crowded; 0 not known (see Board.loadLevel)
        boolean sent, pax, riders, gone; // (bus) has been sent; its passengers have been set walking; it has dropped off the feed
    }

    /** A corner of the screen whose text is drawn once into a picture and reused until it changes. */
    private final class Block {
        final float x, y, w, h; Bitmap bmp; Canvas cv; String sig = "";
        Block(float x, float y, float w, float h) { this.x = x; this.y = y; this.w = w; this.h = h; }
        Canvas begin() {
            if (bmp == null) {
                bmp = Bitmap.createBitmap((int) Math.ceil(w * ss), (int) Math.ceil(h * ss), Bitmap.Config.ARGB_8888);
                cv = new Canvas(bmp); cv.scale(ss, ss); cv.translate(-x, -y);
            }
            bmp.eraseColor(0);
            return cv;
        }
        void draw(Canvas c, float alpha, float dy) {
            if (bmp == null || alpha <= 0.004f) return;
            dstF.set(x, y + dy, x + w, y + dy + h);
            if (alpha >= 1f && dy == 0f) { c.drawBitmap(bmp, null, dstF, raw); return; }          // settled: pixel for pixel
            blockP.setAlpha(Math.round(255 * Math.min(1f, alpha)));
            c.drawBitmap(bmp, null, dstF, blockP);
        }
    }

    private final Transit transit;
    private final Host host;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint raw = new Paint();                                   // pictures laid pixel for pixel
    private final Paint soft = new Paint(Paint.FILTER_BITMAP_FLAG);          // pictures that move
    private final Paint manP = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint blockP = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint routeP = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint digitP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint dotP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface monoR, monoB;
    private final Rect srcR = new Rect(), dstI = new Rect();
    private final RectF dstF = new RectF();
    private final SimpleDateFormat clock = new SimpleDateFormat("h:mma", Locale.US);
    private final HashMap<String, Bitmap> chips = new HashMap<String, Bitmap>();
    private final ArrayList<Veh> vehs = new ArrayList<Veh>();
    private Bitmap glow;

    private float ss = 1.25f, inv = 0.8f;
    private int row = 0;
    private boolean open = false, shown = false, night = false;      // open: animating; shown: has something to draw (kept while it slides away)
    private float enterT = 9f, selT = 9f, runT = 0f;
    private long lastNs = 0, syncAt = 0, infoSec = -1;
    private boolean infoDirty = true;

    private final Block notice = new Block(32f, 8f, 688f, 24f), title = new Block(32f, 36f, 352f, 60f), list = new Block(744f, 12f, 248f, 212f),
            table = new Block(32f, 408f, 536f, 224f), corner = new Block(896f, 540f, 96f, 24f);
    private final SimpleDateFormat dayFmt = new SimpleDateFormat("EEE d MMM", Locale.US);
    private Bitmap homeChip, stopChip, labChip; private int stopChipRow = -1; private String labKey = "";
    // the settled board (with the cars standing in the car park) flattened onto the panel colour: one opaque full-screen picture
    private Bitmap comp, pic; private Art compFor; private int compStamp = -1; private boolean compBusy;
    private int[] routeTiles = new int[0];
    private final String[] rowTxt = new String[Transit.ROWS];
    private final int[] rowCol = new int[Transit.ROWS];
    private String digits = "", digitsB = "", digitsWas = "";     // the big number; over 99 minutes it is hours then minutes
    private float digitsBX = 0f;
    private int ansCol = INK;
    private float digitHop = 0f, digitV = 0f;
    private float hlY = LIST_Y0, hlV = 0f;

    private Bitmap routeBmp; private String routeName = ""; private int routeX, routeY, routeFor = -1; private float routeT = 0f;
    private final float[] sigR = new float[160], sigA = new float[160], sigG = new float[160];
    private static final int CR = 7, MAXT = 56;      // per carriage on screen: left, top, kind of car, opacity, labelled, fleet, track
    private final float[] carRect = new float[CR * MAXT];
    private final ArrayList<Veh> passers = new ArrayList<Veh>();      // V/Line trains running through
    private final ArrayList<Veh> dbg = new ArrayList<Veh>(); private String trainsProp = "";      // test trains (debug.frame.trains)
    private static final float V_SPEED = 21f;       // metres a second through the station (about 75 km/h)
    private final float[] meter = new float[4 * 16]; private int nMeter = 0;      // load meters to draw this frame: x, y (picture px), level, alpha

    // the label that rides on (or waits for) the chosen service's next vehicle
    private boolean labOn; private float labX, labY; private String labTxt = ""; private int labCol = INK;

    private float donePress = 0f, doneV = 0f;
    private boolean doneDown = false, swiping = false;
    private float downX, downY; private int downRow = -1;
    private final float[] rip = new float[4 * 3];                 // touch ripples: x, y, age

    private float atX, atY, atH, atG;
    private int atI;
    // the precinct's life, and this frame's moving things in drawing order (far to near)
    private Town town; private boolean townNew = true;
    private static final int MAXD = 128;
    private final int[] dKind = new int[MAXD], dRef = new int[MAXD], order = new int[MAXD];
    private final float[] dG = new float[MAXD];
    private int nD = 0;
    private final int[] patch = new int[6 * 48];
    private final ColorFilter[][] looks = new ColorFilter[2][Town.LOOKS];
    private float wet = 0f;
    private float bob = 0f, bobV = 0f;                              // the board dips under a tap
    // Zooming: the board's picture can be pinched (or double-tapped) up to ZMAX times its size and dragged about.
    // zoom is its scale; (bx, by) is where its top-left corner sits in layout px ((IX, IY) when it is not zoomed).
    private static final float ZMAX = 2.5f;
    private float zoom = 1f, bx = IX, by = IY;
    private float zoomT = 1f, bxT = IX, byT = IY; private boolean gliding = false;      // where a double tap or FULL MAP is taking it
    private boolean pinching = false, panning = false, fullDown = false;
    private float pinchD0, pinchZ0, pinchPX, pinchPY, lastX, lastY, tapX, tapY; private long tapAt = 0;
    private Art dA; private int hk = 1;                              // this frame's sprites and cut-outs: the ordinary set, or the double-size one (hk = 2)
    // the settled board at double size, in tiles, with the parked cars standing in it
    private Bitmap[] tiles; private Hi tilesFor; private int tCols, tRows; private boolean tilesBusy, sharpNow;
    private boolean[] bakedPark; private int[] bakedColour; private int bakedStamp = -1;
    private float[] stars, starsBig, twinkle;
    private volatile long shiftMs = 0;          // preview only: `adb shell setprop debug.frame.tshift <seconds>` moves this view's clock
    private final java.util.Calendar cal = java.util.Calendar.getInstance();
    // the shops: a dot each (open, closing soon, closed, hours unknown), and the card of the one that was touched
    private float[] poiOpen = new float[0], poiSoon = new float[0], poiShut = new float[0], poiUnk = new float[0], poiOpenQ = new float[0], poiShutQ = new float[0];
    private int nOpen, nSoon, nShut, nUnk, nOpenQ, nShutQ, poiMin = -1;      // (Q: from hours nobody could confirm)
    private int poi = -1, poiWas = -1; private float poiT = 9f, poiOutT = 9f;
    private float[] poiWalk = new float[0]; private int poiWalkM = 0;

    public StationView(Context c, Host h, Transit t) {
        super(c);
        host = h; transit = t;
        monoR = Fonts.regular(c); monoB = Fonts.bold(c);
        tx.setLetterSpacing(0.04f); tx.setHinting(Paint.HINTING_OFF);
        dotP.setStyle(Paint.Style.STROKE); dotP.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < rip.length; i += 3) rip[i + 2] = 9f;
    }

    public void setSuper(float s) { ss = Math.max(1f, s); inv = 1f / ss; }

    /** Day or night board (follows the sun, like the poster). */
    public void setNight(boolean n) { night = n; preload(getContext(), n); }

    /** The weather outside (a Home Assistant condition): fewer people walk and ride in the rain. */
    public void setWeather(String cond) {
        String c = cond == null ? "" : cond;
        wet = c.contains("pour") ? 1f : c.contains("lightning") ? 0.9f : c.contains("rain") ? 0.7f : c.contains("snow") || c.contains("hail") ? 0.6f : 0f;
    }

    public void open(int r) {
        row = Math.max(0, Math.min(Transit.ROWS - 1, r));
        open = true; shown = true; enterT = 0f; selT = 0f; lastNs = 0; syncAt = 0; infoDirty = true;
        vehs.clear(); chips.clear(); homeChip = stopChip = labChip = null; stopChipRow = -1; labKey = "";
        townNew = true; bob = 0f; bobV = 0f; poi = -1; poiWas = -1; poiT = 9f; poiOutT = 9f; poiMin = -1; markSig = "";
        zoom = zoomT = 1f; bx = bxT = IX; by = byT = IY; gliding = pinching = panning = fullDown = false; tapAt = 0; tilesBusy = false; sharpNow = false; zoomProp = Sys.prop("debug.frame.zoom");
        notice.sig = title.sig = list.sig = table.sig = corner.sig = "";
        digits = ""; digitsB = ""; digitsWas = ""; hlY = LIST_Y0 + row * LIST_DY; hlV = 0f;
        routeFor = -1; routeBmp = null;
        preload(getContext(), night);
        readShift();
        watchRoads(true);
        Pace.next(this);
    }

    private void readShift() {
        long v = 0;
        try { String s = Sys.prop("debug.frame.tshift"); if (s.length() > 0) v = Long.parseLong(s) * 1000L; } catch (Exception e) { v = 0; }
        shiftMs = v;
    }
    private String zoomProp = "";
    /** Preview only: `adb shell setprop debug.frame.zoom "<scale> [x y]"` zooms the map about a point of the screen (native px; the middle if left out). */
    private void readZoom() {
        // Preview only: `adb shell setprop debug.frame.trains "<fleet> <track> <seconds> ..."` stands test trains on the
        // board: fleet 0 the metro train, 1 the V/Line train; track 0 toward the city, 1 outbound; seconds until it leaves
        // the platform (or passes it), held there. '' takes them away.
        String tp = Sys.prop("debug.frame.trains");
        if (!tp.equals(trainsProp)) {
            trainsProp = tp; dbg.clear();
            try {
                String[] f = tp.trim().split("[ ,]+");
                for (int i = 0; i + 2 < f.length; i += 3) {
                    Veh v = new Veh(); v.fleet = Integer.parseInt(f[i]) == 1 ? Board.VLINE : Board.HCMT; v.row = Integer.parseInt(f[i + 1]) == 1 ? 1 : 0;
                    v.target = (long) (Float.parseFloat(f[i + 2]) * 1000f); v.trip = "test" + i; v.cars = v.fleet == Board.VLINE ? 6 : 0; v.level = 2; dbg.add(v);
                }
            } catch (Exception e) { Log.w("FRAME", "debug.frame.trains not understood: " + tp); }
        }
        String zp = Sys.prop("debug.frame.zoom");
        if (zp.equals(zoomProp)) return;
        zoomProp = zp;
        try {
            String[] f = zp.trim().split("[ ,]+");
            if (zp.trim().length() == 0) { glideTo(1f, getWidth() / 2f, getHeight() / 2f); return; }
            float z = Float.parseFloat(f[0]), x = f.length > 2 ? Float.parseFloat(f[1]) * inv : getWidth() / 2f, y = f.length > 2 ? Float.parseFloat(f[2]) * inv : getHeight() / 2f;
            Board m = board; if (m != null && m.hi >= 2 && z > 1f) preloadHi(getContext(), night);
            glideTo(z, x, y);
        } catch (Exception e) { Log.w("FRAME", "debug.frame.zoom not understood: " + zp); }
    }
    private void watchRoads(boolean wanted) {
        Board bd = board;
        transit.watchRoads(bd == null ? null : bd.liveLink, wanted);
    }

    /** Stop animating; what is on screen stays while the view slides away. */
    public void close() { open = false; watchRoads(false); }
    /** The view is off screen: nothing more to draw. */
    public void hidden() {
        open = false; shown = false; watchRoads(false);
        art2 = null; tiles = null; tilesFor = null; dA = null; sharpNow = false;       // the double-size pictures are only kept while the board is up
    }
    public boolean isOpen() { return open; }

    /** New departure data: recompute the words at the next frame. */
    public void refresh() { infoDirty = true; syncAt = 0; }

    private void select(int r) {
        if (r == row || r < 0 || r >= Transit.ROWS) return;
        row = r; selT = 0f; infoDirty = true; routeFor = -1;
    }

    // ------------------------------------------------------------------ type

    private static float base(float cy, float size) { return cy + size * Fonts.CAP / 2f; }

    private void text(Canvas cv, String s, float x, float y, float size, boolean bold, int col, Paint.Align al) {
        tx.setTextAlign(al); tx.setTypeface(bold ? monoB : monoR); tx.setTextSize(size); tx.setColor(col);
        float trail = size * 0.04f;
        cv.drawText(s, x + (al == Paint.Align.RIGHT ? trail : al == Paint.Align.CENTER ? trail / 2f : 0f), y, tx);
    }

    private float width(String s, float size, boolean bold) {
        tx.setTypeface(bold ? monoB : monoR); tx.setTextSize(size);
        return tx.measureText(s) - size * 0.04f;
    }

    private String clip(String s, float maxW, float size, boolean bold) {
        if (width(s, size, bold) <= maxW) return s;
        int n = s.length();
        while (n > 1 && width(s.substring(0, n) + "…", size, bold) > maxW) n--;
        return s.substring(0, n).trim() + "…";
    }

    private static String mins(long m) {
        if (m < 100) return m + " MIN";
        return (m / 60) + "H " + (m % 60 < 10 ? "0" : "") + (m % 60) + "M";
    }

    private String at(long ms) { return clock.format(new Date(ms)); }

    private static float ease(float t) { t = t < 0 ? 0 : t > 1 ? 1 : t; return 1f - (1f - t) * (1f - t) * (1f - t); }
    /** Ease out with a little overshoot. */
    private static float back(float t) { t = t < 0 ? 0 : t > 1 ? 1 : t; float u = t - 1f; return 1f + 2.3f * u * u * u + 1.3f * u * u; }

    /** A small rounded label, drawn once and kept. */
    private Bitmap chip(String s, int fg, int bgCol) {
        String key = s + '|' + fg + '|' + bgCol;
        Bitmap b = chips.get(key);
        if (b != null) return b;
        if (chips.size() > 48) chips.clear();
        float w = width(s, 11f, true) + 16f, h = 19f;
        b = Bitmap.createBitmap((int) Math.ceil(w * ss), (int) Math.ceil(h * ss), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b); c.scale(ss, ss);
        p.setStyle(Paint.Style.FILL); p.setColor(bgCol); c.drawRoundRect(0f, 0f, w, h, 9.5f, 9.5f, p);
        text(c, s, w / 2f, base(h / 2f, 11f), 11f, true, fg, Paint.Align.CENTER);
        chips.put(key, b);
        return b;
    }

    /** Place a chip centred over cx with its foot at `bottom`, snapped to device pixels so the type stays crisp. */
    private void drawChip(Canvas cv, Bitmap b, float cx, float bottom, float alpha) {
        if (alpha <= 0.01f) return;
        float w = b.getWidth() * inv, h = b.getHeight() * inv;
        float l = Math.round((cx - w / 2f) * ss) * inv, t = Math.round((bottom - h) * ss) * inv;
        l = Math.max(4f, Math.min(getWidth() - w - 4f, l));
        dstF.set(l, t, l + w, t + h);
        blockP.setAlpha(Math.round(255 * Math.min(1f, alpha)));
        cv.drawBitmap(b, null, dstF, blockP);
    }

    // ------------------------------------------------------------------ the words

    private static Transit.Dep lead(Transit.Dep[][] board, int r, long now) {
        if (r >= board.length || board[r] == null) return null;
        for (Transit.Dep d : board[r]) if (!d.cancelled && d.when - now - Transit.WALK_S[r] * 1000L >= 0) return d;
        return null;
    }

    private void rebuildInfo(long now) {
        Transit.Dep[][] board = transit.board();
        boolean train = row < Transit.TRAIN_ROWS;
        int lineCol = train ? LINE_TRAIN : LINE_BUS;
        long walkMs = Transit.WALK_S[row] * 1000L;

        // ---- top right: every service, and how long until you would have to leave for it
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < Transit.ROWS; r++) {
            Transit.Dep d = lead(board, r, now);
            if (d == null) { rowTxt[r] = "--"; rowCol[r] = SUB; }
            else {
                long leave = d.when - now - Transit.WALK_S[r] * 1000L;
                rowTxt[r] = leave < 60000 ? "NOW" : mins(leave / 60000);
                rowCol[r] = leave < GO_MS ? GO : INK;
            }
            sb.append(rowTxt[r]).append(rowCol[r] == GO ? '!' : ' ');
        }
        String sig = sb.append(row).toString();
        if (!sig.equals(list.sig)) {
            list.sig = sig;
            Canvas c = list.begin();
            text(c, "LEAVE IN", X1, 28f, 10.5f, false, SUB, Paint.Align.RIGHT);
            for (int r = 0; r < Transit.ROWS; r++) {
                float y = LIST_Y0 + r * LIST_DY;
                boolean sel = r == row; int lc = r < Transit.TRAIN_ROWS ? LINE_TRAIN : LINE_BUS;
                if (r < Transit.TRAIN_ROWS) { p.setStyle(Paint.Style.FILL); p.setColor(lc); c.drawRoundRect(800f, y - 11.5f, 804.5f, y + 2f, 2f, 2f, p); }
                else {
                    String[] rt = Transit.ROUTES[r]; String s = rt[0];
                    for (int k = 1; k < rt.length; k++) s += "·" + rt[k];
                    text(c, s, 805f, y - 0.5f, 11f, true, lc, Paint.Align.RIGHT);
                }
                text(c, Transit.DEST[r], 816f, y, 13f, sel, sel ? INK : 0xFFB4B4BC, Paint.Align.LEFT);
                boolean go = rowCol[r] == GO;
                text(c, rowTxt[r], X1, y, 13f, sel || go, go ? GO : sel ? INK : SUB, Paint.Align.RIGHT);
            }
        }

        // ---- top left: which service this is
        boolean fresh = train ? transit.trainFresh() : transit.busFresh();
        Transit.Alert[] al = train ? transit.alerts() : new Transit.Alert[0];
        String top; int topCol; boolean topBold = false;
        if (al.length > 0) {
            boolean act = al[0].activeNow();
            String pre = act ? "ALERT" : "FROM " + dayFmt.format(new Date(al[0].start)).toUpperCase(Locale.US);
            String more = al.length > 1 ? "  +" + (al.length - 1) + " MORE" : "";
            top = clip(pre + " · " + al[0].header.toUpperCase(Locale.US), 640f - width(more, 11f, false), 11f, act) + more;
            topCol = act ? HOT : AMBER; topBold = act;
        } else { top = Anon.on ? "THE STATION \u00B7 DEPARTURES" : C.station.length() > 0 ? C.station + " \u00B7 DEPARTURES" : "DEPARTURES"; topCol = SUB; }
        String sub = where(row) + " · " + Math.round(Transit.WALK_S[row] / 60f) + " MIN WALK" + (fresh ? "" : " · NO LIVE DATA");
        if (!top.equals(notice.sig)) { notice.sig = top; text(notice.begin(), top, X0, 25f, 11f, topBold, topCol, Paint.Align.LEFT); }
        sig = row + sub;
        if (!sig.equals(title.sig)) {
            title.sig = sig;
            Canvas c = title.begin();
            float x = X0;
            p.setStyle(Paint.Style.FILL); p.setColor(lineCol);
            if (train) { c.drawRoundRect(x, 41f, x + 8f, 67f, 4f, 4f, p); x += 20f; }
            else {
                for (String rt : Transit.ROUTES[row]) {
                    c.drawRoundRect(x, 41f, x + 56f, 67f, 13f, 13f, p);
                    text(c, rt, x + 28f, base(54f, 15f), 15f, true, 0xFFFFFFFF, Paint.Align.CENTER);
                    x += 62f;
                }
                x += 6f;
            }
            text(c, Transit.DEST[row], x, 63f, 24f, true, INK, Paint.Align.LEFT);
            text(c, sub, X0, 86f, 12f, false, fresh ? SUB : HOT, Paint.Align.LEFT);
        }

        // ---- bottom left: when to leave, and the next three departures
        Transit.Dep[] all = row < board.length && board[row] != null ? board[row] : new Transit.Dep[0];
        Transit.Dep ld = lead(board, row, now);
        String label, unit, unitB = "", by;
        digitsB = "";
        if (ld == null) { digits = ""; label = "NOTHING LISTED YOU CAN STILL CATCH"; unit = ""; by = ""; ansCol = SUB; }
        else {
            long leave = ld.when - now - walkMs;
            if (leave < 60000) { digits = String.valueOf(leave / 1000); unit = "SEC"; label = "GO NOW"; ansCol = GO; }
            else if (leave < 100 * 60000L) { digits = String.valueOf(leave / 60000); unit = "MIN"; label = "LEAVE IN"; ansCol = leave < GO_MS ? GO : INK; }
            else {
                long mn = (leave / 60000L) % 60;
                digits = String.valueOf(leave / 3600000L); unit = "HR"; digitsB = (mn < 10 ? "0" : "") + mn; unitB = "MIN"; label = "LEAVE IN"; ansCol = INK;
            }
            by = "OUT THE DOOR BY " + at(ld.when - walkMs) + " · FOR THE " + at(ld.when);
            if (row == CITY_ROW && ld.cityAt > 0) by += (Anon.on ? " · CITY " : " · " + C.cityLabel + " ") + at(ld.cityAt);
            else if (ld.arrAt > 0) by += " · " + Transit.DEST[row] + " " + at(ld.arrAt);
        }
        float dw = digitsWidth(digits), ux = X0 + dw + 12f;
        digitsBX = ux + width(unit, 24f, true) + 16f;
        float uxB = digitsBX + digitsWidth(digitsB) + 12f;
        sb.setLength(0);
        sb.append(row).append(label).append(unit).append(unitB).append(by).append(ansCol).append((int) dw).append((int) uxB);
        String[][] cell = new String[3][6]; int[][] col = new int[3][6]; boolean[] bold = new boolean[3]; int[] lvl = new int[3]; boolean anyLvl = false;
        int shown = 0; boolean firstCan = true;
        for (int k = 0; k < all.length && shown < 3; k++) {
            Transit.Dep d = all[k];
            if (d.when < now - 20000) continue;
            long leave = d.when - now - walkMs;
            boolean can = leave >= 0 && !d.cancelled, first = can && firstCan;
            if (first) firstCan = false;
            int c0 = can ? INK : SUB;
            cell[shown][0] = at(d.when); col[shown][0] = c0;
            cell[shown][1] = d.when - now < 60000 ? "NOW" : mins((d.when - now) / 60000); col[shown][1] = c0;
            if (d.cancelled) { cell[shown][2] = "CANCELLED"; col[shown][2] = HOT; }
            else if (!can) { cell[shown][2] = "TOO LATE"; col[shown][2] = Skin.alpha(HOT, 0.85f); }
            else if (leave < GO_MS) { cell[shown][2] = leave < 60000 ? "GO NOW" : "1 MIN"; col[shown][2] = GO; }
            else { cell[shown][2] = mins(leave / 60000); col[shown][2] = INK; }
            String st; int sc = can ? INK : SUB;
            if (d.cancelled) { st = "–"; sc = SUB; }
            else if (!d.live) { st = "TIMETABLE"; sc = SUB; }
            else if (!d.hasDelay) st = "LIVE";
            else if (d.delay >= 60) { st = (d.delay / 60) + " MIN LATE"; if (can) sc = AMBER; }
            else if (d.delay <= -60) st = (-d.delay / 60) + " MIN EARLY";
            else st = "ON TIME";
            cell[shown][3] = st; col[shown][3] = sc;
            cell[shown][4] = d.line(); col[shown][4] = c0;
            long arr = row == CITY_ROW ? d.cityAt : d.arrAt;
            cell[shown][5] = arr > 0 ? at(arr) : (row == CITY_ROW || C.arrives[row] ? "--" : ""); col[shown][5] = arr > 0 ? c0 : SUB;
            bold[shown] = first;
            lvl[shown] = d.cancelled ? 0 : levelFor(d, row); anyLvl |= lvl[shown] > 0;
            for (int q = 0; q < 6; q++) sb.append(cell[shown][q]).append(col[shown][q]);
            sb.append(lvl[shown]);
            shown++;
        }
        sig = sb.toString();
        if (!sig.equals(table.sig)) {
            table.sig = sig;
            Canvas c = table.begin();
            text(c, label, X0, 426f, 12f, ansCol == GO, ansCol == GO ? GO : SUB, Paint.Align.LEFT);
            if (unit.length() > 0) text(c, unit, ux, DIGIT_TOP + DIGIT_H - 3f, 24f, true, ansCol, Paint.Align.LEFT);
            if (unitB.length() > 0) text(c, unitB, uxB, DIGIT_TOP + DIGIT_H - 3f, 24f, true, ansCol, Paint.Align.LEFT);
            text(c, by, X0, 538f, 12f, false, 0xFFB4B4BC, Paint.Align.LEFT);
            float cT = X0, cIn = 160f, cLeave = 244f, cRun = 258f, cLine = 356f, cLoad = 440f, cArr = 528f, hy = 560f;
            text(c, "DEPARTS", cT, hy, 10.5f, false, SUB, Paint.Align.LEFT);
            text(c, "IN", cIn, hy, 10.5f, false, SUB, Paint.Align.RIGHT);
            text(c, "LEAVE IN", cLeave, hy, 10.5f, false, SUB, Paint.Align.RIGHT);
            text(c, "RUNNING", cRun, hy, 10.5f, false, SUB, Paint.Align.LEFT);
            text(c, train ? "LINE" : "ROUTE", cLine, hy, 10.5f, false, SUB, Paint.Align.LEFT);
            if (anyLvl) text(c, "LOAD", cLoad, hy, 10.5f, false, SUB, Paint.Align.LEFT);       // how full: usually, or right now if the feed says
            if (row == CITY_ROW) text(c, Anon.on ? "IN CITY" : "AT " + C.cityLabel, cArr, hy, 10.5f, false, SUB, Paint.Align.RIGHT);
            else if (C.arrives[row]) text(c, "ARRIVES", cArr, hy, 10.5f, false, SUB, Paint.Align.RIGHT);
            for (int k = 0; k < shown; k++) {
                float y = 580f + k * 20f;
                text(c, cell[k][0], cT, y, 12.5f, bold[k], col[k][0], Paint.Align.LEFT);
                text(c, cell[k][1], cIn, y, 12.5f, bold[k], col[k][1], Paint.Align.RIGHT);
                text(c, cell[k][2], cLeave, y, 12.5f, bold[k] || col[k][2] == GO || col[k][2] == HOT, col[k][2], Paint.Align.RIGHT);
                text(c, cell[k][3], cRun, y, 12.5f, false, col[k][3], Paint.Align.LEFT);
                text(c, cell[k][4], cLine, y, 12.5f, false, col[k][4], Paint.Align.LEFT);
                text(c, cell[k][5], cArr, y, 12.5f, false, col[k][5], Paint.Align.RIGHT);
                if (lvl[k] > 0) pips(c, cLoad, y - 9.5f, lvl[k], col[k][0] == INK ? 1f : 0.55f, 4f, 10f, 2.2f);
            }
            if (shown == 0) text(c, "NO MORE SERVICES LISTED", cT, 580f, 12.5f, false, SUB, Paint.Align.LEFT);
        }

        // ---- the label that rides on the chosen service's next vehicle
        if (labVeh != null) {
            float t = (float) ((labVeh.when - now) / 1000.0);
            long lv = (long) (labVeh.when - now) - walkMs;
            String s = t < 45f ? "NOW" : mins((long) Math.ceil(t / 60f));
            if (!train && Transit.ROUTES[row].length > 1) s = labVeh.route + " \u00B7 " + s;
            int lc = lv < 0 ? HOT : lv < GO_MS ? GO : INK;
            String key = s + lc;
            if (!key.equals(labKey) || labChip == null) { labKey = key; labChip = chip(s, lc, 0xF2121215); }
        }
        if (homeChip == null && !Anon.on) homeChip = chip("HOME", BG, HOME);        // (the demo marks no home)
        if (stopChip == null || stopChipRow != row) { stopChipRow = row; stopChip = chip(train ? where(row) : "STOP", BG, lineCol); }

        applyLive(now);
        Board bd0 = StationView.board;
        if (bd0 != null) sortShops(bd0, now);

        // ---- bottom right: the time
        sig = at(now);
        if (!sig.equals(corner.sig)) {
            corner.sig = sig;
            text(corner.begin(), sig, X1, 556f, 15f, true, INK, Paint.Align.RIGHT);
        }
    }

    // ------------------------------------------------------------------ the chiselled numerals

    private float digitsWidth(String s) {
        float w = 0f;
        for (int i = 0; i < s.length(); i++) {
            Bitmap g = DigitView.glyph(getContext(), s.charAt(i), Math.round(DIGIT_H * ss));
            if (g != null) w += g.getWidth() * (DIGIT_H / g.getHeight()) - DIGIT_H * 0.02f;
        }
        return w;
    }

    private int digitInk = 0;
    private void drawDigits(Canvas cv, float dt, float alpha, float dy) {
        String both = digits + ' ' + digitsB;
        if (!both.equals(digitsWas)) { if (digitsWas.length() > 0) digitV -= 150f; digitsWas = both; }
        digitV += (-210f * digitHop - 17f * digitV) * dt; digitHop += digitV * dt;
        if (digitHop > 0f && digitV > 0f) { digitHop = 0f; digitV = -digitV * 0.3f; }
        if (digits.length() == 0 || alpha <= 0.01f) return;
        if (digitInk != ansCol) { digitInk = ansCol; digitP.setColorFilter(DigitView.inkFilter(ansCol, BG)); }
        digitP.setAlpha(Math.round(255 * Math.min(1f, alpha)));
        int n = 0;
        for (int pass = 0; pass < 2; pass++) {
            String d = pass == 0 ? digits : digitsB;
            float x = pass == 0 ? X0 - 3f : digitsBX - 3f;
            for (int i = 0; i < d.length(); i++, n++) {
                Bitmap g = DigitView.glyph(getContext(), d.charAt(i), Math.round(DIGIT_H * ss));
                if (g == null) continue;
                float gw = g.getWidth() * (DIGIT_H / g.getHeight());
                float top = DIGIT_TOP + dy + digitHop * Math.max(0.3f, 1f - n * 0.22f), gx = x;
                if (dy == 0f && digitHop == 0f) { top = Sys.snap(top); gx = Sys.snap(x); }      // at rest: exactly on the panel's pixels
                dstF.set(gx, top, gx + gw, top + DIGIT_H);
                cv.drawBitmap(g, null, dstF, digitP);
                x += gw - DIGIT_H * 0.02f;
            }
        }
    }

    // ------------------------------------------------------------------ the departure board's vehicles

    /** Lay the part of a track's front band that falls inside a carriage's rectangle back over the carriage. */
    private void front(Canvas cv, Board m, Art a, int track, float l, float t, float r, float b, int hk) {
        Bitmap f = track == 0 ? a.tf0 : a.tf1; int[] ys = m.frontY[track];
        if (f == null || ys == null) return;
        int cw = m.frontCw, h = m.frontH[track], stride = cw + 2 * m.frontPad;
        int i0 = Math.max(0, (int) Math.floor(l / cw)), i1 = Math.min(ys.length - 1, (int) Math.floor(r / cw));
        cv.save();
        cv.clipRect(l, t, r, b);
        for (int i = i0; i <= i1; i++) {
            float y = ys[i];
            if (y + h <= t || y >= b) continue;
            srcR.set((i * stride + m.frontPad) * hk, 0, (i * stride + m.frontPad + cw) * hk, h * hk);
            dstF.set(i * cw, y, (i + 1) * cw, y + h);
            cv.drawBitmap(f, srcR, dstF, soft);
        }
        cv.restore();
    }

    private Veh find(int r, String trip) {
        for (int i = 0; i < vehs.size(); i++) { Veh v = vehs.get(i); if (v.row == r && v.trip.equals(trip)) return v; }
        return null;
    }

    /**
     * How full a departure is likely to be, 1 (plenty of seats) to 4 (crowded), or 0 where nothing is known. Live
     * occupancy from the vehicle feed if it ever carries any; otherwise, for trains, the usual load at that time of
     * that kind of day (a year of the Department's counts at this station), shared among today's trains. Nothing is
     * published for buses.
     */
    private int levelFor(Transit.Dep d, int r) {
        if (d.occ >= 0) { int l = Board.levelOf(d.occ); if (l > 0) return l; }
        Board m = board;
        if (r >= Transit.TRAIN_ROWS || m == null) return 0;
        cal.setTimeInMillis(d.when);
        int dow = cal.get(java.util.Calendar.DAY_OF_WEEK), day = dow == java.util.Calendar.SATURDAY ? 1 : dow == java.util.Calendar.SUNDAY ? 2 : 0;
        return m.loadLevel(day, C.direction[r], cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE), d.perHour);
    }

    /** The load meter: four pips, as many lit as the level, green while there are seats, amber for standing, red for crowded. */
    private void pips(Canvas c, float x, float top, int level, float alpha, float w, float h, float gap) {
        int on = level >= 4 ? HOT : level == 3 ? AMBER : GO;
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 4; i++) {
            p.setColor(i < level ? Skin.alpha(on, alpha) : Skin.alpha(INK, 0.20f * alpha));
            float l = x + i * (w + gap);
            c.drawRoundRect(l, top, l + w, top + h, w * 0.4f, w * 0.4f, p);
        }
    }

    private void sync(long now, long up) {
        // V/Line trains running through. They share the tracks with the stopping trains, so one is never let through
        // a train that is standing at the platform or close either side of it: it is held to follow 80 s behind.
        ArrayList<Transit.Pass> through = transit.passes(now);
        for (int i = 0; i < through.size(); i++) {
            Transit.Pass x = through.get(i); Veh v = null;
            for (int q = 0; q < passers.size(); q++) if (passers.get(q).trip.equals(x.trip)) { v = passers.get(q); break; }
            if (v == null) { v = new Veh(); v.fleet = Board.VLINE; v.row = x.row; v.trip = x.trip; v.cars = x.cars; v.when = x.when; passers.add(v); }
            v.target = x.when; v.seen = up;
            double when = x.when;
            for (int q = 0; q < vehs.size(); q++) {
                Veh o = vehs.get(q);
                if (o.row == v.row && when > o.when - 100000 && when < o.when + 80000) when = o.when + 80000;
            }
            if (Math.abs(v.when - now) > 70000 || when > v.when) v.when = when;      // (never moved once it is in sight, except back)
        }
        for (int i = passers.size() - 1; i >= 0; i--) if (now - passers.get(i).when > 150000 || up - passers.get(i).seen > 60000) passers.remove(i);
        Transit.Dep[][] board = transit.board();
        for (int r = 0; r < Transit.ROWS && r < board.length; r++) {
            if (board[r] == null) continue;
            for (Transit.Dep d : board[r]) {
                if (d.cancelled) continue;
                Veh v = find(r, d.trip);
                if (v == null) { v = new Veh(); v.row = r; v.trip = d.trip; v.route = d.line(); v.when = d.when; vehs.add(v); }
                v.target = d.when; v.seen = up; v.level = levelFor(d, r);
            }
        }
        for (int i = vehs.size() - 1; i >= 0; i--) {
            Veh v = vehs.get(i);
            boolean left = now - v.when > 150000, vanished = up - v.seen > 45000 && v.when > now + 30000;    // drove off / dropped from the feed
            if (left || vanished) { v.gone = true; if (v.car != null) v.car.veh = null; vehs.remove(i); }
        }
    }

    /** Metres along its track for a train that leaves the platform in `t` seconds (negative: it has left). */
    private static float pos(Board.Track k, float[] kin, float t) {
        if (t > kin[0]) {                                                    // on its way in: cruising, then braking to a stand
            float tau = t - kin[0], tb = kin[1] / kin[2];
            float d = tau < tb ? 0.5f * kin[2] * tau * tau : 0.5f * kin[1] * tb + kin[1] * (tau - tb);
            return k.stop - d;
        }
        if (t >= 0f) return k.stop;                                          // doors open
        float g = -t, ta = kin[1] / kin[3];
        return k.stop + (g < ta ? 0.5f * kin[3] * g * g : 0.5f * kin[1] * ta + kin[1] * (g - ta));
    }

    private static float edge(float s, float len) {
        float a = Math.min(s, len - s) / EDGE_M;
        return a < 0f ? 0f : a > 1f ? 1f : a;
    }

    /** The point `s` metres along a track -> atX, atY (picture px), atH (heading, degrees), atG (ground depth). */
    private void at(Board.Track k, float s) {
        float[] S = k.s; int n = S.length;
        if (s <= S[0]) { atX = k.x[0]; atY = k.y[0]; atH = k.h[0]; atG = k.g[0]; atI = 0; return; }
        if (s >= S[n - 1]) { atX = k.x[n - 1]; atY = k.y[n - 1]; atH = k.h[n - 1]; atG = k.g[n - 1]; atI = n - 2; return; }
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) { int mid = (lo + hi) >>> 1; if (S[mid] <= s) lo = mid; else hi = mid; }
        float f = (s - S[lo]) / (S[hi] - S[lo]);
        atX = k.x[lo] + (k.x[hi] - k.x[lo]) * f; atY = k.y[lo] + (k.y[hi] - k.y[lo]) * f; atH = f < 0.5f ? k.h[lo] : k.h[hi];
        atG = k.g[lo] + (k.g[hi] - k.g[lo]) * f; atI = lo;
    }

    // ------------------------------------------------------------------ drawing what moves

    /** Lay back whatever stands in front of something just drawn over (l, t, r, b) with its feet at ground depth g. */
    private void lay(Canvas cv, Art a, Board bd, float l, float t, float r, float b, float g, byte ignore) {
        int n = bd.patches(l, t, r, b, g, ignore, patch);
        Paint pp = hk == 1 && zoom == 1f ? raw : soft;                       // pixel for pixel, unless the map is enlarged
        for (int q = 0; q < n; q++) {
            int o = q * 6;
            dstI.set(patch[o], patch[o + 1], patch[o + 2], patch[o + 3]);
            int w = patch[o + 2] - patch[o], h = patch[o + 3] - patch[o + 1];
            if (hk == 1) { srcR.set(patch[o + 4], patch[o + 5], patch[o + 4] + w, patch[o + 5] + h); cv.drawBitmap(dA.cut, srcR, dstI, pp); }
            else {
                int pg = bd.cutPage(patch[o + 5]), y0 = patch[o + 5] - bd.cutPageY[pg]; Bitmap page = ((Hi) dA).pages[pg];
                if (page == null) continue;
                srcR.set(patch[o + 4] * 2, y0 * 2, (patch[o + 4] + w) * 2, (y0 + h) * 2);
                cv.drawBitmap(page, srcR, dstI, pp);
            }
        }
    }

    private void headlight(Canvas cv, float x, float y, float size) {
        if (glow == null) {
            glow = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
            Paint g = new Paint(Paint.ANTI_ALIAS_FLAG);
            g.setShader(new RadialGradient(24f, 24f, 24f, new int[]{0xD0FFF3C8, 0x50FFE9A8, 0x00FFE9A8}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            new Canvas(glow).drawCircle(24f, 24f, 24f, g);
        }
        dstF.set(x - size, y - size * 0.6f, x + size, y + size * 0.6f);
        cv.drawBitmap(glow, null, dstF, soft);
    }

    private void drawCar(Canvas cv, Art a, Board bd, Town.Car c) {
        if (c.alpha <= 0.02f) return;
        Board.Sheet sh = c.bus ? bd.bus : bd.auto; Bitmap bm = c.bus ? dA.bus : dA.auto;
        float x = bd.px(c.a, c.c), y = bd.py(c.a, c.c, 0f), g = Board.gd(c.a, c.c);
        if (a.night && c.alpha > 0.5f) {                                     // the road ahead, lit
            float th = (float) Math.toRadians(c.hd) - bd.ang, ah = c.len / 2f + (c.bus ? 5f : 4f);
            float ha = c.a + (float) Math.cos(th) * ah, hc = c.c + (float) Math.sin(th) * ah, hx = bd.px(ha, hc), hy = bd.py(ha, hc, 0f), sz = c.bus ? 17f : 12f;
            headlight(cv, hx, hy, sz);
            lay(cv, a, bd, hx - sz, hy - sz * 0.6f, hx + sz, hy + sz * 0.6f, Board.gd(ha, hc), Board.K_OTHER);
        }
        int n = sh.n, i = Math.round(c.hd / (360f / n)) % n;
        if (i < 0) i += n;
        int cx = (i % sh.cols) * sh.cw, cy = ((c.bus ? 0 : c.colour * (n / sh.cols)) + i / sh.cols) * sh.ch;
        srcR.set(cx * hk, cy * hk, (cx + sh.cw) * hk, (cy + sh.ch) * hk);
        float l = x - sh.ox, t = y - sh.oy;
        dstF.set(l, t, l + sh.cw, t + sh.ch);
        soft.setAlpha(Math.round(255 * c.alpha));
        cv.drawBitmap(bm, srcR, dstF, soft);
        soft.setAlpha(255);
        lay(cv, a, bd, l, t, l + sh.cw, t + sh.ch, g, Board.K_OTHER);
        if (c.veh != null && c.veh == labVeh) { labOn = true; labX = x; labY = t + 4f; }
        if (c.veh != null && c.veh.level > 0 && c.veh != labVeh && nMeter < 16) { int mq = nMeter++ * 4; meter[mq] = x; meter[mq + 1] = t + 6f; meter[mq + 2] = c.veh.level; meter[mq + 3] = c.alpha; }
    }

    private ColorFilter look(int i, boolean night) {
        int d = night ? 1 : 0;
        ColorFilter f = looks[d][i];
        if (f != null) return f;
        int top = TOPS[i % TOPS.length], leg = LEGS[(i / 3) % LEGS.length], skin = SKIN[(i / 5) % SKIN.length];
        float k = night ? 0.56f / 255f : 1f / 255f, kb = night ? 0.78f / 255f : 1f / 255f;
        // the sprites are drawn in pure red (the top), green (trousers, or the bicycle) and blue (skin; hair is a darker blue)
        f = new ColorMatrixColorFilter(new float[]{
                ((top >> 16) & 255) * k, ((leg >> 16) & 255) * k, ((skin >> 16) & 255) * k, 0, 0,
                ((top >> 8) & 255) * k, ((leg >> 8) & 255) * k, ((skin >> 8) & 255) * k, 0, 0,
                (top & 255) * kb, (leg & 255) * kb, (skin & 255) * kb, 0, 0,
                0, 0, 0, 1, 0});
        looks[d][i] = f;
        return f;
    }

    private void drawMan(Canvas cv, Art a, Board bd, Town.Man m) {
        if (m.alpha <= 0.02f) return;
        Board.Sheet sh = m.type == Town.BIKE ? bd.bike : m.type == Town.RUN ? bd.run : bd.ped;
        Bitmap bm = m.type == Town.BIKE ? dA.bike : m.type == Town.RUN ? dA.run : dA.ped;
        float x = bd.px(m.a, m.c), y = bd.py(m.a, m.c, m.z);
        int n = sh.n, i = Math.round(m.hd / (360f / n)) % n;
        if (i < 0) i += n;
        boolean still = m.state != 0 && !m.last;
        int f = still && m.type != Town.BIKE ? 0 : ((int) m.ph) % sh.frames;        // (frame 0: standing, feet together)
        srcR.set(f * sh.cw * hk, i * sh.ch * hk, (f + 1) * sh.cw * hk, (i + 1) * sh.ch * hk);
        float l = x - sh.ox, t = y - sh.oy;
        dstF.set(l, t, l + sh.cw, t + sh.ch);
        manP.setColorFilter(look(m.look, a.night)); manP.setAlpha(Math.round(255 * m.alpha));
        cv.drawBitmap(bm, srcR, dstF, manP);
        lay(cv, a, bd, l, t, l + sh.cw, t + sh.ch, Board.gd(m.a, m.c), m.z > 3f ? Board.K_PLATFORM : Board.K_OTHER);
    }

    /** A scatter of stars on the panel around the night board (never under the board or the words). */
    private void makeStars(Board m) {
        java.util.Random r = new java.util.Random(11);
        float w = getWidth(), h = getHeight();
        float[] hx = new float[4], hy = new float[4]; float cx = 0f, cy = 0f;
        for (int i = 0; i < 4; i++) { hx[i] = IX + m.hullX[i] * inv; hy[i] = IY + m.hullY[i] * inv; cx += hx[i] / 4f; cy += hy[i] / 4f; }
        Block[] keep = {notice, title, list, table, corner};
        float[] a = new float[2 * 150], b = new float[2 * 40], tw = new float[3 * 9]; int na = 0, nb = 0, nt = 0;
        for (int q = 0; q < 900 && na < a.length; q++) {
            float x = 10f + r.nextFloat() * (w - 20f), y = 8f + r.nextFloat() * (h - 16f);
            boolean in = true;
            for (int i = 0; i < 4 && in; i++) {                              // inside the board's outline, grown by its height and thickness
                int j = (i + 1) % 4;
                float ex = hx[j] - hx[i], ey = hy[j] - hy[i], len = (float) Math.hypot(ex, ey);
                float side = ((x - hx[i]) * ey - (y - hy[i]) * ex) / len, ref = ((cx - hx[i]) * ey - (cy - hy[i]) * ex) / len;
                if (side * Math.signum(ref) < -44f) in = false;
            }
            if (in) continue;
            boolean words = x > X1 - 124f && y > 560f;
            for (Block k : keep) if (x > k.x - 8f && x < k.x + k.w + 8f && y > k.y - 6f && y < k.y + k.h + 6f) words = true;
            if (words) continue;
            float kind = r.nextFloat();
            if (kind < 0.05f && nt < tw.length) { tw[nt++] = x; tw[nt++] = y; tw[nt++] = r.nextFloat() * 6.28f; }
            else if (kind < 0.24f && nb < b.length) { b[nb++] = x; b[nb++] = y; }
            else { a[na++] = x; a[na++] = y; }
        }
        stars = java.util.Arrays.copyOf(a, na); starsBig = java.util.Arrays.copyOf(b, nb); twinkle = java.util.Arrays.copyOf(tw, nt);
    }

    private Veh labVeh;

    private void loadRoute(final Board m) {
        final Board.Track k = m.tracks[row];
        routeFor = row;
        if (k == null) { routeBmp = null; routeName = ""; return; }
        if (k.routeImg.equals(routeName) && routeBmp != null) return;
        routeBmp = null; routeName = "";
        final String name = k.routeImg; final int rx = k.rx, ry = k.ry;
        final Context app = getContext().getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                try {
                    final Bitmap b = png(app, name);
                    final int[] tl = tiles(b);
                    post(new Runnable() { public void run() {
                        Board mm = board; if (mm == null || mm.tracks[row] == null || !mm.tracks[row].routeImg.equals(name)) return;
                        routeBmp = b; routeTiles = tl; routeName = name; routeX = rx; routeY = ry; routeT = 0f;
                    } });
                } catch (Throwable e) { Log.w("FRAME", "route picture failed: " + e); }
            }
        }, "StationRoute").start();
    }

    /** The route picture is a thin line in a big empty rectangle: list the 48 px squares that actually hold some of it. */
    private static int[] tiles(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight(), T = 48, n = 0;
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int[] out = new int[((w + T - 1) / T) * ((h + T - 1) / T) * 4];
        for (int ty = 0; ty < h; ty += T) for (int tx = 0; tx < w; tx += T) {
            int x0 = w, y0 = h, x1 = -1, y1 = -1, ye = Math.min(h, ty + T), xe = Math.min(w, tx + T);
            for (int y = ty; y < ye; y++) for (int x = tx; x < xe; x++) {
                if ((px[y * w + x] >>> 24) != 0) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y; }
            }
            if (x1 >= x0) { out[n++] = x0; out[n++] = y0; out[n++] = x1 + 1; out[n++] = y1 + 1; }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /**
     * The board as it stands when nothing is moving: the picture with the cars that are parked in the car park
     * (each tucked behind whatever is in front of it), and that flattened onto the panel colour so the settled
     * screen is one opaque picture. Made again, off the UI thread, whenever a bay fills or empties.
     */
    private void buildComp(final Art a, final Board bd, final Town tn) {
        if (compBusy || getWidth() == 0) return;
        compBusy = true;
        final int stamp = tn.parkStamp;
        final boolean[] parked = tn.parked.clone(); final int[] colour = tn.parkColour.clone();
        final int w = Math.round(getWidth() * ss), h = Math.round(getHeight() * ss), ox = Math.round(IX * ss), oy = Math.round(IY * ss);
        Thread th = new Thread(new Runnable() {
            public void run() {
                try {
                    final Bitmap board = a.base.copy(Bitmap.Config.ARGB_8888, true);
                    Canvas c = new Canvas(board);
                    parkedCars(c, bd, a, 1, parked, colour, -1e9f, -1e9f, 1e9f, 1e9f);
                    final Bitmap flat = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    Canvas fc = new Canvas(flat);
                    fc.drawColor(BG); fc.drawBitmap(board, ox, oy, null);
                    flat.setHasAlpha(false);
                    post(new Runnable() { public void run() { comp = flat; pic = board; compFor = a; compStamp = stamp; compBusy = false; } });
                } catch (Throwable e) { Log.w("FRAME", "board composite failed: " + e); compBusy = false; }
            }
        }, "StationComp");
        th.setPriority(Thread.MIN_PRIORITY);
        th.start();
    }

    private static Board orderFor; private static int[] bayOrder;
    /** The bays, far to near (so a car nearer the camera is drawn over one behind it). */
    private static synchronized int[] bays(final Board bd) {
        if (orderFor == bd && bayOrder != null) return bayOrder;
        Integer[] idx = new Integer[bd.stA.length];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        java.util.Arrays.sort(idx, new java.util.Comparator<Integer>() {
            public int compare(Integer p, Integer q) { return Float.compare(Board.gd(bd.stA[q], bd.stC[q]), Board.gd(bd.stA[p], bd.stC[p])); }
        });
        int[] out = new int[idx.length];
        for (int i = 0; i < out.length; i++) out[i] = idx[i];
        orderFor = bd; bayOrder = out;
        return out;
    }

    /**
     * Stand the parked cars in their bays, each tucked behind whatever is in front of it. Only those touching the
     * rectangle (cl, ct, cr, cb) of the picture are drawn. `a` is the set to draw with; for the double-size set
     * (k = 2) the canvas must be scaled by 2 and the cut-outs come from its pages.
     */
    private static void parkedCars(Canvas c, Board bd, Art a, int k, boolean[] parked, int[] colour, float cl, float ct, float cr, float cb) {
        Board.Sheet sh = bd.auto; Rect s = new Rect(), d = new Rect(); RectF df = new RectF(); int[] pt = new int[6 * 24]; Paint pp = new Paint(Paint.FILTER_BITMAP_FLAG);
        for (int i0 : bays(bd)) {
            if (i0 >= parked.length || !parked[i0]) continue;
            float x = bd.px(bd.stA[i0], bd.stC[i0]), y = bd.py(bd.stA[i0], bd.stC[i0], 0f);
            float l = x - sh.ox, t = y - sh.oy;
            if (l > cr || t > cb || l + sh.cw < cl || t + sh.ch < ct) continue;
            int n = sh.n, i = Math.round(bd.stH[i0] / (360f / n)) % n;
            if (i < 0) i += n;
            int cx = (i % sh.cols) * sh.cw, cy = (colour[i0] * (n / sh.cols) + i / sh.cols) * sh.ch;
            s.set(cx * k, cy * k, (cx + sh.cw) * k, (cy + sh.ch) * k); df.set(l, t, l + sh.cw, t + sh.ch);
            c.drawBitmap(a.auto, s, df, pp);
            int np = bd.patches(l, t, l + sh.cw, t + sh.ch, Board.gd(bd.stA[i0], bd.stC[i0]), Board.K_OTHER, pt);
            for (int q = 0; q < np; q++) {
                int o = q * 6, w = pt[o + 2] - pt[o], h = pt[o + 3] - pt[o + 1];
                d.set(pt[o], pt[o + 1], pt[o + 2], pt[o + 3]);
                if (k == 1) { s.set(pt[o + 4], pt[o + 5], pt[o + 4] + w, pt[o + 5] + h); c.drawBitmap(a.cut, s, d, null); }
                else {
                    int pg = bd.cutPage(pt[o + 5]), y0 = pt[o + 5] - bd.cutPageY[pg]; Bitmap page = ((Hi) a).pages[pg];
                    if (page == null) continue;
                    s.set(pt[o + 4] * 2, y0 * 2, (pt[o + 4] + w) * 2, (y0 + h) * 2); c.drawBitmap(page, s, d, null);
                }
            }
        }
    }

    /** One tile of the settled board at double size: that piece of the big picture on the panel colour (so it is opaque), with the cars parked in it. */
    private static Bitmap bakeTile(Hi h, Board bd, int tx, int ty, boolean[] parked, int[] colour) {
        int W2 = h.base.getWidth(), H2 = h.base.getHeight();
        // each tile carries a one-pixel border of its neighbours, so that it joins them without a seam when the map is scaled
        int x0 = Math.max(0, tx * TILE - 1), y0 = Math.max(0, ty * TILE - 1), x1 = Math.min(W2, (tx + 1) * TILE + 1), y1 = Math.min(H2, (ty + 1) * TILE + 1);
        Bitmap b = Bitmap.createBitmap(x1 - x0, y1 - y0, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(BG);
        c.drawBitmap(h.base, new Rect(x0, y0, x1, y1), new Rect(0, 0, x1 - x0, y1 - y0), null);
        c.translate(-x0, -y0); c.scale(2f, 2f);
        parkedCars(c, bd, h, 2, parked, colour, x0 / 2f, y0 / 2f, x1 / 2f, y1 / 2f);
        b.setHasAlpha(false);
        return b;
    }

    /**
     * Make (or bring up to date) the tiles of the double-size board, off the UI thread: all of them the first time,
     * afterwards only those in which a car has come or gone.
     */
    private void bakeTiles(final Hi h, final Board bd, final Town tn) {
        tilesBusy = true;
        final int stamp = tn.parkStamp, cols = (h.base.getWidth() + TILE - 1) / TILE, rows = (h.base.getHeight() + TILE - 1) / TILE;
        final boolean[] parked = tn.parked.clone(); final int[] colour = tn.parkColour.clone();
        final boolean fresh = tiles == null || tilesFor != h || bakedPark == null;
        final boolean[] todo = new boolean[cols * rows];
        if (fresh) java.util.Arrays.fill(todo, true);
        else for (int i = 0; i < parked.length && i < bakedPark.length; i++) {
            if (parked[i] == bakedPark[i] && (!parked[i] || colour[i] == bakedColour[i])) continue;
            float l = bd.px(bd.stA[i], bd.stC[i]) - bd.auto.ox, t = bd.py(bd.stA[i], bd.stC[i], 0f) - bd.auto.oy;
            int c0 = Math.max(0, (int) ((l * 2 - 2) / TILE)), c1 = Math.min(cols - 1, (int) (((l + bd.auto.cw) * 2 + 2) / TILE));
            int r0 = Math.max(0, (int) ((t * 2 - 2) / TILE)), r1 = Math.min(rows - 1, (int) (((t + bd.auto.ch) * 2 + 2) / TILE));
            for (int r = r0; r <= r1; r++) for (int c = c0; c <= c1; c++) todo[r * cols + c] = true;
        }
        final Bitmap[] was = fresh ? null : tiles;
        Thread th = new Thread(new Runnable() {
            public void run() {
                try {
                    final Bitmap[] out = new Bitmap[cols * rows];
                    for (int i = 0; i < out.length; i++) out[i] = todo[i] ? bakeTile(h, bd, i % cols, i / cols, parked, colour) : was[i];
                    post(new Runnable() { public void run() {
                        tilesBusy = false;
                        if (!shown || art2 != h) return;
                        tiles = out; tilesFor = h; tCols = cols; tRows = rows; bakedPark = parked; bakedColour = colour; bakedStamp = stamp;
                    } });
                } catch (Throwable e) {
                    Log.w("FRAME", "double-size board failed (" + e + "): the zoomed map stays the ordinary picture enlarged");
                    post(new Runnable() { public void run() { art2 = null; tiles = null; } });      // tilesBusy stays set: not tried again until the board is next opened
                }
            }
        }, "StationTiles");
        th.setPriority(Thread.MIN_PRIORITY);
        th.start();
    }

    private String liveSaid = "";
    /** Bring the live travel times into the traffic: an approach running slower than usual is given more cars, a quiet one fewer. */
    private void applyLive(long now) {
        Town tn = town; Board bd = board;
        if (tn == null || bd == null) return;
        Transit.Road[] rd = transit.roads(); boolean any = false;
        for (int k = 0; k < tn.live.length; k++) {
            float f = 1f;
            for (Transit.Road r : rd) {
                if (r == null || r.id != bd.liveLink[k] || !r.ok || now - shiftMs - r.at > 900000L) continue;
                f = Math.max(0.7f, Math.min(1.5f, 1f + 0.35f * r.excess / Math.max(25f, r.usual()))); any = true;
            }
            tn.live[k] = f;
        }
        tn.liveFresh = any; tn.wet = wet;
        String said = String.format(Locale.US, "x%.2f x%.2f x%.2f x%.2f x%.2f", tn.live[0], tn.live[1], tn.live[2], tn.live[3], tn.live[4]);
        if (!said.equals(liveSaid)) { liveSaid = said; Log.i("FRAME", "board traffic against the usual (hs_n hs_s pr_e pr_w ms_w): " + said + (any ? "" : " (no live readings)")); }
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas cv) {
        if (!shown) { cv.drawColor(BG); return; }
        if (open) Pace.next(this);                                   // the board is always moving while it is up
        long ns = System.nanoTime();
        float dt = lastNs == 0 ? 0.016f : Math.min(0.1f, (ns - lastNs) / 1e9f);
        lastNs = ns;
        enterT += dt; selT += dt; runT += dt; routeT += dt; poiT += dt; poiOutT += dt;
        Art a = art; Board m = board;
        if (a == null || m == null) {
            cv.drawColor(BG);
            text(cv, "SETTING OUT THE BOARD", getWidth() / 2f, getHeight() / 2f, 12f, false, SUB, Paint.Align.CENTER);
            enterT = 0f;
            return;
        }
        long now = System.currentTimeMillis() + shiftMs, up = SystemClock.uptimeMillis();
        if (up - syncAt > 400) { syncAt = up; sync(now, up); readZoom(); }
        if (town == null || town.b != m) { town = new Town(m); townNew = true; }
        if (townNew) { townNew = false; watchRoads(open); applyLive(now); town.reset(now, vehs); lastNs = System.nanoTime(); enterT = 0f; dt = 0.016f; }
        boolean train = row < Transit.TRAIN_ROWS;
        int lineCol = train ? LINE_TRAIN : LINE_BUS;
        Board.Track sel = m.tracks[row];

        // the chosen service's next vehicle carries the label
        labVeh = null; labOn = false;
        double follow = 1.0 - Math.exp(-dt / 2.0);
        for (int i = 0; i < vehs.size(); i++) {
            Veh v = vehs.get(i);
            v.when += (v.target - v.when) * follow;                            // a changed prediction eases in rather than jumping
            if (v.row == row && v.when > now - 4000 && (labVeh == null || v.when < labVeh.when)) labVeh = v;
        }
        if (now / 1000 != infoSec || infoDirty) { infoSec = now / 1000; infoDirty = false; rebuildInfo(now); }
        if (routeFor != row) loadRoute(m);
        if (open) town.step(dt, now, vehs);
        if (compFor != a || compStamp != town.parkStamp) buildComp(a, m, town);

        // ---- zoom: glide to where a double tap sent it; choose the pictures to draw with
        if (gliding) {
            float kz = 1f - (float) Math.exp(-dt * 11f);
            zoom += (zoomT - zoom) * kz; bx += (bxT - bx) * kz; by += (byT - by) * kz;
            if (Math.abs(zoomT - zoom) < 0.004f && Math.abs(bxT - bx) < 0.3f && Math.abs(byT - by) < 0.3f) { zoom = zoomT; bx = bxT; by = byT; gliding = false; }
        }
        boolean zoomed = zoom > 1.0005f || Math.abs(bx - IX) > 0.2f || Math.abs(by - IY) > 0.2f;
        float zf = Math.max(0f, Math.min(1f, (zoom - 1f) / 0.22f)), ca = 1f - zf;      // the words give way to the map as it grows
        float zs = (float) Math.sqrt(zoom), zk = inv * zoom;                 // (zk: layout px to one picture px)
        Hi hi = art2;
        if (zoomed && m.hi >= 2) {
            if (hi == null || hi.night != a.night) preloadHi(getContext(), a.night);
            else if ((tiles == null || tilesFor != hi || bakedStamp != town.parkStamp) && !tilesBusy) bakeTiles(hi, m, town);
        }
        // The sharp set is used only if this frame's share of it fits in the GPU's cache with room to spare: the tiles
        // on screen, the cut-out pages for that part of the board, and the sprite sheets. (Zoomed only a little, nearly
        // the whole board is on screen and it does not fit: the ordinary picture is enlarged instead.) It is switched
        // in while the map is at rest, never under a moving finger, because loading it takes a moment.
        float vl = -bx / zk, vt = -(by + bob) / zk, vr = (getWidth() - bx) / zk, vb = (getHeight() - by - bob) / zk;      // the part of the picture on screen
        int tc0 = 0, tc1 = -1, tr0 = 0, tr1 = -1; boolean sharp = false;
        if (zoomed && hi != null && hi.night == a.night && tiles != null && tilesFor == hi) {
            tc0 = Math.max(0, (int) Math.floor(vl * 2f / TILE)); tc1 = Math.min(tCols - 1, (int) Math.floor(vr * 2f / TILE));
            tr0 = Math.max(0, (int) Math.floor(vt * 2f / TILE)); tr1 = Math.min(tRows - 1, (int) Math.floor(vb * 2f / TILE));
            long need = (long) Math.max(0, tc1 - tc0 + 1) * Math.max(0, tr1 - tr0 + 1) * ((TILE + 2) * (TILE + 2) * 4L) + hi.spriteBytes + 600000L;
            float cw = m.w / (float) m.cutGX, ch = m.h / (float) m.cutGY;
            for (int q = 0; q < hi.pages.length; q++) {
                if (hi.pages[q] == null) continue;
                float px0 = (q % m.cutGX) * cw, py0 = (q / m.cutGX) * ch;
                if (px0 < vr + 40f && px0 + cw > vl - 40f && py0 < vb + 40f && py0 + ch > vt - 40f) need += hi.pages[q].getByteCount();
            }
            sharp = need <= TEX_BUDGET && (sharpNow || !(pinching || panning || gliding));
        }
        sharpNow = sharp;
        dA = sharp ? hi : a; hk = sharp ? 2 : 1;

        // ---- the board rises into place
        float e = ease(enterT / 0.6f);
        float isc = 0.9f + 0.1f * back(enterT / 0.6f), rise = (1f - e) * 46f, ia = Math.min(1f, enterT / 0.32f);
        bobV += (-300f * bob - 15f * bobV) * dt; bob += bobV * dt;
        boolean still = Math.abs(bob) < 0.06f && Math.abs(bobV) < 0.8f;
        if (still) { bob = 0f; bobV = 0f; }
        boolean settled = enterT > 0.7f, flat = settled && still && comp != null && compFor == a && !zoomed;
        if (flat) { dstF.set(0f, 0f, getWidth(), getHeight()); cv.drawBitmap(comp, null, dstF, raw); }
        else cv.drawColor(BG);
        if (a.night) {                                                       // a few stars around the night board
            if (stars == null) makeStars(m);
            float sa = ease((enterT - 0.2f) / 0.8f) * ca;
            dotP.setStrokeWidth(1.5f); dotP.setColor(Skin.alpha(0xFFFFFFFF, 0.42f * sa)); cv.drawPoints(stars, dotP);
            dotP.setStrokeWidth(2.3f); dotP.setColor(Skin.alpha(0xFFFFFFFF, 0.70f * sa)); cv.drawPoints(starsBig, dotP);
            for (int q = 0; q + 2 < twinkle.length; q += 3) {
                float tw = 0.5f + 0.5f * (float) Math.sin(runT * 1.7f + twinkle[q + 2]);
                p.setStyle(Paint.Style.FILL); p.setColor(Skin.alpha(0xFFFFFFFF, (0.25f + 0.75f * tw) * sa));
                cv.drawCircle(twinkle[q], twinkle[q + 1], 1.2f + 0.9f * tw, p);
            }
        }
        float oy = by + bob;
        cv.save();
        if (settled) { cv.translate(bx, oy); cv.scale(zk, zk); }
        else { cv.translate(IX + m.w * inv / 2f, IY + m.h * inv / 2f + rise); cv.scale(inv * isc, inv * isc); cv.translate(-m.w / 2f, -m.h / 2f); }
        if (!flat) {
            if (sharp) {                                                     // twice the pixels, tile by tile, only those on screen
                int W2 = hi.base.getWidth(), H2 = hi.base.getHeight();
                for (int ty = tr0; ty <= tr1; ty++) for (int tx = tc0; tx <= tc1; tx++) {
                    Bitmap t = tiles[ty * tCols + tx];
                    if (t == null) continue;
                    int x0 = tx * TILE, y0 = ty * TILE, ax = x0 > 0 ? 1 : 0, ay = y0 > 0 ? 1 : 0, w = Math.min(W2, x0 + TILE) - x0, h = Math.min(H2, y0 + TILE) - y0;
                    srcR.set(ax, ay, ax + w, ay + h); dstF.set(x0 / 2f, y0 / 2f, (x0 + w) / 2f, (y0 + h) / 2f);
                    cv.drawBitmap(t, srcR, dstF, soft);
                }
            } else {
                Paint pc = settled && still && !zoomed ? raw : soft;
                pc.setAlpha(Math.round(255 * ia));
                cv.drawBitmap(pic != null && compFor == a ? pic : a.base, 0f, 0f, pc);
                pc.setAlpha(255);
            }
        }

        float over = ease((enterT - 0.45f) / 0.5f);                          // everything laid over the board follows it in
        // the line the chosen service runs along
        if (routeBmp != null && over > 0f && ca > 0.01f) {
            float ra = Math.min(1f, routeT / 0.35f) * over * ca * (0.50f + 0.12f * (float) Math.sin(runT * 2.4f));
            routeP.setColorFilter(lineFilter(lineCol)); routeP.setAlpha(Math.round(255 * ra));
            int[] tl = routeTiles;
            for (int q = 0; q + 3 < tl.length; q += 4) {
                srcR.set(tl[q], tl[q + 1], tl[q + 2], tl[q + 3]); dstI.set(routeX + tl[q], routeY + tl[q + 1], routeX + tl[q + 2], routeY + tl[q + 3]);
                cv.drawBitmap(routeBmp, srcR, dstI, routeP);
            }
        }
        // the stop: a ring opening on the ground
        if (sel != null && over > 0f) {
            float sx = m.stopX[row], sy = m.stopY[row];
            p.setStyle(Paint.Style.STROKE);
            for (int q = 0; q < 2; q++) {
                float ph = (runT * 0.55f + q * 0.5f) % 1f, rr = (5f + 22f * ph) / zs;
                p.setStrokeWidth(2.6f / zs); p.setColor(Skin.alpha(lineCol, (1f - ph) * 0.9f * over));
                dstF.set(sx - rr, sy - rr * 0.574f, sx + rr, sy + rr * 0.574f);
                cv.drawOval(dstF, p);
            }
            p.setStyle(Paint.Style.FILL);
        }

        // ---- everything that moves, far to near: road vehicles, people, the carriages of each train. Each is
        //      followed straight away by the cut-outs of whatever stands in front of it.
        nD = 0; int nT = 0; nMeter = 0;
        if (over > 0f) {
            for (int i = 0; i < town.cars.size() && nD < MAXD; i++) { Town.Car c = town.cars.get(i); dKind[nD] = 0; dRef[nD] = i; dG[nD] = Board.gd(c.a, c.c); nD++; }
            for (int i = 0; i < town.men.size() && nD < MAXD; i++) { Town.Man c = town.men.get(i); dKind[nD] = 1; dRef[nD] = i; dG[nD] = Board.gd(c.a, c.c); nD++; }
            for (int pass = 0; pass < Transit.TRAIN_ROWS; pass++) {
                Board.Track k = m.tracks[pass];
                if (k == null) continue;
                boolean west = pass == 0;                                    // citybound runs away from the camera
                for (int src = 0; src < 3; src++) {
                    ArrayList<Veh> list = src == 0 ? vehs : src == 1 ? passers : dbg;
                    if (src == 2) for (int i = 0; i < dbg.size(); i++) dbg.get(i).when = now + dbg.get(i).target;
                    for (int i = 0; i < list.size(); i++) {
                        Veh v = list.get(i);
                        if (v.row != pass) continue;
                        int fl = v.fleet; float pitch = m.fleetPitch[fl]; int[] kinds = m.fleetLayout[fl];
                        if (kinds.length == 0) continue;
                        int cars = v.cars > 0 ? v.cars : kinds.length;
                        float mid = (cars - 1) / 2f, half = cars * pitch / 2f + 4f;
                        float t = (float) ((v.when - now) / 1000.0), s;
                        if (fl == Board.VLINE) { if (t > 60f || t < -60f) continue; s = k.stop - t * V_SPEED; }       // straight through
                        else { if (t > 240f || t < -140f) continue; s = pos(k, TRAIN_K, t); }
                        if (s <= -half || s >= k.len + half) continue;
                        Board.Sheet sh = m.fleet[fl];
                        for (int n = 0; n < cars && nT < MAXT && nD < MAXD; n++) {
                            float sc = s + (mid - n) * pitch, al = edge(sc, k.len);
                            if (al <= 0.01f) continue;
                            at(k, sc);
                            int cell = kinds[(west ? n : cars - 1 - n) % kinds.length];
                            int q = nT * CR;
                            carRect[q] = atX - sh.ox; carRect[q + 1] = atY - sh.oy; carRect[q + 2] = cell; carRect[q + 3] = al; carRect[q + 4] = n == 0 && v == labVeh ? 1f : 0f;
                            carRect[q + 5] = fl; carRect[q + 6] = pass;
                            // its load meter rides toward the rear: the stop's own label stands over the middle of the platform
                            if (fl == Board.HCMT && n == Math.max(1, cars - 2) && v.level > 0 && nMeter < 16) { int mq = nMeter++ * 4; meter[mq] = atX; meter[mq + 1] = atY - sh.oy + 9f; meter[mq + 2] = v.level; meter[mq + 3] = al; }
                            dKind[nD] = 2; dRef[nD] = nT; dG[nD] = atG; nD++; nT++;
                        }
                        if (a.night) {
                            float sf = s + mid * pitch + 15f;
                            if (edge(sf, k.len) > 0.3f) { at(k, sf); headlight(cv, atX, atY - 3f, 13f); }
                        }
                    }
                }
            }
            for (int i = 0; i < nD; i++) {                                    // far to near
                int j = i;
                while (j > 0 && dG[order[j - 1]] < dG[i]) { order[j] = order[j - 1]; j--; }
                order[j] = i;
            }
            soft.setAlpha(255);
            for (int q = 0; q < nD; q++) {
                int o = order[q];
                if (dKind[o] == 0) drawCar(cv, a, m, town.cars.get(dRef[o]));
                else if (dKind[o] == 1) drawMan(cv, a, m, town.men.get(dRef[o]));
                else {
                    int k = dRef[o] * CR; int cell = (int) carRect[k + 2]; float l = carRect[k], t = carRect[k + 1];
                    int fl = (int) carRect[k + 5]; Board.Sheet sh = m.fleet[fl];
                    srcR.set(cell * sh.cw * hk, 0, (cell + 1) * sh.cw * hk, sh.ch * hk);
                    dstF.set(l, t, l + sh.cw, t + sh.ch);
                    soft.setAlpha(Math.round(255 * carRect[k + 3]));
                    cv.drawBitmap(fl == Board.HCMT ? dA.hcmt : dA.vloc, srcR, dstF, soft);
                    soft.setAlpha(255);
                    // then whatever stands in front of a train on that track, exactly: the near wall of its trough, the
                    // station's shell, the masts and wires (Board.frontY; the pixels are the board picture's own)
                    front(cv, m, dA, (int) carRect[k + 6], l, t, l + sh.cw, t + sh.ch, hk);
                    if (carRect[k + 4] > 0f) { labOn = true; labX = l + sh.ox; labY = t + 2f; }
                }
            }
            // the signals
            int nr = 0, na = 0, ng = 0;
            // Each lantern shows one aspect, in its own place: red at the top, amber in the middle, green at the bottom.
            // A pedestrian lantern has two (the red figure above the green one), and its red flashes while the
            // people already on the crossing finish.
            boolean flashOn = (android.os.SystemClock.uptimeMillis() % 1000L) < 560L;
            for (int i = 0; i < m.sigX.length && i * 2 + 1 < sigR.length; i++) {
                float dy = i < m.sigDy.length ? m.sigDy[i] : 0f;
                if (m.sigSeg[i] >= 0) {
                    int st = town.state(m.seg[m.sigSeg[i]].ph);
                    if (st == Town.GREEN) { sigG[ng++] = m.sigX[i]; sigG[ng++] = m.sigY[i] + dy; }
                    else if (st == Town.AMBER) { sigA[na++] = m.sigX[i]; sigA[na++] = m.sigY[i]; }
                    else { sigR[nr++] = m.sigX[i]; sigR[nr++] = m.sigY[i] - dy; }
                } else {
                    int st = m.sigCross[i] >= 0 && m.sigCross[i] < m.cross.length ? town.walkState(m.cross[m.sigCross[i]]) : Town.RED;
                    if (st == Town.GREEN) { sigG[ng++] = m.sigX[i]; sigG[ng++] = m.sigY[i] + dy; }
                    else if (st == Town.RED || flashOn) { sigR[nr++] = m.sigX[i]; sigR[nr++] = m.sigY[i] - dy; }
                }
            }
            if (a.night) {
                dotP.setStrokeWidth(9f / zs);
                dotP.setColor(Skin.alpha(0xFFFF4A3D, 0.26f * over)); cv.drawPoints(sigR, 0, nr, dotP);
                dotP.setColor(Skin.alpha(0xFFFFC233, 0.26f * over)); cv.drawPoints(sigA, 0, na, dotP);
                dotP.setColor(Skin.alpha(0xFF3BE07E, 0.26f * over)); cv.drawPoints(sigG, 0, ng, dotP);
            }
            dotP.setStrokeWidth(3.8f / zs);
            dotP.setColor(Skin.alpha(0xFFFF4A3D, over)); cv.drawPoints(sigR, 0, nr, dotP);
            dotP.setColor(Skin.alpha(0xFFFFC233, over)); cv.drawPoints(sigA, 0, na, dotP);
            dotP.setColor(Skin.alpha(0xFF3BE07E, over)); cv.drawPoints(sigG, 0, ng, dotP);
        }

        // ---- what is marked on the board: the walk (to the stop, or to the shop whose card is open) as one clean line,
        //      and a dot on each shop by whether it is open. Settled and at its ordinary size that is a single picture
        //      made once; while the line is running out from home, or the map is zoomed, it is drawn afresh.
        Board.Walk wk = Anon.on ? null : poi >= 0 && poiRoute != null ? poiRoute : m.walk[row];       // (the demo draws no walk: it would end at the door)
        boolean goNow = ansCol == GO && poi < 0;
        int walkCol = goNow ? GO : HOME;
        String want = (a.night ? "n" : "d") + row + '|' + poi + '|' + goNow + '|' + shopSig;
        if (!want.equals(markSig) && !markBusy) buildMarks(m, wk, walkCol, want);
        float reveal = Math.min(enterT - 0.55f, Math.min(selT - 0.05f, poiT - 0.05f)) / 0.7f;
        float pA = ease((enterT - 0.8f) / 0.5f);
        if (pA > 0f) {
            if (!zoomed && reveal >= 1f && marks != null && want.equals(markSig)) {
                routeP.setColorFilter(null); routeP.setAlpha(Math.round(255 * pA));
                int[] tl = markTiles;
                for (int q = 0; q + 3 < tl.length; q += 4) {
                    srcR.set(tl[q], tl[q + 1], tl[q + 2], tl[q + 3]); dstI.set(tl[q], tl[q + 1], tl[q + 2], tl[q + 3]);
                    cv.drawBitmap(marks, srcR, dstI, routeP);
                }
            } else {
                if (wk != null && reveal > 0f) strokeWalk(cv, walkLine(wk), ease(reveal), walkCol, 1f / (float) Math.pow(zoom, 0.75), pA, dotP);
                shopDots(cv, dotP, 1f / (float) Math.pow(zoom, 0.6), pA, poiOpen, nOpen, poiSoon, nSoon, poiShut, nShut, poiUnk, nUnk, poiOpenQ, nOpenQ, poiShutQ, nShutQ);
            }
        }

        // pin stems
        float pinA = ease((Math.min(enterT - 0.7f, selT - 0.1f)) / 0.35f);
        if (over > 0f) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2f / zoom); p.setStrokeCap(Paint.Cap.ROUND);       // (pins keep their size on screen)
            if (!Anon.on) { p.setColor(Skin.alpha(HOME, over)); cv.drawLine(m.homeX, m.homeY, m.homeX, m.homeY - 24f / zoom, p); }
            if (sel != null) { p.setColor(Skin.alpha(lineCol, pinA)); cv.drawLine(m.stopX[row], m.stopY[row], m.stopX[row], m.stopY[row] - 40f * pinA / zoom, p); }
            p.setStyle(Paint.Style.FILL);
            if (!Anon.on) { p.setColor(Skin.alpha(HOME, over)); cv.drawCircle(m.homeX, m.homeY, 3.4f / zoom, p); }
            if (sel != null) { p.setColor(Skin.alpha(lineCol, pinA)); cv.drawCircle(m.stopX[row], m.stopY[row], 3.6f / zoom, p); }
        }
        cv.restore();

        // ---- how full each train is (and each bus, if the feed ever says): a small meter riding above it
        for (int q = 0; q < nMeter; q++) {
            float ma = meter[q * 4 + 3] * over;
            if (ma <= 0.02f) continue;
            float mx = bx + meter[q * 4] * zk, my = oy + meter[q * 4 + 1] * zk, mw = 31f, mh = 15f, ml = mx - mw / 2f, mt = my - mh;
            p.setStyle(Paint.Style.FILL); p.setColor(Skin.alpha(0xFF121215, 0.92f * ma));
            cv.drawRoundRect(ml, mt, ml + mw, mt + mh, 7.5f, 7.5f, p);
            pips(cv, ml + 5.2f, mt + 3.2f, (int) meter[q * 4 + 2], ma, 3.8f, 8.6f, 1.8f);
        }

        // ---- labels on the board (layout px)
        if (over > 0f) {
            if (homeChip != null) drawChip(cv, homeChip, bx + m.homeX * zk, oy + m.homeY * zk - 24f * inv, over);
            if (sel != null && stopChip != null && stopChipRow == row) drawChip(cv, stopChip, bx + m.stopX[row] * zk, oy + m.stopY[row] * zk - 40f * inv, pinA);
        }
        if (labVeh != null && sel != null && labChip != null && over > 0f) {
            float t = (float) ((labVeh.when - now) / 1000.0);
            if (labOn) drawChip(cv, labChip, bx + labX * zk, oy + labY * zk, over);
            else if (t > 0f && t < 1500f && train) {                         // not on the board yet: wait for it where it will appear
                at(sel, 5f);
                float ex = bx + atX * zk, ey = oy + atY * zk, ph = (runT * 0.8f) % 1f;
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.6f); p.setColor(Skin.alpha(lineCol, (1f - ph) * over));
                cv.drawCircle(ex, ey, 3f + 9f * ph, p);
                p.setStyle(Paint.Style.FILL); p.setColor(Skin.alpha(lineCol, over)); cv.drawCircle(ex, ey, 3f, p);
                drawChip(cv, labChip, ex, ey - 9f, over);
            } else if (t > 0f && t < 1500f) {                                // a bus still off the board: the label waits at its stop
                drawChip(cv, labChip, bx + m.stopX[row] * zk, oy + m.stopY[row] * zk - 62f * inv, over * pinA);
            }
        }

        // ---- the corners
        float tA = ease((Math.min(enterT - 0.10f, selT + 0.04f)) / 0.32f), lA = ease((enterT - 0.18f) / 0.32f),
              bA = ease((Math.min(enterT - 0.26f, selT - 0.02f)) / 0.32f);
        tA *= ca; lA *= ca; bA *= ca;                                        // (only DONE stays when the map is zoomed)
        notice.draw(cv, ease((enterT - 0.06f) / 0.32f) * ca, 0f);
        title.draw(cv, tA, (1f - tA) * 14f);
        // the chosen row's marker slides between rows
        float target = LIST_Y0 + row * LIST_DY;
        hlV += (300f * (target - hlY) - 30f * hlV) * dt; hlY += hlV * dt;
        p.setStyle(Paint.Style.FILL); p.setColor(Skin.alpha(TRACK, lA));
        cv.drawRoundRect(LIST_L, hlY - 17f, X1 + 12f, hlY + 8f, 12.5f, 12.5f, p);
        if (downRow >= 0 && downRow != row) { p.setColor(Skin.alpha(TRACK, 0.5f * ca)); float dy = LIST_Y0 + downRow * LIST_DY; cv.drawRoundRect(LIST_L, dy - 17f, X1 + 12f, dy + 8f, 12.5f, 12.5f, p); }
        list.draw(cv, lA, (1f - lA) * 14f);
        table.draw(cv, bA, (1f - bA) * 14f);
        drawDigits(cv, dt, bA, (1f - bA) * 14f);
        corner.draw(cv, lA, 0f);

        // DONE
        doneV += (420f * ((doneDown ? 1f : 0f) - donePress) - 24f * doneV) * dt; donePress += doneV * dt;
        float dl = X1 - 104f, dtp = 574f, dbt = 612f, dcx = (dl + X1) / 2f, dcy = (dtp + dbt) / 2f;
        cv.save();
        float sc = 1f - 0.08f * donePress; cv.scale(sc, sc, dcx, dcy);
        float dA2 = ease((enterT - 0.18f) / 0.32f);
        p.setColor(Skin.alpha(INK, dA2)); cv.drawRoundRect(dl, dtp, X1, dbt, 19f, 19f, p);
        text(cv, "DONE", dcx, base(dcy, 14f), 14f, true, Skin.alpha(BG, dA2), Paint.Align.CENTER);
        cv.restore();
        if (zf > 0.01f) {                                                    // zoomed: the way back to the whole board
            float fl = dl - 128f, fr = dl - 12f, fa = zf * (fullDown ? 0.55f : 1f);
            p.setStyle(Paint.Style.FILL); p.setColor(Skin.alpha(BG, 0.94f * zf)); cv.drawRoundRect(fl, dtp, fr, dbt, 19f, 19f, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.6f); p.setColor(Skin.alpha(INK, fa)); cv.drawRoundRect(fl + 0.8f, dtp + 0.8f, fr - 0.8f, dbt - 0.8f, 18.2f, 18.2f, p);
            p.setStyle(Paint.Style.FILL);
            text(cv, "FULL MAP", (fl + fr) / 2f, base(dcy, 13f), 13f, true, Skin.alpha(INK, fa), Paint.Align.CENTER);
        }

        // ---- a shop's card, over everything
        if (poi >= 0) drawCard(cv, m, poi, oy, Math.min(1f, poiT / 0.5f), now);
        else if (poiWas >= 0 && poiOutT < 0.16f) drawCard(cv, m, poiWas, oy, -(1f - poiOutT / 0.16f), now);

        // touch ripples
        p.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < rip.length; i += 3) {
            if (rip[i + 2] > 0.6f) continue;
            rip[i + 2] += dt;
            float f = ease(rip[i + 2] / 0.6f);
            p.setStrokeWidth(2f * (1f - f) + 0.5f); p.setColor(Skin.alpha(INK, 0.5f * (1f - f)));
            cv.drawCircle(rip[i], rip[i + 1], 8f + 46f * f, p);
        }
        p.setStyle(Paint.Style.FILL);

        if (!open) lastNs = 0;
    }

    private PorterDuffColorFilter trainF, busF;
    private PorterDuffColorFilter lineFilter(int col) {
        if (col == LINE_TRAIN) { if (trainF == null) trainF = new PorterDuffColorFilter(0xFF74D2FF, PorterDuff.Mode.SRC_IN); return trainF; }
        if (busF == null) busF = new PorterDuffColorFilter(0xFFFFA23A, PorterDuff.Mode.SRC_IN);
        return busF;
    }

    private Bitmap marks; private int[] markTiles = new int[0]; private String markSig = ""; private boolean markBusy;
    private int shopSig = 0;                // changes when any shop's dot does

    /** A walk reduced to straight runs (a footpath is a handful of lines, not hundreds of points), each seen or hidden. */
    private static final class WalkLine {
        int n; float len;
        float[] xy, s0, s1; boolean[] vis;          // run i: (xy[4i], xy[4i+1]) -> (xy[4i+2], xy[4i+3]), from s0[i] to s1[i] along the walk (picture px)
        float[] seen, hid;                           // scratch for drawing
    }
    private Board.Walk lineFor; private WalkLine lineOf;
    private WalkLine walkLine(Board.Walk w) {
        if (w != lineFor || lineOf == null) { lineOf = makeLine(w); lineFor = w; }
        return lineOf;
    }

    private static WalkLine makeLine(Board.Walk w) {
        int n = w.s.length;
        boolean[] v = new boolean[Math.max(0, n - 1)];                      // each step of the walk: in view at both ends?
        for (int i = 0; i + 1 < n; i++) v[i] = w.vis[i] && w.vis[i + 1];
        // a short stretch takes the state of what is either side of it: a path that dips under one tree is not chopped into bits
        for (int pass = 0; pass < 2; pass++) {
            boolean fix = pass == 1;                                         // first close short hidden gaps, then drop short seen scraps
            int i = 0;
            while (i < v.length) {
                int j = i;
                while (j < v.length && v[j] == v[i]) j++;
                if (v[i] == fix && i > 0 && j < v.length && w.s[j] - w.s[i] < 24f) for (int q = i; q < j; q++) v[q] = !fix;
                i = j;
            }
        }
        boolean[] keep = new boolean[n];
        int i = 0;
        while (i < v.length) {                                               // straighten each stretch: drop the points that lie on the line between their neighbours
            int j = i;
            while (j < v.length && v[j] == v[i]) j++;
            keep[i] = keep[j] = true;
            simplify(w.x, w.y, i, j, keep);
            i = j;
        }
        int segs = 0;
        for (int q = 0; q < n; q++) if (keep[q]) segs++;
        WalkLine l = new WalkLine();
        l.xy = new float[4 * segs]; l.s0 = new float[segs]; l.s1 = new float[segs]; l.vis = new boolean[segs]; l.seen = new float[4 * segs]; l.hid = new float[4 * segs];
        int last = 0, k = 0;
        for (int q = 1; q < n; q++) {
            if (!keep[q]) continue;
            l.xy[4 * k] = w.x[last]; l.xy[4 * k + 1] = w.y[last]; l.xy[4 * k + 2] = w.x[q]; l.xy[4 * k + 3] = w.y[q];
            l.s0[k] = w.s[last]; l.s1[k] = w.s[q]; l.vis[k] = v[last];
            k++; last = q;
        }
        l.n = k; l.len = n > 0 ? w.s[n - 1] : 0f;
        return l;
    }

    /** Mark the points between a and b that a straight line would miss by more than half a pixel (Douglas-Peucker). */
    private static void simplify(float[] x, float[] y, int a, int b, boolean[] keep) {
        if (b - a < 2) return;
        float dx = x[b] - x[a], dy = y[b] - y[a], len = (float) Math.hypot(dx, dy), worst = 0.55f; int at = -1;
        for (int q = a + 1; q < b; q++) {
            float d = len < 1e-3f ? (float) Math.hypot(x[q] - x[a], y[q] - y[a]) : Math.abs((x[q] - x[a]) * dy - (y[q] - y[a]) * dx) / len;
            if (d > worst) { worst = d; at = q; }
        }
        if (at < 0) return;
        keep[at] = true;
        simplify(x, y, a, at, keep); simplify(x, y, at, b, keep);
    }

    /**
     * The way on foot, exactly along the footpaths, crossings and trail it uses: one solid line with a dark edge.
     * Where it passes behind a building or under trees it carries on thinner and fainter. `reveal` runs it out from
     * home (0..1); `k` scales its weight (the canvas may be zoomed); `alpha` fades all of it.
     */
    private static void strokeWalk(Canvas c, WalkLine l, float reveal, int col, float k, float alpha, Paint q) {
        float lim = l.len * Math.max(0f, Math.min(1f, reveal)); int ns = 0, nh = 0;
        for (int i = 0; i < l.n; i++) {
            if (l.s0[i] >= lim) break;
            float x0 = l.xy[4 * i], y0 = l.xy[4 * i + 1], x1 = l.xy[4 * i + 2], y1 = l.xy[4 * i + 3];
            if (l.s1[i] > lim) { float f = (lim - l.s0[i]) / Math.max(1e-3f, l.s1[i] - l.s0[i]); x1 = x0 + (x1 - x0) * f; y1 = y0 + (y1 - y0) * f; }
            if (l.vis[i]) { l.seen[ns++] = x0; l.seen[ns++] = y0; l.seen[ns++] = x1; l.seen[ns++] = y1; }
            else { l.hid[nh++] = x0; l.hid[nh++] = y0; l.hid[nh++] = x1; l.hid[nh++] = y1; }
        }
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeCap(Paint.Cap.BUTT);                                      // (see-through, so its pieces must not overlap at the joins)
        q.setStrokeWidth(2.4f * k); q.setColor(Skin.alpha(col, 0.5f * alpha)); c.drawLines(l.hid, 0, nh, q);
        q.setStrokeCap(Paint.Cap.ROUND);
        q.setStrokeWidth(6.6f * k); q.setColor(Skin.alpha(0xFF14141A, 0.92f * alpha)); c.drawLines(l.seen, 0, ns, q);
        q.setStrokeWidth(3.8f * k); q.setColor(Skin.alpha(col, alpha)); c.drawLines(l.seen, 0, ns, q);
    }

    /**
     * A dot on each shop: green open, amber closing within half an hour, red closed; small where it is less sure (small
     * green or red: hours that could not be confirmed; small grey: nobody has listed any).
     */
    private static void shopDots(Canvas c, Paint q, float k, float alpha, float[] po, int no, float[] ps, int ns, float[] pc, int nc, float[] pu, int nu, float[] poq, int noq, float[] pcq, int ncq) {
        q.setStyle(Paint.Style.STROKE); q.setStrokeCap(Paint.Cap.ROUND);
        q.setStrokeWidth(6.4f * k); q.setColor(Skin.alpha(0xFF14141A, 0.9f * alpha));
        c.drawPoints(po, 0, no, q); c.drawPoints(ps, 0, ns, q); c.drawPoints(pc, 0, nc, q);
        q.setStrokeWidth(5.4f * k); q.setColor(Skin.alpha(0xFF14141A, 0.75f * alpha)); c.drawPoints(pu, 0, nu, q); c.drawPoints(poq, 0, noq, q); c.drawPoints(pcq, 0, ncq, q);
        q.setStrokeWidth(3.8f * k);
        q.setColor(Skin.alpha(GO, alpha)); c.drawPoints(po, 0, no, q);
        q.setColor(Skin.alpha(AMBER, alpha)); c.drawPoints(ps, 0, ns, q);
        q.setColor(Skin.alpha(0xFFD0563F, alpha)); c.drawPoints(pc, 0, nc, q);
        q.setStrokeWidth(2.6f * k);                                          // small: not known, or not known for sure
        q.setColor(Skin.alpha(0xFFB9B9C4, alpha)); c.drawPoints(pu, 0, nu, q);
        q.setColor(Skin.alpha(GO, alpha)); c.drawPoints(poq, 0, noq, q);
        q.setColor(Skin.alpha(0xFFD0563F, alpha)); c.drawPoints(pcq, 0, ncq, q);
    }

    /** The walk and the shop dots as one picture, for the settled board at its ordinary size. Made off the UI thread whenever either changes. */
    private void buildMarks(final Board m, final Board.Walk w, final int col, final String sig) {
        markBusy = true;
        final float[] po = poiOpen.clone(), ps = poiSoon.clone(), pc = poiShut.clone(), pu = poiUnk.clone(), poq = poiOpenQ.clone(), pcq = poiShutQ.clone();
        final int no = nOpen, ns = nSoon, nc = nShut, nu = nUnk, noq = nOpenQ, ncq = nShutQ;
        Thread th = new Thread(new Runnable() {
            public void run() {
                try {
                    final Bitmap bm = Bitmap.createBitmap(m.w, m.h, Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(bm);
                    Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
                    if (w != null) strokeWalk(c, makeLine(w), 1f, col, 1f, 1f, q);
                    shopDots(c, q, 1f, 1f, po, no, ps, ns, pc, nc, pu, nu, poq, noq, pcq, ncq);
                    final int[] tl = tiles(bm);
                    post(new Runnable() { public void run() { marks = bm; markTiles = tl; markSig = sig; markBusy = false; } });
                } catch (Throwable e) { Log.w("FRAME", "marks failed: " + e); markBusy = false; }
            }
        }, "StationMarks");
        th.setPriority(Thread.MIN_PRIORITY);
        th.start();
    }

    // ------------------------------------------------------------------ the shops

    private Board.Walk poiRoute;

    /** Sort the shops into open / closing within half an hour / closed / hours unknown, once a minute (those whose hours could not be confirmed apart). */
    private void sortShops(Board m, long now) {
        cal.setTimeInMillis(now);
        int wm = Board.weekMinute(cal);
        if (wm == poiMin) return;
        poiMin = wm;
        int n = m.pois.length;
        if (poiOpen.length != n * 2) { poiOpen = new float[n * 2]; poiSoon = new float[n * 2]; poiShut = new float[n * 2]; poiUnk = new float[n * 2]; poiOpenQ = new float[n * 2]; poiShutQ = new float[n * 2]; }
        nOpen = nSoon = nShut = nUnk = nOpenQ = nShutQ = 0;
        int sig = 17;
        for (Board.Poi q : m.pois) {
            int st = Board.openFor(q, wm);
            sig = sig * 31 + (st == 0 ? 0 : st > 30 ? 1 : st > 0 ? 2 : 3);
            if (st == 0) { poiUnk[nUnk++] = q.x; poiUnk[nUnk++] = q.y; }
            else if ("unconfirmed".equals(q.conf)) {
                if (st > 0) { poiOpenQ[nOpenQ++] = q.x; poiOpenQ[nOpenQ++] = q.y; } else { poiShutQ[nShutQ++] = q.x; poiShutQ[nShutQ++] = q.y; }
            }
            else if (st > 30) { poiOpen[nOpen++] = q.x; poiOpen[nOpen++] = q.y; }
            else if (st > 0) { poiSoon[nSoon++] = q.x; poiSoon[nSoon++] = q.y; }
            else { poiShut[nShut++] = q.x; poiShut[nShut++] = q.y; }
        }
        shopSig = sig;
    }

    private void openCard(int i) {
        Board m = board;
        if (m == null || i < 0 || i >= m.pois.length) return;
        poi = i; poiT = 0f; poiRoute = null; poiWalkM = 0;
        Board.Poi q = m.pois[i];
        int[] r = Anon.on ? null : m.route(m.homeNode, q.node);
        if (r != null && r.length > 1) {                                     // the walk there from home, along the footpaths
            ArrayList<float[]> pts = new ArrayList<float[]>();
            for (int k = 0; k < r.length; k++) {
                float a1 = m.pa[r[k]], c1 = m.pc[r[k]], z1 = m.pz[r[k]];
                if (k > 0) {
                    float a0 = m.pa[r[k - 1]], c0 = m.pc[r[k - 1]], z0 = m.pz[r[k - 1]]; int steps = Math.max(1, (int) Math.ceil(Math.hypot(a1 - a0, c1 - c0) / 1.5));
                    for (int s = 1; s < steps; s++) { float f = s / (float) steps; pts.add(new float[]{a0 + (a1 - a0) * f, c0 + (c1 - c0) * f, z0 + (z1 - z0) * f}); }
                }
                pts.add(new float[]{a1, c1, z1});
            }
            Board.Walk w = new Board.Walk(); int n = pts.size();
            w.x = new float[n]; w.y = new float[n]; w.s = new float[n]; w.vis = new boolean[n];
            for (int k = 0; k < n; k++) {
                float[] t = pts.get(k);
                w.x[k] = m.px(t[0], t[1]); w.y[k] = m.py(t[0], t[1], t[2] + 0.25f); w.vis[k] = true;
                if (k > 0) w.s[k] = w.s[k - 1] + (float) Math.hypot(t[0] - pts.get(k - 1)[0], t[1] - pts.get(k - 1)[1]);
            }
            w.m = w.s[n - 1]; poiRoute = w; poiWalkM = Math.round(w.m);
        }
    }
    private void closeCard() { if (poi >= 0) { poiWas = poi; poi = -1; poiOutT = 0f; selT = Math.min(selT, 0.5f); } }

    private static String hm(int min) {
        min = ((min % 1440) + 1440) % 1440;
        int h = min / 60, mm = min % 60, h12 = h % 12 == 0 ? 12 : h % 12;
        return h12 + (mm == 0 ? "" : ":" + (mm < 10 ? "0" : "") + mm) + (h < 12 ? "AM" : "PM");
    }
    private static String spans(int[][] day) {
        if (day.length == 0) return "CLOSED";
        StringBuilder sb = new StringBuilder();
        for (int[] sp : day) { if (sb.length() > 0) sb.append(", "); sb.append(hm(sp[0])).append("–").append(hm(sp[1])); }
        return sb.toString();
    }
    private static final String[] DAY = {"MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"};

    /** The card that opens out of a shop: what it is, whether it is open, its week, and the walk there. k: 0..1 opening, negative closing. */
    private void drawCard(Canvas cv, Board m, int i, float oy, float k, long now) {
        Board.Poi q = m.pois[i];
        cal.setTimeInMillis(now);
        int wm = Board.weekMinute(cal), today = wm / 1440, st = Board.openFor(q, wm);
        boolean hours = q.hours != null, contact = !Anon.on && (q.phone.length() > 0 || q.web.length() > 0);
        float W = 268f, H = 100f + (hours ? 7 * 15f + 26f : q.note.length() > 0 ? 16f : 0f) + (poiWalkM > 0 ? 18f : 0f) + (contact ? 16f : 0f) + 8f;
        float px = bx + q.x * inv * zoom, py = oy + q.y * inv * zoom;
        if (px < -20f || px > getWidth() + 20f || py < -20f || py > getHeight() + 20f) return;       // its shop has been dragged off the screen
        boolean right = px - 26f - W < 12f;                                  // to the left of its pin when there is room: the walk comes in from the right
        float l = right ? px + 26f : px - 26f - W, t = Math.max(40f, Math.min(getHeight() - H - 12f, py - H * 0.62f));
        float out = k < 0f ? -k : 1f, kk = k < 0f ? 1f : k;                   // closing: everything fades together
        float kw = ease(kk / 0.45f), kh = ease((kk - 0.3f) / 0.5f), ka = ease((kk - 0.62f) / 0.38f) * out;
        // the pin on the roof and the arm out to the card
        p.setStyle(Paint.Style.FILL); p.setColor(Skin.alpha(0xFF14141A, out)); cv.drawCircle(px, py, 6.2f, p);
        p.setColor(Skin.alpha(INK, out)); cv.drawCircle(px, py, 3.8f, p);
        float ax = right ? l : l + W, ay = Math.max(t + 20f, Math.min(t + H - 20f, py));
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.6f); p.setColor(Skin.alpha(INK, 0.9f * out));
        cv.drawLine(px, py, px + (ax - px) * kw, py + (ay - py) * kw, p);
        p.setStyle(Paint.Style.FILL);
        if (kw <= 0.02f) return;
        // the card opens sideways from the arm, then downward
        float cw = W * kw, ch = 34f + (H - 34f) * kh, cl = right ? l : l + W - cw, ct = ay - (ay - t) * kh - (1f - kh) * 17f;
        ct = Math.max(t, Math.min(ct, ay - 17f)); float cb = Math.min(t + H, ct + ch);
        p.setColor(Skin.alpha(0xFF1B1B21, out)); cv.drawRoundRect(cl, ct, cl + cw, cb, 13f, 13f, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1f); p.setColor(Skin.alpha(0xFFFFFFFF, 0.16f * out)); cv.drawRoundRect(cl, ct, cl + cw, cb, 13f, 13f, p);
        p.setStyle(Paint.Style.FILL);
        if (ka <= 0.01f) return;
        cv.save();
        cv.clipRect(cl, ct, cl + cw, cb);
        float x0 = l + 16f, x1 = l + W - 16f, y = t;
        int ink = Skin.alpha(INK, ka), sub = Skin.alpha(SUB, ka);
        text(cv, clip((Anon.on ? q.kind : q.name).toUpperCase(Locale.US), W - 32f, 15f, true), x0, y + 27f, 15f, true, ink, Paint.Align.LEFT);       // (the demo: only the kind of shop)
        String kind = Anon.on ? "" : q.kind.toUpperCase(Locale.US) + (q.addr.length() > 0 ? " · " + q.addr.toUpperCase(Locale.US).replace(" ROAD", " RD").replace(" STREET", " ST").replace(" PARADE", " PDE") : "");
        text(cv, clip(kind, W - 32f, 10.5f, false), x0, y + 44f, 10.5f, false, sub, Paint.Align.LEFT);
        // open or closed, and until when
        String word, when; int wc;
        if (st == 0) { word = q.note.length() > 0 ? q.note : "HOURS NOT LISTED"; when = ""; wc = SUB; }
        else if (st == Integer.MIN_VALUE) { word = "CLOSED"; when = "NOTHING LISTED THIS WEEK"; wc = HOT; }
        else if (st > 0) {
            word = "OPEN"; wc = st <= 30 ? AMBER : GO;
            when = st <= 60 ? "CLOSES IN " + st + " MIN" : "UNTIL " + hm(wm + st);
        } else {
            word = "CLOSED"; wc = HOT;
            int at = wm - st, day = (at / 1440) % 7;
            when = -st <= 60 ? "OPENS IN " + (-st) + " MIN" : "OPENS " + (day == today && -st < 1440 ? "" : DAY[day] + " ") + hm(at);
        }
        boolean small = st == 0;
        if (!small && "unconfirmed".equals(q.conf)) word += "?";              // hours nobody could confirm: say so in the headline too
        text(cv, word, x0, y + 76f, small ? 13f : 22f, true, Skin.alpha(wc, ka), Paint.Align.LEFT);
        if (when.length() > 0) text(cv, when, x1, y + 75f, 11.5f, true, Skin.alpha(st > 0 && st <= 30 ? AMBER : INK, ka), Paint.Align.RIGHT);
        y += 92f;
        if (hours) {
            p.setColor(Skin.alpha(0xFFFFFFFF, 0.10f * ka)); cv.drawRect(x0, y, x1, y + 1f, p);
            y += 18f;
            for (int d = 0; d < 7; d++) {
                boolean td = d == today;
                text(cv, DAY[d], x0, y + d * 15f, 10.5f, td, td ? ink : sub, Paint.Align.LEFT);
                text(cv, clip(spans(q.hours[d]), W - 84f, 10.5f, td), x1, y + d * 15f, 10.5f, td, td ? ink : sub, Paint.Align.RIGHT);
            }
            y += 7 * 15f - 2f;
            String src = "map".equals(q.conf) ? "HOURS FROM OPENSTREETMAP" : "listed".equals(q.conf) ? "HOURS AS LISTED ONLINE" : "UNCONFIRMED · MAY BE OUT OF DATE";
            text(cv, src, x0, y + 8f, 9f, false, Skin.alpha("unconfirmed".equals(q.conf) ? AMBER : SUB, ka * 0.9f), Paint.Align.LEFT);
            y += 10f;
        } else if (q.note.length() > 0 && st != 0) { text(cv, q.note, x0, y + 10f, 10.5f, false, sub, Paint.Align.LEFT); y += 16f; }
        if (poiWalkM > 0) {
            int mins = Math.max(1, Math.round(poiWalkM / 80f) + 1);
            text(cv, mins + " MIN WALK FROM HOME · " + poiWalkM + " M", x0, y + 16f, 10.5f, true, Skin.alpha(HOME, ka), Paint.Align.LEFT);
            y += 18f;
        }
        if (contact) text(cv, clip((q.phone.length() > 0 ? q.phone : "") + (q.phone.length() > 0 && q.web.length() > 0 ? " · " : "") + q.web.toUpperCase(Locale.US), W - 32f, 10f, false), x0, y + 14f, 10f, false, sub, Paint.Align.LEFT);
        cv.restore();
    }

    // ------------------------------------------------------------------ touch

    private int listRow(float x, float y) {
        if (x < LIST_L - 8f || zoom > 1.1f) return -1;                       // (the list is not there while the map is zoomed)
        int r = (int) Math.floor((y - (LIST_Y0 - 18f)) / LIST_DY);
        return r >= 0 && r < Transit.ROWS && y >= LIST_Y0 - 18f ? r : -1;
    }

    private float hitD;
    /** A tap on a stop or the platform picks the service that leaves from it. */
    private int mapRow(float x, float y) {
        Board m = board;
        hitD = 1e9f;
        if (m == null) return -1;
        int best = -1; float bd = 34f;
        for (int r = 0; r < Transit.ROWS; r++) {
            if (m.tracks[r] == null) continue;
            float d = (float) Math.hypot(x - (bx + m.stopX[r] * inv * zoom), y - (by + m.stopY[r] * inv * zoom));
            if (r == row) d += 12f;                                         // tapping again moves on to the other service at the same stop
            if (d < bd) { bd = d; best = r; }
        }
        if (best >= 0) hitD = bd;
        return best;
    }
    /** The shop whose dot is under a finger, or -1. */
    private int shopAt(float x, float y) {
        Board m = board;
        if (m == null) return -1;
        int best = -1; float bd = 22f;
        for (int i = 0; i < m.pois.length; i++) {
            float d = (float) Math.hypot(x - (bx + m.pois[i].x * inv * zoom), y - (by + m.pois[i].y * inv * zoom));
            if (i == poi) d += 9f;                                          // tapping again moves on to its neighbour
            if (d < bd) { bd = d; best = i; }
        }
        if (best >= 0 && bd > hitD + 4f) return -1;
        return best;
    }

    private boolean onBoard(float x, float y) {
        Board m = board;
        if (m == null) return false;
        boolean pos = false, neg = false;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            float zk = inv * zoom, ax = bx + m.hullX[i] * zk, ay = by + m.hullY[i] * zk, ex = bx + m.hullX[j] * zk, ey = by + m.hullY[j] * zk;
            float c = (ex - ax) * (y - ay) - (ey - ay) * (x - ax);
            if (c > 0) pos = true; else neg = true;
        }
        return !(pos && neg);
    }

    // ---- zooming and dragging the map

    /** Keep the board's picture over the middle of the screen: its edges may not come in past where they sit when it is not zoomed. */
    private float panX(float x, float z) {
        Board m = board; if (m == null) return IX;
        float bw = m.w * inv * z, lo = getWidth() - (getWidth() - IX - m.w * inv) - bw, hi = IX;
        return lo > hi ? (lo + hi) / 2f : Math.max(lo, Math.min(hi, x));
    }
    private float panY(float y, float z) {
        Board m = board; if (m == null) return IY;
        float bh = m.h * inv * z, lo = getHeight() - (getHeight() - IY - m.h * inv) - bh, hi = IY;
        return lo > hi ? (lo + hi) / 2f : Math.max(lo, Math.min(hi, y));
    }
    /** Glide to a zoom with the board point under (x, y) staying under it; z = 1 is the whole board, home. */
    private void glideTo(float z, float x, float y) {
        z = Math.max(1f, Math.min(ZMAX, z));
        float k0 = inv * zoom, px = (x - bx) / k0, py = (y - by) / k0;
        zoomT = z; bxT = z <= 1f ? IX : panX(x - px * inv * z, z); byT = z <= 1f ? IY : panY(y - py * inv * z, z);
        gliding = true; Pace.next(this);
    }
    private static float spread(MotionEvent ev) { return (float) Math.hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1)); }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        float x = ev.getX(), y = ev.getY();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = x; downY = lastY = y; downRow = -1; swiping = false; pinching = false; panning = false; fullDown = false;
                if (x > X1 - 124f && y > 556f) { doneDown = true; return true; }
                if (zoom > 1.1f && x > X1 - 104f - 140f && x < X1 - 104f - 4f && y > 556f) { fullDown = true; return true; }
                gliding = false;                                            // a finger on the map takes it over
                downRow = listRow(x, y);
                swiping = downRow < 0 && y < 110f && zoom <= 1.001f;        // a downward drag from the top closes the view
                for (int i = 0; i < rip.length; i += 3) if (rip[i + 2] > 0.6f) { rip[i] = x; rip[i + 1] = y; rip[i + 2] = 0f; break; }
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (ev.getPointerCount() == 2 && !doneDown && !fullDown && board != null) {      // a second finger: pinch
                    pinching = true; panning = false; swiping = false; downRow = -1; gliding = false;
                    pinchD0 = Math.max(24f, spread(ev)); pinchZ0 = zoom;
                    float fx = (ev.getX(0) + ev.getX(1)) / 2f, fy = (ev.getY(0) + ev.getY(1)) / 2f, k0 = inv * zoom;
                    pinchPX = (fx - bx) / k0; pinchPY = (fy - by) / k0;       // the board point between the fingers: it stays between them
                    Board m = board; if (m != null && m.hi >= 2) preloadHi(getContext(), night);      // start fetching the sharp pictures
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pinching) {
                    if (ev.getPointerCount() >= 2) {
                        float fx = (ev.getX(0) + ev.getX(1)) / 2f, fy = (ev.getY(0) + ev.getY(1)) / 2f;
                        zoom = Math.max(1f, Math.min(ZMAX, pinchZ0 * spread(ev) / pinchD0));
                        bx = panX(fx - pinchPX * inv * zoom, zoom); by = panY(fy - pinchPY * inv * zoom, zoom);
                        zoomT = zoom; bxT = bx; byT = by;
                    }
                    return true;
                }
                if (doneDown || fullDown) return true;
                if (zoom > 1.001f && downRow < 0) {                         // zoomed: one finger drags the map
                    if (!panning && Math.hypot(x - downX, y - downY) > 10f) { panning = true; lastX = x; lastY = y; }
                    if (panning) { bx = panX(bx + x - lastX, zoom); by = panY(by + y - lastY, zoom); bxT = bx; byT = by; lastX = x; lastY = y; }
                } else if (swiping && y - downY > 70f && Math.abs(x - downX) < 90f) { swiping = false; host.stationDone(); }
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                if (pinching && ev.getPointerCount() <= 2) {                // one finger left: it goes on dragging
                    int keep = ev.getActionIndex() == 0 ? 1 : 0;
                    pinching = false; panning = true; lastX = ev.getX(keep); lastY = ev.getY(keep);
                    if (zoom < 1.08f) glideTo(1f, lastX, lastY);            // let go barely enlarged: back to the whole board
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (doneDown) { doneDown = false; if (x > X1 - 136f && y > 540f) host.stationDone(); return true; }
                if (fullDown) { fullDown = false; if (y > 540f) glideTo(1f, getWidth() / 2f, getHeight() / 2f); return true; }
                if (pinching || panning) {
                    pinching = false; panning = false; downRow = -1;
                    if (zoom < 1.08f && zoom > 1f) glideTo(1f, x, y);
                    return true;
                }
                if (Math.hypot(x - downX, y - downY) < 24f) {
                    if (downRow >= 0 && listRow(x, y) == downRow) { closeCard(); select(downRow); }
                    else if (downRow < 0) {
                        int r = mapRow(x, y), shop = shopAt(x, y);
                        boolean had = poi >= 0;
                        if (shop >= 0) { if (shop == poi) closeCard(); else { if (poi >= 0) poiWas = -1; openCard(shop); } }
                        else {
                            closeCard();
                            if (r >= 0 && !had) select(r);
                        }
                        if (onBoard(x, y)) bobV += r >= 0 || shop >= 0 ? 45f : 80f;      // the board gives a little under a finger
                        long up = SystemClock.uptimeMillis();
                        if (shop < 0 && r < 0 && !had) {                    // a tap on nothing in particular: twice quickly zooms in there, or back out
                            if (up - tapAt < 330 && Math.hypot(x - tapX, y - tapY) < 40f) {
                                tapAt = 0;
                                Board m = board; if (m != null && m.hi >= 2) preloadHi(getContext(), night);
                                if (zoomT < 1.6f) glideTo(2f, x, y); else glideTo(1f, x, y);
                            } else { tapAt = up; tapX = x; tapY = y; }
                        } else tapAt = 0;
                    }
                }
                downRow = -1;
                return true;
            case MotionEvent.ACTION_CANCEL:
                doneDown = false; fullDown = false; downRow = -1; pinching = false; panning = false;
                if (zoom < 1.08f && zoom > 1f) glideTo(1f, getWidth() / 2f, getHeight() / 2f);
                return true;
        }
        return true;
    }
}
