package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import java.io.InputStream;

/**
 * Colour sheet. It slides up over the deck (opaque, so nothing animates underneath it) and speaks
 * the same language: mono caps, flat discs, one fader. Swatches pop on springs and apply the
 * moment they are touched.
 *
 * Two modes: one room (shown as a clay ball lit in its colour that swells with brightness), or the
 * whole HOUSE (light index -1) — every room as its own ball, and the swatches and fader drive all
 * of them together. In house mode, tapping a room's ball switches just that room on or off.
 */
public class LightSheet extends View {

    public interface Listener {
        void sheetKelvin(int light, int kelvin);       // light -1 = every room
        void sheetRgb(int light, int rgb);
        void sheetLevel(int light, int pct);
        void sheetToggle(int light);
        void sheetDone();
    }

    /** Live state of the rooms, for the house view. */
    public interface Rooms {
        int roomCount();
        String roomName(int i);
        boolean roomOn(int i);
        float roomLevel(int i);
        int roomColor(int i);
    }

    private static final int BG = Skin.PANEL, INK = Skin.PANEL_INK, SUB = Skin.PANEL_SUB, TRACK = Skin.PANEL_TRACK;
    private static final int[] HUES = {0xFFFF3B30, 0xFFFF8A00, 0xFFFFD60A, 0xFF34C759, 0xFF00C7BE, 0xFF2F7BF6, 0xFF9B5CFF, 0xFFFF4F9A};
    private static final int NW = 5, NS = NW + HUES.length, MAXR = 8;
    private static final float X0 = 44f, SW_R = 24f, SW_GAP = 66f, ROW1 = 128f, ROW2 = 220f, BAR_H = 26f, ROOM_Y = 136f;

    private final Listener listener;
    private final Rooms rooms;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint ballPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Typeface monoR, monoB;
    private final RectF dst = new RectF();
    private Bitmap ball;
    private int ballCol = 0;
    private android.graphics.ColorFilter ballFilter;

    private int light = -1, sel = -1, color = 0xFFFFD9A8, shownColor = 0xFFFFD9A8, fromColor = 0xFFFFD9A8;
    private boolean house = false;
    private String name = "";
    private final int[] kelvins = new int[NW];
    private float level = 1f, shownLevel = 0f, colorT = 1f;
    private final float[] pop = new float[NS], popV = new float[NS], delay = new float[NS];
    private final float[] roomShown = new float[MAXR], roomPop = new float[MAXR], roomPopV = new float[MAXR];
    private float donePress = 0f, doneV = 0f, grab = 0f, grabV = 0f;
    private boolean doneDown = false, dragging = false, swiping = false;
    private float swipeX, swipeY;
    private long last = 0, lastSend = 0, holdUntil = 0;       // holdUntil: ignore live levels just after the user moved the fader

    public LightSheet(Context c, Listener l, Rooms r) {
        super(c);
        listener = l; rooms = r;
        monoR = Fonts.regular(c); monoB = Fonts.bold(c);
        tx.setLetterSpacing(0.04f); tx.setHinting(Paint.HINTING_OFF);
        try {                                                   // the ball is the poster's sun, at the largest size it is drawn here
            InputStream is = c.getAssets().open("sun.png"); Bitmap b = BitmapFactory.decodeStream(is); is.close();
            int m = Math.round(128f * Sys.ss);
            ball = Sys.scaled(b, m, m);
        } catch (Exception e) { ball = null; }
    }

    /**
     * @param index   room index, or -1 for the whole house
     * @param current the light's colour now (ARGB, 0 if unknown); kelvinNow > 0 when it is in white mode
     */
    public void open(int index, String title, int minK, int maxK, int current, int kelvinNow, float lvl) {
        light = index; house = index < 0; name = title; shownLevel = 0f; holdUntil = 0;
        level = house ? Math.max(0f, lvl) : (lvl <= 0 ? 1f : lvl);     // house: zero means every room is off
        int lo = Math.max(minK, 2200), hi = Math.min(maxK, 6500);
        if (hi <= lo) hi = lo + 1;
        for (int i = 0; i < NW; i++) kelvins[i] = Math.round((lo + (hi - lo) * i / (float) (NW - 1)) / 50f) * 50;
        sel = -1;
        if (kelvinNow > 0) {
            int best = Integer.MAX_VALUE;
            for (int i = 0; i < NW; i++) { int d = Math.abs(kelvins[i] - kelvinNow); if (d < best) { best = d; sel = i; } }
        } else if (current != 0) {
            int best = 70 * 70 * 3;
            for (int i = 0; i < HUES.length; i++) { int d = dist(HUES[i], current); if (d < best) { best = d; sel = NW + i; } }
        }
        color = shownColor = fromColor = current != 0 ? current : Skin.kelvin(kelvins[1]);
        colorT = 1f;
        for (int i = 0; i < NS; i++) { pop[i] = 0f; popV[i] = 0f; delay[i] = 0.10f + 0.028f * i; }
        for (int i = 0; i < MAXR; i++) { roomShown[i] = 0f; roomPop[i] = 1f; roomPopV[i] = 0f; }
        donePress = 0; grab = 0; dragging = false; doneDown = false; last = 0;
        invalidate();
    }

