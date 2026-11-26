package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * The control deck: a dark instrument panel under the weather poster, in the same flat/monospace
 * language. LIGHTS (room faders: tap = toggle, drag = dim, colour dot = colour sheet, plus ALL OFF)
 * | TRAINS + BUSES (minutes until you need to leave the house) | PEOPLE and HOUSE.
 *
 * All text is positioned from font metrics ({@link #base} centres capitals on a line; anything
 * inside a shape is centre-aligned on it). Everything that changes is animated: fader fills ease
 * to their level, a grabbed fader swells and raises a value bubble, keys squish, touches ripple,
 * and the rows cascade in on wake.
 */
public class DeckView extends View {

    public interface Listener {
        void lightPower(int i, boolean on);
        void houseLights();
        void lightLevel(int i, int pct);
        void lightColor(int i);
        void transitInfo(int row);
        void personInfo(int i);
        void allOff();
        void leaving();
        void airInfo();
        void insideInfo();
    }

    private static final int HOT = 0xFFFF4F3D;          // something needs attention (door open)
    private static final int GO = 0xFF35D07F;           // leave now
    private static final FrameConfig C = FrameConfig.get();
    private static final int LINE_TRAIN = C.trainColour; // Line A / Line B (Metro Tunnel) line colour (frame_config.json)
    private static final int LINE_BUS = C.busColour;     // metropolitan bus colour
    private static final boolean DOOR = C.door.length() > 0, AIR = C.air.length() > 0;      // rows left out when not configured
    private static final String DOOR_LABEL = C.doorLabel;
    private static final int BG = Skin.PANEL, INK = Skin.PANEL_INK, SUB = Skin.PANEL_SUB, TRACK = Skin.PANEL_TRACK;

    private final Listener listener;
    private String[] lname = {};
    private boolean[] lon = {}, lavail = {};
    private float[] llevel = {};
    private int[] lcolor = {};
    private String[] pname = {};
    private boolean[] phome = {};
    private String inside = "--", balcony = "--", air = "--";
    private boolean balconyOpen = false, airOn = false;
    private Transit.Dep[][] dep = new Transit.Dep[0][];
    private int accent = 0xFFF2567C;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Typeface monoR, monoB;
    private final Paint ballPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.RectF ballDst = new android.graphics.RectF();
    private android.graphics.Bitmap ball;                                    // the poster's sun, small: each lit room's colour dot
    private final int[] ballCol = new int[MAXL];
    private final android.graphics.ColorFilter[] ballTint = new android.graphics.ColorFilter[MAXL];

    // interaction
    private int target = -1;            // 0..n-1 light row, 50+i colour dot, 100 all off, 101 air con, 200+row departures, 300+i person
    private boolean dragging = false, longFired = false;
    private float downX;
    private long lastSend = 0;

    // animation state
    private static final int MAXL = 8, NR = 4;
    private final float[] shown = new float[MAXL], grab = new float[MAXL], grabV = new float[MAXL];
    // The deck shows what you just asked for straight away and ignores Home Assistant's (staggered)
    // confirmations for that room until they have had time to arrive — so rooms move together.
    private final long[] hold = new long[MAXL];
    private final float[] lastLevel = new float[MAXL];
    private static final long HOLD_MS = 3500;
    private float keyPress = 0f, keyV = 0f, airPress = 0f, airV = 0f, enterT = 9f, am = 1f;
    private boolean keyDown = false, airDown = false, leaveDown = false;
    private float leavePress = 0f, leaveV = 0f;
    private long warnUntil = 0;                       // LEAVING pressed with the balcony door open
    private boolean haOnline = true, trainLive = true, busLive = true, dry = false;
    private int alertCount = 0, markRow = -1;
    private long markWhen = 0;
    private final float[] rx = new float[NR], ry = new float[NR], rt = new float[NR];
    private int rNext = 0;
    private long last = 0;

    // Layout grid (logical px; the activity scales the whole view to the panel).
    private static final float X0 = 44f;                 // outer margin, both sides
    private static final float TITLE_Y = 46f;            // section title baseline
    private static final float ROW_Y0 = 78f, ROW_H = 46f, BAR_H = 22f;
    private static final float KEY_H = 38f, KEY_W = 132f;
    private static final float T_SMALL = 12f, T_BODY = 14f, T_ROW = 15f, T_TRAIN = 17f, T_BUS = 13f;
    private static final float AIR_Y = 262f;

    public DeckView(Context c, Listener l) {
        super(c);
        listener = l;
        monoR = Fonts.regular(c);
        monoB = Fonts.bold(c);
        tx.setLetterSpacing(0.04f);
        tx.setHinting(Paint.HINTING_OFF);
        for (int i = 0; i < NR; i++) rt[i] = 9f;
        try {
            java.io.InputStream is = c.getAssets().open("ic_sun.png");
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeStream(is); is.close();
            int m = Math.round(22f * 1.06f * Sys.ss);                       // sprite half-width = 1.06 x the ball's radius
            ball = Sys.scaled(b, m, m);
        } catch (Exception e) { ball = null; }
    }

    public void setAccent(int a) { if (a != accent) { accent = a; invalidate(); } }

    public void setLights(String[] names, boolean[] on, float[] level, boolean[] avail, int[] color) {
        if (dragging) return;
        long now = android.os.SystemClock.uptimeMillis();
        for (int i = 0; i < on.length && i < MAXL; i++) {
            if (now < hold[i] && i < lon.length) { on[i] = lon[i]; level[i] = llevel[i]; }
            else if (on[i] && level[i] > 0f) lastLevel[i] = level[i];
        }
        boolean same = java.util.Arrays.equals(names, lname) && java.util.Arrays.equals(on, lon) && java.util.Arrays.equals(avail, lavail)
                && java.util.Arrays.equals(color, lcolor) && level.length == llevel.length;
        for (int i = 0; same && i < level.length; i++) same = Math.abs(level[i] - llevel[i]) < 0.002f;
        lname = names; lon = on; llevel = level; lavail = avail; lcolor = color;
        if (!same) invalidate();
    }

    public void setPeople(String[] names, boolean[] home) {
        boolean same = java.util.Arrays.equals(names, pname) && java.util.Arrays.equals(home, phome);
        pname = names; phome = home;
        if (!same) invalidate();
    }

    public void setHouse(String inside, String balcony, boolean balconyOpen, String air, boolean airOn) {
        boolean same = inside.equals(this.inside) && balcony.equals(this.balcony) && balconyOpen == this.balconyOpen && air.equals(this.air) && airOn == this.airOn;
        this.inside = inside; this.balcony = balcony; this.balconyOpen = balconyOpen; this.air = air; this.airOn = airOn;
        if (!same) invalidate();
    }

    /** The departures board. Called every few seconds; the deck redraws only when a number on it would change. */
    public void setTransit(Transit.Dep[][] board) {
        dep = board;
        StringBuilder sb = new StringBuilder(96);
        long now = System.currentTimeMillis();
        for (int i = 0; i < Transit.ROWS && i < board.length; i++) {
            Transit.Dep[] t = board[i];
            int n = 0;
            for (int k = 0; t != null && k < t.length && n < 3; k++) {
                long ms = t[k].when - now - Transit.WALK_S[i] * 1000L;
                if (ms < 0 || t[k].cancelled) continue;
                sb.append(ms / 60000).append(t[k].live ? 'L' : 't').append(t[k].when % 100000).append(',');
                n++;
            }
            sb.append('|');
        }
        String sig = sb.toString();
        if (!sig.equals(depSig)) { depSig = sig; invalidate(); }
    }
    private String depSig = "";

    /** Data health: is Home Assistant connected, are the live transit feeds fresh, how many line alerts are active. */
    public void setStatus(boolean ha, boolean train, boolean bus, int alerts, boolean rehearsal) {
        if (ha != haOnline || train != trainLive || bus != busLive || alerts != alertCount || rehearsal != dry) {
            haOnline = ha; trainLive = train; busLive = bus; alertCount = alerts; dry = rehearsal; invalidate();
        }
    }

    /** Underline one departure on the board: the one that gets you to your next calendar event. */
    public void setMark(int row, long when) { if (row != markRow || when != markWhen) { markRow = row; markWhen = when; invalidate(); } }

    private static float transitY(int i) {
        return i < Transit.TRAIN_ROWS ? 76f + i * 34f : 181f + (i - Transit.TRAIN_ROWS) * 29f;
    }
    private static float personY(int i) { return 71f + i * 26f; }

    /** Wake choreography: rows cascade in and the fader fills grow from empty. */
    public void enter() {
        enterT = 0f; last = 0;
        for (int i = 0; i < MAXL; i++) shown[i] = 0f;
        invalidate();
    }

    private float barL() { return 184f; }
    private float barR() { return getWidth() * 0.395f; }
    private float dotX() { return barR() + 76f; }
    private float colD() { return getWidth() * 0.500f; }
    private float colH() { return getWidth() * 0.830f; }
    private float rowC(int i) { return ROW_Y0 + i * ROW_H + BAR_H / 2f; }
    private float keyTop() { return ROW_Y0 + lname.length * ROW_H + 4f; }

    /** Baseline that vertically centres capitals/digits of the given size on the line cy. */
    private static float base(float cy, float size) { return cy + size * Fonts.CAP / 2f; }

    /** Colour with the current cascade alpha applied. */
    private int c(int color) { return am >= 1f ? color : Skin.alpha(color, am); }

    private void draw(Canvas cv, String s, float x, float y, float size, boolean bold, int color, Paint.Align align) {
        tx.setTextAlign(align);
        tx.setTypeface(bold ? monoB : monoR); tx.setTextSize(size); tx.setColor(c(color));
        // Letter spacing is added after every glyph, including the last: shift so the ink, not the
        // trailing gap, sits on the right edge / centre line.
        float trail = size * 0.04f;
        float dx = align == Paint.Align.RIGHT ? trail : align == Paint.Align.CENTER ? trail / 2f : 0f;
        cv.drawText(s, x + dx, y, tx);
    }

    private void text(Canvas cv, String s, float x, float y, float size, boolean bold, int color) {
        draw(cv, s, x, y, size, bold, color, Paint.Align.LEFT);
    }

    private void textR(Canvas cv, String s, float xRight, float y, float size, boolean bold, int color) {
        draw(cv, s, xRight, y, size, bold, color, Paint.Align.RIGHT);
    }

    private void textC(Canvas cv, String s, float xMid, float y, float size, boolean bold, int color) {
        draw(cv, s, xMid, y, size, bold, color, Paint.Align.CENTER);
    }

    /** Begin a cascading row: sets the alpha and returns the y offset it should be drawn at. */
    private float stage(int order) {
        float e = (enterT - order * 0.045f) / 0.32f;
        e = e < 0 ? 0 : e > 1 ? 1 : e;
        e = 1f - (1f - e) * (1f - e) * (1f - e);
        am = e;
        return (1f - e) * 18f;
    }

    private static float spring(float pos, float vel, float goal, float k, float c, float dt) {
        return vel + (k * (goal - pos) - c * vel) * dt;
    }

    @Override
    protected void onDraw(Canvas cv) {
        float w = getWidth();
        long nowNs = System.nanoTime();
        float dt = last == 0 ? 0.016f : Math.min(0.05f, (nowNs - last) / 1e9f);
        last = nowNs;
        boolean busy = false;
        if (enterT < 2f) { enterT += dt; busy = true; }

        cv.drawColor(BG);
        p.setStyle(Paint.Style.FILL);

        // ---- LIGHTS ----
        float off = stage(0);
        text(cv, "LIGHTS", X0, TITLE_Y + off, T_SMALL, false, SUB);
        tx.setTypeface(monoR); tx.setTextSize(T_SMALL);
        p.setColor(c(SUB));                                              // underline = tappable: opens the house view
        float lw = tx.measureText("LIGHTS") - T_SMALL * 0.04f;
        cv.drawRect(X0, TITLE_Y + off + 5f, X0 + lw, TITLE_Y + off + 6.2f, p);
        if (dry && !Anon.on) text(cv, "REHEARSAL \u00B7 NOTHING IS SENT", X0 + lw + 14f, TITLE_Y + off, T_SMALL, true, 0xFFFFB02E);
        else if (!haOnline) text(cv, "HOME ASSISTANT OFFLINE", X0 + lw + 14f, TITLE_Y + off, T_SMALL, true, HOT);
        float bl = barL(), br = barR();
        boolean any = false;
        for (int i = 0; i < lname.length && i < MAXL; i++) {
            off = stage(1 + i);
            float cy = rowC(i) + off;
            boolean on = lon[i], av = lavail[i];
            any |= on;
            // fill eases to its level; a grabbed fader swells
            float goal = on ? Math.max(0.10f, llevel[i]) : 0f;                 // never less than a full dot of fill
            if (dragging && target == i) shown[i] = goal;
            else if (Math.abs(goal - shown[i]) > 0.002f) { shown[i] += (goal - shown[i]) * Math.min(1f, dt * 9f); busy = true; }
            else shown[i] = goal;
            float gGoal = dragging && target == i ? 1f : 0f;
            grabV[i] = spring(grab[i], grabV[i], gGoal, 260f, 19f, dt); grab[i] += grabV[i] * dt;
            if (Math.abs(gGoal - grab[i]) > 0.003f || Math.abs(grabV[i]) > 0.02f) busy = true; else { grab[i] = gGoal; grabV[i] = 0; }
            float g = grab[i], hh = BAR_H * (1f + 0.36f * g) / 2f;

            text(cv, lname[i], X0, base(cy, T_ROW), T_ROW, true, av ? INK : SUB);
            p.setColor(c(TRACK));
            cv.drawRoundRect(bl, cy - hh, br, cy + hh, hh, hh, p);
            float fx = bl + (br - bl) * shown[i];
            if (shown[i] > 0.004f) {
                p.setColor(c(accent));
                if (fx - bl >= 2f * hh) cv.drawRoundRect(bl, cy - hh, fx, cy + hh, hh, hh, p);   // a pill of its own, rounded at the level too
                else {                                                    // too short for that (only while growing from nothing): cut the track's shape
                    cv.save();
                    cv.clipRect(bl, cy - hh, fx, cy + hh);
                    cv.drawRoundRect(bl, cy - hh, br, cy + hh, hh, hh, p);
                    cv.restore();
                }
            }
            if (g > 0.02f) {                                              // value bubble riding the thumb
                float by = cy - hh - 22f * g, brad = 18f * Math.min(1.15f, g);
                p.setColor(accent); cv.drawCircle(fx, by, brad, p);
                p.setColor(INK); cv.drawCircle(Math.max(bl + hh, fx - hh), cy, (hh - 4f) * Math.min(1f, g), p);   // the thumb sits in the fill's rounded end
                if (g > 0.5f) textC(cv, String.valueOf(Math.round(llevel[i] * 100)), fx, base(by, T_SMALL), T_SMALL, true, BG);
            }
            String v = !av ? "N/A" : on ? Math.round(llevel[i] * 100) + "%" : "OFF";
            text(cv, v, br + 16f, base(cy, T_BODY), T_BODY, on, on ? INK : SUB);
            // colour dot: what colour the room is now; tap for the colour sheet
            float dx = dotX();
            if (on && i < lcolor.length && lcolor[i] != 0) {              // a little clay ball of the room's own light, as on its sheet
                if (ball == null) { p.setColor(c(lcolor[i])); cv.drawCircle(dx, cy, 9f, p); }
                else {
                    if (ballCol[i] != lcolor[i] || ballTint[i] == null) { ballCol[i] = lcolor[i]; ballTint[i] = Skin.ramp(lcolor[i], Skin.shade(lcolor[i], BG, 0.36f), 0.50f, 0.95f); }
                    ballPaint.setColorFilter(ballTint[i]); ballPaint.setAlpha(Math.round(255 * am));
                    float bw = ball.getWidth() / Sys.ss, bx = Sys.snap(dx - bw / 2f), by = Sys.snap(cy - bw / 2f);   // pixel for pixel
                    ballDst.set(bx, by, bx + bw, by + bw);
                    cv.drawBitmap(ball, null, ballDst, ballPaint);
                }
            } else {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); p.setColor(c(SUB));
                cv.drawCircle(dx, cy, 8.25f, p); p.setStyle(Paint.Style.FILL);
            }
        }
        off = stage(1 + lname.length);
        keyV = spring(keyPress, keyV, keyDown ? 1f : 0f, 420f, 24f, dt); keyPress += keyV * dt;
        if (Math.abs((keyDown ? 1f : 0f) - keyPress) > 0.003f || Math.abs(keyV) > 0.02f) busy = true;
        float kt = keyTop() + off, kb = kt + KEY_H, kr = X0 + KEY_W, kc = kt + KEY_H / 2f, kcx = X0 + KEY_W / 2f;
        cv.save();
        float ks = 1f - 0.08f * keyPress;
        cv.scale(ks, ks, kcx, kc);
        float kp = keyPress < 0f ? 0f : keyPress > 1f ? 1f : keyPress;      // lights up red under the finger
        if (any) {
            p.setColor(c(Skin.lerp(INK, HOT, kp))); cv.drawRoundRect(X0, kt, kr, kb, KEY_H / 2f, KEY_H / 2f, p);
            textC(cv, "ALL OFF", kcx, base(kc, T_BODY), T_BODY, true, Skin.lerp(BG, 0xFFFFFFFF, kp));
        } else {
            if (kp > 0.02f) { p.setColor(c(Skin.alpha(HOT, kp))); cv.drawRoundRect(X0, kt, kr, kb, KEY_H / 2f, KEY_H / 2f, p); }
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.4f); p.setColor(c(Skin.lerp(SUB, HOT, kp)));
            cv.drawRoundRect(X0 + 1, kt + 1, kr - 1, kb - 1, KEY_H / 2f - 1, KEY_H / 2f - 1, p);
            p.setStyle(Paint.Style.FILL);
            textC(cv, "ALL OFF", kcx, base(kc, T_BODY), T_BODY, kp > 0.5f, Skin.lerp(SUB, 0xFFFFFFFF, kp));
        }
        cv.restore();

        // LEAVING: lights and air con off on your way out; warns if the balcony door is still open
        leaveV = spring(leavePress, leaveV, leaveDown ? 1f : 0f, 420f, 24f, dt); leavePress += leaveV * dt;
        if (Math.abs((leaveDown ? 1f : 0f) - leavePress) > 0.003f || Math.abs(leaveV) > 0.02f) busy = true;
        float lx0 = kr + 12f, lx1 = lx0 + KEY_W, lcx = (lx0 + lx1) / 2f, lp = leavePress < 0f ? 0f : leavePress > 1f ? 1f : leavePress;
        boolean warn = android.os.SystemClock.uptimeMillis() < warnUntil;
        cv.save();
        float lsc = 1f - 0.08f * leavePress;
        cv.scale(lsc, lsc, lcx, kc);
        if (warn) {
            p.setColor(c(HOT)); cv.drawRoundRect(lx0, kt, lx1, kb, KEY_H / 2f, KEY_H / 2f, p);
            textC(cv, DOOR_LABEL + " OPEN", lcx, base(kc, T_SMALL), T_SMALL, true, 0xFFFFFFFF);
        } else {
            if (lp > 0.02f) { p.setColor(c(Skin.alpha(HOT, lp))); cv.drawRoundRect(lx0, kt, lx1, kb, KEY_H / 2f, KEY_H / 2f, p); }
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.4f); p.setColor(c(Skin.lerp(INK, HOT, lp)));
            cv.drawRoundRect(lx0 + 1, kt + 1, lx1 - 1, kb - 1, KEY_H / 2f - 1, KEY_H / 2f - 1, p);
            p.setStyle(Paint.Style.FILL);
            textC(cv, "LEAVING", lcx, base(kc, T_BODY), T_BODY, true, Skin.lerp(INK, 0xFFFFFFFF, lp));
        }
        cv.restore();
        if (warn) again(500);

        // ---- TRAINS + BUSES: minutes until you have to walk out the door ----
        float xd = colD(), c1 = xd + 220f, c2 = xd + 264f, c3 = xd + 308f;
        float[] cols = {c1, c2, c3};
        long now = System.currentTimeMillis();
        boolean blinkOn = (now / 600) % 2 == 0, anyNow = false;
        long flipIn = 60000;                                          // until one of the numbers on the board next changes
        int busWalk = 0;
        for (int i = Transit.TRAIN_ROWS; i < Transit.ROWS; i++) busWalk = Math.max(busWalk, Transit.WALK_S[i]);
        off = stage(1);
        if (Transit.TRAIN_ROWS > 0) {
            String trainHead = "TRAINS \u00B7 " + Math.round(Transit.WALK_S[0] / 60f) + " MIN WALK";
            text(cv, trainHead, xd, TITLE_Y + off, T_SMALL, false, SUB);
            tx.setTypeface(monoR); tx.setTextSize(T_SMALL);
            float thw = tx.measureText(trainHead);
            if (alertCount > 0) text(cv, "ALERT", xd + thw + 8f, TITLE_Y + off, T_SMALL, true, HOT);          // tap a train row to read it
            else if (!trainLive) text(cv, "TIMETABLE", xd + thw + 8f, TITLE_Y + off, T_SMALL, false, 0xFFFFB02E);   // no live feed
        }
        if (Transit.ROWS > 0) textR(cv, "LEAVE IN", c3, TITLE_Y + off, T_SMALL, false, SUB);
        for (int i = 0; i < Transit.ROWS; i++) {
            boolean train = i < Transit.TRAIN_ROWS;
            if (i == Transit.TRAIN_ROWS) {
                off = stage(4);
                String busHead = "BUSES \u00B7 " + Math.round(busWalk / 60f) + " MIN WALK";
                text(cv, busHead, xd, 154f + off, T_SMALL, false, SUB);
                tx.setTypeface(monoR); tx.setTextSize(T_SMALL);
                if (!busLive) text(cv, "TIMETABLE", xd + tx.measureText(busHead) + 8f, 154f + off, T_SMALL, false, 0xFFFFB02E);
            }
            off = stage(train ? 2 + i : 3 + i);
            float size = train ? T_TRAIN : T_BUS;
            float cy = transitY(i) + off;                                 // row centre line
            float y = base(cy, size);
            String lab = Transit.DEST[i];
            if (train) {
                p.setColor(c(LINE_TRAIN));                                // line-colour stripe
                cv.drawRoundRect(xd, cy - 11f, xd + 7f, cy + 11f, 3.5f, 3.5f, p);
                text(cv, lab, xd + 19f, y, size, true, INK);
            } else {
                String[] rt = Transit.ROUTES[i];                          // route numbers on the bus orange
                for (int r = 0; r < rt.length; r++) {
                    float px = xd + r * 42f;
                    p.setColor(c(LINE_BUS));
                    cv.drawRoundRect(px, cy - 10f, px + 38f, cy + 10f, 10f, 10f, p);
                    textC(cv, rt[r], px + 19f, base(cy, T_SMALL), T_SMALL, true, 0xFFFFFFFF);
                }
                text(cv, lab, xd + 92f, y, size, false, INK);
            }
            Transit.Dep[] t = i < dep.length && dep[i] != null ? dep[i] : new Transit.Dep[0];
            int n = 0;
            for (int k = 0; k < t.length && n < 3; k++) {
                long ms = t[k].when - now - Transit.WALK_S[i] * 1000L;   // time left before leaving the house
                if (ms < 0 || t[k].cancelled) continue;                   // can no longer be caught / not running
                long m = ms / 60000;
                boolean first = n == 0, go = m < 1, live = t[k].live;
                if (go) anyNow = true;
                flipIn = Math.min(flipIn, ms % 60000 + 30);
                // live predictions are bold; timetable-only times are regular weight
                int col = go ? (blinkOn ? GO : Skin.alpha(GO, 0.5f)) : first ? INK : SUB;
                textR(cv, go ? "NOW" : m > 99 ? (m / 60) + "H" : String.valueOf(m), cols[n], y, size, first && live, col);
                if (i == markRow && Math.abs(t[k].when - markWhen) < 1000) {  // the one for your next calendar event
                    p.setColor(c(GO)); cv.drawRect(cols[n] - (go ? 26f : 18f), y + 4.5f, cols[n], y + 6.3f, p);
                }
                n++;
                if (m > 99) break;                                        // beyond that, one is enough
            }
            if (n == 0) textR(cv, "--", c1, y, size, false, SUB);
        }

        // ---- PEOPLE ----
        float xh = colH(), xr = w - X0;
        off = stage(2);
        text(cv, "PEOPLE", xh, TITLE_Y + off, T_SMALL, false, SUB);
        for (int i = 0; i < pname.length; i++) {
            off = stage(3 + i);
            float cy = personY(i) + off;
            if (phome[i]) { p.setColor(c(INK)); cv.drawCircle(xh + 5f, cy, 4.6f, p); }
            else {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.3f); p.setColor(c(SUB));
                cv.drawCircle(xh + 5f, cy, 4f, p); p.setStyle(Paint.Style.FILL);
            }
            text(cv, pname[i], xh + 20f, base(cy, T_BODY), T_BODY, phome[i], phome[i] ? INK : SUB);
        }

        // ---- HOUSE ----
        off = stage(7);
        text(cv, "HOUSE", xh, 186f + off, T_SMALL, false, SUB);
        off = stage(8);
        text(cv, "INSIDE", xh, 212f + off, T_SMALL, false, SUB);
        textR(cv, inside, xr, 212f + off, T_BODY, true, INK);
        tx.setTypeface(monoB); tx.setTextSize(T_BODY);
        p.setColor(c(SUB));                                              // underline = tappable: home temperatures
        cv.drawRect(xr - (tx.measureText(inside) - T_BODY * 0.04f), 212f + off + 5f, xr, 212f + off + 6.4f, p);
        off = stage(9);
        if (DOOR) {
            text(cv, DOOR_LABEL, xh, 237f + off, T_SMALL, false, SUB);
            textR(cv, balcony, xr, 237f + off, T_BODY, true, balconyOpen ? HOT : INK);
        }
        off = stage(10);
        airV = spring(airPress, airV, airDown ? 1f : 0f, 420f, 24f, dt); airPress += airV * dt;
        if (Math.abs((airDown ? 1f : 0f) - airPress) > 0.003f || Math.abs(airV) > 0.02f) busy = true;
        if (AIR) {
            text(cv, "AIR CON", xh, AIR_Y + off, T_SMALL, false, SUB);
            tx.setTypeface(monoB); tx.setTextSize(T_BODY);
            float aw = tx.measureText(air) - T_BODY * 0.04f;
            cv.save();
            float as = 1f - 0.10f * airPress;
            cv.scale(as, as, xr - aw / 2f, AIR_Y + off - 5f);
            textR(cv, air, xr, AIR_Y + off, T_BODY, true, airOn ? accent : INK);
            p.setColor(c(airOn ? accent : SUB));
            cv.drawRect(xr - aw, AIR_Y + off + 5f, xr, AIR_Y + off + 6.4f, p);   // underline = tappable
            cv.restore();
        }
        am = 1f;

        // touch ripples
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.5f);
        for (int i = 0; i < NR; i++) {
            if (rt[i] > 0.45f) continue;
            rt[i] += dt; busy = true;
            float k = rt[i] / 0.45f, e2 = 1f - (1f - k) * (1f - k);
            p.setColor(Skin.alpha(INK, (1f - k) * 0.5f));
            cv.drawCircle(rx[i], ry[i], 8f + 44f * e2, p);
        }
        p.setStyle(Paint.Style.FILL);

        if (busy) Pace.next(this);
        else { last = 0; if (awake) again(anyNow ? Math.min(flipIn, 600 - now % 600 + 8) : flipIn); }   // the next blink of a NOW, or the next number to tick down
    }

    /**
     * Ask for one more redraw after a delay. There is only ever ONE of these pending: a redraw that simply
     * re-posted itself would add a chain every time something else also redrew the deck, and they would never die out.
     */
    private void again(long ms) { removeCallbacks(redraw); postDelayed(redraw, ms); }
    private final Runnable redraw = new Runnable() { public void run() { invalidate(); } };
    private boolean awake = true;

    /** While the screen is off the deck keeps no clock of its own running. */
    public void setAwake(boolean a) {
        awake = a;
        if (a) invalidate(); else removeCallbacks(redraw);
    }

    private final Runnable longPress = new Runnable() {
        public void run() {
            if (target >= 0 && target < lname.length && !dragging && lavail[target]) {
                longFired = true; listener.lightColor(target);
            }
        }
    };

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                target = -1; dragging = false; longFired = false; downX = x;
                for (int i = 0; i < lname.length; i++) {
                    if (Math.abs(y - rowC(i)) >= ROW_H / 2f) continue;
                    if (x < barR() + 54f) target = i;
                    else if (x < dotX() + 26f) target = 50 + i;
                }
                float kt = keyTop();
                if (y > kt - 6f && y < kt + KEY_H + 8f && x < X0 + KEY_W + 18f) { target = 100; keyDown = true; }
                if (y < 64f && x < 190f) target = 400;                        // LIGHTS title
                if (y > kt - 6f && y < kt + KEY_H + 8f && x > X0 + KEY_W + 6f && x < X0 + 2 * KEY_W + 26f) { target = 102; keyDown = false; leaveDown = true; }
                if (AIR && x > colH() - 14f && y > AIR_Y - 14f && y < AIR_Y + 22f) { target = 101; airDown = true; }
                if (x > colH() - 14f && y > 194f && y < 223f) target = 500;      // INSIDE
                if (x > colD() - 14f && x < colD() + 322f)
                    for (int i = 0; i < Transit.ROWS; i++)
                        if (Math.abs(y - transitY(i)) < (i < Transit.TRAIN_ROWS ? 17f : 14.5f)) target = 200 + i;
                if (x > colH() - 14f)
                    for (int i = 0; i < pname.length; i++) if (Math.abs(y - personY(i)) < 13f) target = 300 + i;
                rx[rNext] = x; ry[rNext] = y; rt[rNext] = 0f; rNext = (rNext + 1) % NR;
                if (target >= 0 && target < lname.length) postDelayed(longPress, 550);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (target >= 0 && target < lname.length && lavail[target] && !longFired) {
                    if (!dragging && Math.abs(x - downX) > 14f) { dragging = true; removeCallbacks(longPress); }
                    if (dragging) {
                        float lv = (x - barL()) / (barR() - barL());
                        lv = lv < 0.01f ? 0.01f : lv > 1f ? 1f : lv;
                        llevel[target] = lv; lon[target] = true; Pace.next(this);
                        long now = System.currentTimeMillis();
                        if (now - lastSend > 220) { lastSend = now; listener.lightLevel(target, Math.max(1, Math.round(lv * 100))); }
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                if (target >= 0 && target < lname.length && !longFired) {
                    long until = android.os.SystemClock.uptimeMillis() + HOLD_MS;
                    if (dragging) { hold[target] = until; listener.lightLevel(target, Math.max(1, Math.round(llevel[target] * 100))); }
                    else if (lavail[target]) {                              // show the new state now, confirm later
                        boolean turnOn = !lon[target];
                        lon[target] = turnOn;
                        if (turnOn) llevel[target] = lastLevel[target] > 0f ? lastLevel[target] : 1f;
                        hold[target] = until;
                        listener.lightPower(target, turnOn);
                    }
                } else if (target >= 50 && target < 50 + lname.length) {
                    if (lavail[target - 50]) listener.lightColor(target - 50);
                } else if (target == 100) {                                 // every fader slides to zero together
                    long until = android.os.SystemClock.uptimeMillis() + HOLD_MS;
                    for (int i = 0; i < lon.length && i < MAXL; i++) { lon[i] = false; hold[i] = until; }
                    listener.allOff();
                } else if (target == 102) {                                 // LEAVING
                    long until = android.os.SystemClock.uptimeMillis() + HOLD_MS;
                    for (int i = 0; i < lon.length && i < MAXL; i++) { lon[i] = false; hold[i] = until; }
                    if (balconyOpen) warnUntil = android.os.SystemClock.uptimeMillis() + 5000;
                    listener.leaving();
                } else if (target == 400) listener.houseLights();
                else if (target == 101) listener.airInfo();
                else if (target == 500) listener.insideInfo();
                else if (target >= 200 && target < 200 + Transit.ROWS) listener.transitInfo(target - 200);
                else if (target >= 300 && target < 300 + pname.length) listener.personInfo(target - 300);
                dragging = false; target = -1; keyDown = false; airDown = false; leaveDown = false;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                dragging = false; target = -1; keyDown = false; airDown = false; leaveDown = false;
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }
}
