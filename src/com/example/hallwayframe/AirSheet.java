package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.MotionEvent;
import java.util.Locale;

/**
 * Air conditioner: mode keys (OFF / COOL / HEAT …), the set temperature with minus and plus keys,
 * and what the room is actually doing — its temperature now and over the last 24 hours, with the
 * set point drawn across the chart.
 */
public class AirSheet extends Sheet {

    public interface Control {
        void airMode(String mode);
        void airTarget(float temperature);
    }

    private static final int COOL = 0xFF34ACE1;
    private static final long HOLD_MS = 4000;
    private static final float KEY_Y = 104f, KEY_H = 40f, KEY_W = 104f, KEY_GAP = 12f, SET_Y = 232f, BTN_R = 27f;

    private final Control control;
    private String[] modes = {};
    private String mode = "off", room = "";
    private float target = 23f, minT = 16f, maxT = 30f, roomNow = Float.NaN;
    private long holdMode = 0, holdTarget = 0;
    private Spark history;
    private final float[] press = new float[8], pressV = new float[8];   // 0..5 mode keys, 6 minus, 7 plus
    private int down = -1;

    public AirSheet(Context c, Host h, Control ctl) { super(c, h); control = ctl; }

    public void open(String roomName, String[] hvacModes, float min, float max) {
        room = roomName; modes = hvacModes; minT = min; maxT = max; history = null; holdMode = holdTarget = 0;
        begin();
    }

    /** Live state from Home Assistant (ignored briefly after you change something here, so it does not bounce). */
    public void setState(String hvacMode, float targetTemp, float roomTemp) {
        long now = SystemClock.uptimeMillis();
        if (now >= holdMode && hvacMode != null) mode = hvacMode;
        if (now >= holdTarget && !Float.isNaN(targetTemp)) target = targetTemp;
        roomNow = roomTemp;
        invalidate();
    }

    public void setHistory(Spark s) { history = s; begin(); }

    private int modeColor(String m) { return "cool".equals(m) ? COOL : "heat".equals(m) ? HOT : "off".equals(m) ? INK : 0xFF35D07F; }
    private float keyX(int i) { return X0 + i * (KEY_W + KEY_GAP); }
    private float minusX() { return X0 + BTN_R; }
    private float plusX() { return X0 + 300f; }

    private static String deg(float v) { return (v == Math.round(v) ? String.valueOf(Math.round(v)) : String.valueOf(Math.round(v * 10) / 10f)) + "°"; }

    @Override
    protected boolean drawBody(Canvas cv, float dt) {
        float w = getWidth(), x1 = w - X0;
        boolean busy = false;
        for (int i = 0; i < press.length; i++) {
            float goal = down == i ? 1f : 0f;
            pressV[i] += (420f * (goal - press[i]) - 24f * pressV[i]) * dt; press[i] += pressV[i] * dt;
            if (Math.abs(goal - press[i]) > 0.003f || Math.abs(pressV[i]) > 0.02f) busy = true;
        }
        boolean on = !"off".equals(mode);
        float off = stage(0);
        text(cv, "AIR CON", X0, 56f + off, 22f, true, INK, Paint.Align.LEFT);
        text(cv, room + " · " + (on ? mode.toUpperCase(Locale.US) + "ING TO " + deg(target) : "OFF"),
                X0 + width("AIR CON", 22f, true) + 18f, 56f + off, 12f, false, on ? INK : SUB, Paint.Align.LEFT);

        // ---- mode keys ----
        off = stage(1);
        for (int i = 0; i < modes.length && i < 6; i++) {
            boolean sel = modes[i].equals(mode);
            float x = keyX(i), y = KEY_Y + off, cx = x + KEY_W / 2f, cy = y + KEY_H / 2f, s = 1f - 0.08f * press[i];
            cv.save(); cv.scale(s, s, cx, cy);
            if (sel) { p.setColor(c(modeColor(modes[i]))); cv.drawRoundRect(x, y, x + KEY_W, y + KEY_H, KEY_H / 2f, KEY_H / 2f, p); }
            else {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.4f); p.setColor(c(SUB));
                cv.drawRoundRect(x + 1, y + 1, x + KEY_W - 1, y + KEY_H - 1, KEY_H / 2f - 1, KEY_H / 2f - 1, p); p.setStyle(Paint.Style.FILL);
            }
            text(cv, modes[i].toUpperCase(Locale.US), cx, base(cy, 14f), 14f, sel, sel ? ("off".equals(modes[i]) ? BG : 0xFFFFFFFF) : SUB, Paint.Align.CENTER);
            cv.restore();
        }