    private static int dist(int a, int b) {
        int dr = ((a >> 16) & 0xFF) - ((b >> 16) & 0xFF), dg = ((a >> 8) & 0xFF) - ((b >> 8) & 0xFF), db = (a & 0xFF) - (b & 0xFF);
        return dr * dr + dg * dg + db * db;
    }

    private static float base(float cy, float size) { return cy + size * Fonts.CAP / 2f; }

    private void text(Canvas cv, String s, float x, float y, float size, boolean bold, int col, Paint.Align al) {
        tx.setTextAlign(al); tx.setTypeface(bold ? monoB : monoR); tx.setTextSize(size); tx.setColor(col);
        float trail = size * 0.04f;
        cv.drawText(s, x + (al == Paint.Align.RIGHT ? trail : al == Paint.Align.CENTER ? trail / 2f : 0f), y, tx);
    }

    private int swColor(int i) { return i < NW ? Skin.kelvin(kelvins[i]) : HUES[i - NW]; }
    private float swX(int i) { return X0 + SW_R + (i < NW ? i : i - NW) * SW_GAP; }
    private float swY(int i) { return i < NW ? ROW1 : ROW2; }
    private float barL() { return getWidth() * 0.625f; }
    private float barR() { return getWidth() - X0; }
    private float barY() { return 262f; }
    private float doneL() { return getWidth() - X0 - 104f; }
    private float roomX(int i, int n) { float l = barL() + 30f, r = barR() - 30f; return n <= 1 ? (l + r) / 2f : l + (r - l) * i / (n - 1); }

    private void drawBall(Canvas cv, float x, float y, float r, int col) {
        if (ball != null) {
            if (col != ballCol) { ballCol = col; ballFilter = Skin.ramp(col, Skin.shade(col, BG, 0.36f), 0.50f, 0.95f); }
            ballPaint.setColorFilter(ballFilter);
            dst.set(x - r, y - r, x + r, y + r);
            cv.drawBitmap(ball, null, dst, ballPaint);
        } else { p.setColor(col); cv.drawCircle(x, y, r, p); }
    }

    @Override
    protected void onDraw(Canvas cv) {
        float w = getWidth();
        long nowNs = System.nanoTime();
        float dt = last == 0 ? 0.016f : Math.min(0.05f, (nowNs - last) / 1e9f);
        last = nowNs;
        boolean busy = false;

        cv.drawColor(BG);
        p.setStyle(Paint.Style.FILL);
        text(cv, name, X0, 54f, 22f, true, INK, Paint.Align.LEFT);
        tx.setTypeface(monoB); tx.setTextSize(22f);
        text(cv, house ? "EVERY ROOM TOGETHER · TAP A ROOM TO SWITCH IT" : "COLOUR", X0 + tx.measureText(name) + 14f, 54f, 12f, false, SUB, Paint.Align.LEFT);

        // DONE key
        doneV += (420f * ((doneDown ? 1f : 0f) - donePress) - 24f * doneV) * dt; donePress += doneV * dt;
        if (Math.abs((doneDown ? 1f : 0f) - donePress) > 0.003f || Math.abs(doneV) > 0.02f) busy = true;
        float dl = doneL(), dr = w - X0, dtp = 28f, dbt = 66f, dcx = (dl + dr) / 2f, dcy = (dtp + dbt) / 2f;
        cv.save();
        float s = 1f - 0.08f * donePress; cv.scale(s, s, dcx, dcy);
        p.setColor(INK); cv.drawRoundRect(dl, dtp, dr, dbt, 19f, 19f, p);
        text(cv, "DONE", dcx, base(dcy, 14f), 14f, true, BG, Paint.Align.CENTER);
        cv.restore();

        // swatches
        text(cv, "WHITE · " + kelvins[0] + "K TO " + kelvins[NW - 1] + "K", X0, 90f, 12f, false, SUB, Paint.Align.LEFT);
        text(cv, "COLOUR", X0, 182f, 12f, false, SUB, Paint.Align.LEFT);
        for (int i = 0; i < NS; i++) {
            if (delay[i] > 0) { delay[i] -= dt; busy = true; continue; }
            popV[i] += (300f * (1f - pop[i]) - 17f * popV[i]) * dt; pop[i] += popV[i] * dt;
            if (Math.abs(1f - pop[i]) > 0.004f || Math.abs(popV[i]) > 0.03f) busy = true; else { pop[i] = 1f; popV[i] = 0f; }
            float r = SW_R * Math.max(0f, pop[i]), x = swX(i), y = swY(i);
            p.setColor(swColor(i)); cv.drawCircle(x, y, r, p);
            if (i == sel) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.6f); p.setColor(INK);
                cv.drawCircle(x, y, r + 6f, p); p.setStyle(Paint.Style.FILL);
            }
        }

        if (colorT < 1f) { colorT = Math.min(1f, colorT + dt * 4f); busy = true; }
        shownColor = Skin.lerp(fromColor, color, colorT);
        if (Math.abs(level - shownLevel) > 0.003f) { shownLevel += (level - shownLevel) * Math.min(1f, dt * 8f); busy = true; } else shownLevel = level;

        if (house) {
            // every room as a ball of its own light; dark and small when off
            int n = Math.min(MAXR, rooms.roomCount());
            if (!dragging && android.os.SystemClock.uptimeMillis() >= holdUntil) {   // the fader shows the brightest room, live
                float brightest = 0f; int lead = 0;
                for (int i = 0; i < n; i++) if (rooms.roomOn(i) && rooms.roomLevel(i) > brightest) { brightest = rooms.roomLevel(i); lead = rooms.roomColor(i); }
                level = brightest;
                if (lead != 0 && lead != color && colorT >= 1f) { fromColor = shownColor; color = lead; colorT = 0f; }   // and wears that room's colour
            }
            for (int i = 0; i < n; i++) {
                boolean on = rooms.roomOn(i);
                float goal = on ? Math.max(0.12f, rooms.roomLevel(i)) : 0f;
                if (Math.abs(goal - roomShown[i]) > 0.003f) { roomShown[i] += (goal - roomShown[i]) * Math.min(1f, dt * 8f); busy = true; } else roomShown[i] = goal;
                roomPopV[i] += (300f * (1f - roomPop[i]) - 17f * roomPopV[i]) * dt; roomPop[i] += roomPopV[i] * dt;
                if (Math.abs(1f - roomPop[i]) > 0.004f || Math.abs(roomPopV[i]) > 0.03f) busy = true; else { roomPop[i] = 1f; roomPopV[i] = 0f; }
                float x = roomX(i, n), r = (15f + 17f * roomShown[i]) * Math.max(0f, roomPop[i]);
                int col = rooms.roomColor(i);
                if (on) drawBall(cv, x, ROOM_Y, r, col != 0 ? col : 0xFFFFD9A8);
                else {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.6f); p.setColor(SUB);
                    cv.drawCircle(x, ROOM_Y, r, p); p.setStyle(Paint.Style.FILL);
                }
                String nm = rooms.roomName(i);
                int sp = nm.indexOf(' ');
                text(cv, sp > 0 ? nm.substring(0, sp) : nm, x, ROOM_Y + 50f, 11f, on, on ? INK : SUB, Paint.Align.CENTER);
                text(cv, on ? Math.round(rooms.roomLevel(i) * 100) + "%" : "OFF", x, ROOM_Y + 66f, 11f, false, SUB, Paint.Align.CENTER);
            }
            text(cv, "BRIGHTNESS", barL(), barY() - 24f, 12f, false, SUB, Paint.Align.LEFT);
            text(cv, level <= 0.004f ? "OFF" : Math.round(level * 100) + "%", barR(), barY() - 24f, 15f, level > 0.004f, level > 0.004f ? INK : SUB, Paint.Align.RIGHT);
        } else {
            // the room, as a ball of its own light
            float bx = barL() + 62f, by = 150f, brd = 30f + 30f * shownLevel;
            drawBall(cv, bx, by, brd, shownColor);
            float tx0 = barL() + 146f;
            text(cv, "BRIGHTNESS", tx0, by - 22f, 12f, false, SUB, Paint.Align.LEFT);
            text(cv, Math.round(level * 100) + "%", tx0 - 2f, by + 26f, 40f, true, INK, Paint.Align.LEFT);
        }

        // brightness fader
        grabV += (260f * ((dragging ? 1f : 0f) - grab) - 19f * grabV) * dt; grab += grabV * dt;
        if (Math.abs((dragging ? 1f : 0f) - grab) > 0.003f || Math.abs(grabV) > 0.02f) busy = true;
        float bl = barL(), br = barR(), cy = barY() + (house ? 14f : 0f), hh = BAR_H * (1f + 0.30f * grab) / 2f;
        p.setColor(TRACK); cv.drawRoundRect(bl, cy - hh, br, cy + hh, hh, hh, p);
        float fx = bl + (br - bl) * (house && shownLevel <= 0.004f ? 0f : Math.max(0.08f, shownLevel));     // never less than a full dot of fill
        if (fx > bl + 1f) {
            p.setColor(shownColor);
            if (fx - bl >= 2f * hh) cv.drawRoundRect(bl, cy - hh, fx, cy + hh, hh, hh, p);       // a pill of its own, rounded at the level too
            else {
                cv.save(); cv.clipRect(bl, cy - hh, fx, cy + hh);
                cv.drawRoundRect(bl, cy - hh, br, cy + hh, hh, hh, p);
                cv.restore();
            }
        }
        if (grab > 0.02f) { p.setColor(INK); cv.drawCircle(Math.max(bl + hh, fx - hh), cy, (hh - 4f) * Math.min(1f, grab), p); }

        if (busy) Pace.next(this); else last = 0;
    }

    private void sendLevel(boolean force) {
        long now = System.currentTimeMillis();
        if (force || now - lastSend > (house ? 320 : 220)) { lastSend = now; listener.sheetLevel(light, Math.max(1, Math.round(level * 100))); }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (x > doneL() - 12f && y < 78f) { doneDown = true; invalidate(); return true; }
                swiping = y < 76f; swipeX = x; swipeY = y;              // a downward drag from the title band closes the sheet
                if (x > barL() - 20f && Math.abs(y - barY() - (house ? 14f : 0f)) < 30f) { dragging = true; setLevel(x); return true; }
                if (house && x > barL() - 30f && y > ROOM_Y - 46f && y < ROOM_Y + 72f) {
                    int n = Math.min(MAXR, rooms.roomCount());
                    for (int i = 0; i < n; i++) {
                        if (Math.abs(x - roomX(i, n)) > 40f) continue;
                        roomPopV[i] += 5.5f; listener.sheetToggle(i); invalidate();
                        break;
                    }
                    return true;
                }
                for (int i = 0; i < NS; i++) {
                    float dx = x - swX(i), dy = y - swY(i);
                    if (dx * dx + dy * dy > (SW_R + 9f) * (SW_R + 9f)) continue;
                    sel = i; popV[i] += 5.5f;
                    fromColor = shownColor; color = swColor(i); colorT = 0f;
                    if (i < NW) listener.sheetKelvin(light, kelvins[i]); else listener.sheetRgb(light, HUES[i - NW]);
                    holdUntil = android.os.SystemClock.uptimeMillis() + 3500;      // let the rooms catch up before following them again
                    invalidate();
                    break;
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (swiping && !dragging && y - swipeY > 64f && Math.abs(x - swipeX) < 80f) { swiping = false; listener.sheetDone(); return true; }
                if (dragging) { setLevel(x); sendLevel(false); holdUntil = android.os.SystemClock.uptimeMillis() + 3500; }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging) { dragging = false; sendLevel(true); holdUntil = android.os.SystemClock.uptimeMillis() + 3500; }
                if (doneDown) { doneDown = false; if (x > doneL() - 24f && y < 96f) listener.sheetDone(); }
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false; doneDown = false; invalidate();
                return true;
        }
        return true;
    }

    private void setLevel(float x) {
        float lv = (x - barL()) / (barR() - barL());
        level = lv < 0.01f ? 0.01f : lv > 1f ? 1f : lv;
        invalidate();
    }
}