        // ---- set temperature ----
        off = stage(2);
        text(cv, "SET TO", X0, 178f + off, 12f, false, SUB, Paint.Align.LEFT);
        float sy = SET_Y + off;
        for (int k = 0; k < 2; k++) {
            float bx = k == 0 ? minusX() : plusX(), s = 1f - 0.10f * press[6 + k];
            boolean can = k == 0 ? target > minT : target < maxT;
            cv.save(); cv.scale(s, s, bx, sy);
            p.setColor(c(can ? TRACK : Skin.alpha(TRACK, 0.5f))); cv.drawCircle(bx, sy, BTN_R, p);
            p.setColor(c(can ? INK : SUB));
            cv.drawRoundRect(bx - 10f, sy - 1.6f, bx + 10f, sy + 1.6f, 1.6f, 1.6f, p);
            if (k == 1) cv.drawRoundRect(bx - 1.6f, sy - 10f, bx + 1.6f, sy + 10f, 1.6f, 1.6f, p);
            cv.restore();
        }
        text(cv, deg(target), (minusX() + plusX()) / 2f, base(sy, 58f), 58f, true, on ? modeColor(mode) : INK, Paint.Align.CENTER);

        // ---- the room ----
        float rx = w * 0.46f, rw = x1 - rx;
        off = stage(3);
        text(cv, room + " NOW", rx, 104f + off, 12f, false, SUB, Paint.Align.LEFT);
        text(cv, Float.isNaN(roomNow) ? "--" : (Math.round(roomNow * 10) / 10f) + "°", rx - 1f, 146f + off, 34f, true, INK, Paint.Align.LEFT);
        float cy0 = 170f + off, ch = 92f;
        p.setColor(c(TRACK)); cv.drawRect(rx, cy0 + ch + 6f, x1, cy0 + ch + 7.5f, p);
        if (history == null) text(cv, "READING HISTORY", rx, cy0 + ch / 2f, 11f, false, SUB, Paint.Align.LEFT);
        else {
            float lo = Math.min(history.min, target) - 0.8f, hi = Math.max(history.max, target) + 0.8f;
            float ty = cy0 + ch - (target - lo) / (hi - lo) * ch;                       // set point across the chart
            p.setColor(c(Skin.alpha(on ? modeColor(mode) : SUB, 0.75f)));
            for (float dx = 0; dx < rw; dx += 12f) cv.drawRect(rx + dx, ty - 0.8f, rx + dx + 6f, ty + 0.8f, p);
            // the label sits on the set line where the temperature curve is not: right end above or below, else the left end
            float span = hi - lo;
            boolean[] above = {true, false, true, false};
            int pick = 0;
            find:
            for (int k = 0; k < 4; k++) {
                float by = above[k] ? ty - 11f : ty + 11f;                       // the label's centre line
                if (by < cy0 - 6f || by > cy0 + ch + 2f) continue;
                int n = history.v.length, a = k < 2 ? n - 8 : 0, b = k < 2 ? n : 8;
                for (int i = Math.max(0, a); i < b && i < n; i++)
                    if (Math.abs(by - (cy0 + ch - (history.v[i] - lo) / span * ch)) < 12f) continue find;
                pick = k;
                break;
            }
            text(cv, "SET " + deg(target), pick < 2 ? x1 : rx, above[pick] ? ty - 7f : ty + 15f, 11f, false, on ? modeColor(mode) : SUB,
                    pick < 2 ? Paint.Align.RIGHT : Paint.Align.LEFT);
            cv.save();
            cv.clipRect(rx - 6f, cy0 - 8f, rx + (rw + 6f) * grow(), cy0 + ch + 8f);
            history.draw(cv, p, rx, cy0, rw - 5f, ch, lo, hi, c(INK));
            cv.restore();
            text(cv, "24H AGO", rx, cy0 + ch + 28f, 11f, false, SUB, Paint.Align.LEFT);
            text(cv, "LOW " + (Math.round(history.min * 10) / 10f) + "°  HIGH " + (Math.round(history.max * 10) / 10f) + "°", (rx + x1) / 2f, cy0 + ch + 28f, 11f, false, SUB, Paint.Align.CENTER);
            text(cv, "NOW", x1, cy0 + ch + 28f, 11f, false, SUB, Paint.Align.RIGHT);
        }
        return busy;
    }

    @Override
    protected boolean touchBody(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down = -1;
                for (int i = 0; i < modes.length && i < 6; i++)
                    if (x > keyX(i) - 4f && x < keyX(i) + KEY_W + 4f && y > KEY_Y - 8f && y < KEY_Y + KEY_H + 8f) down = i;
                if (Math.abs(y - SET_Y) < BTN_R + 12f) {
                    if (Math.abs(x - minusX()) < BTN_R + 14f) down = 6;
                    else if (Math.abs(x - plusX()) < BTN_R + 14f) down = 7;
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                long until = SystemClock.uptimeMillis() + HOLD_MS;
                if (down >= 0 && down < 6 && !modes[down].equals(mode)) { mode = modes[down]; holdMode = until; control.airMode(mode); }
                else if (down == 6 || down == 7) {
                    float t = Math.max(minT, Math.min(maxT, Math.round(target) + (down == 6 ? -1f : 1f)));
                    if (t != target) { target = t; holdTarget = until; control.airTarget(t); }
                }
                down = -1; invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                down = -1; invalidate();
                return true;
        }
        return true;
    }
}
