package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;

/**
 * Home temperatures: each room (and outside) as a column — the reading now, humidity where there
 * is a sensor, the last 24 hours as a line, and the day's low and high. All lines share one scale,
 * so the gap between inside and outside is visible at a glance.
 */
public class TempSheet extends Sheet {

    private String[] names = {};
    private String[] now = {}, hum = {};
    private Spark[] series = {};
    private boolean[] outside = {};
    private boolean[] loaded = {};
    private int accent = 0xFFF2567C;

    public TempSheet(Context c, Host h) { super(c, h); }

    public void open(String[] roomNames, boolean[] isOutside, int accentColor) {
        names = roomNames; outside = isOutside; accent = accentColor;
        series = new Spark[names.length]; now = new String[names.length]; hum = new String[names.length]; loaded = new boolean[names.length];
        begin();
    }

    /** Current readings ("--" if unknown; humidity null if the room has no sensor). */
    public void setNow(String[] temps, String[] humidity) { now = temps; hum = humidity; invalidate(); }

    public void setSeries(int i, Spark s) { if (i < series.length) { series[i] = s; loaded[i] = true; invalidate(); } }

    private static String deg(float v) { return (Math.round(v * 10) / 10f) + "°"; }

    @Override
    protected boolean drawBody(Canvas cv, float dt) {
        float w = getWidth();
        float off = stage(0);
        text(cv, "INSIDE", X0, 56f + off, 22f, true, INK, Paint.Align.LEFT);
        text(cv, "HOME TEMPERATURES · LAST 24 HOURS", X0 + width("INSIDE", 22f, true) + 18f, 56f + off, 12f, false, SUB, Paint.Align.LEFT);
        int n = names.length;
        if (n == 0) return false;
        float gap = 28f, cw = (w - 2 * X0 - gap * (n - 1)) / n;
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (Spark s : series) if (s != null) { lo = Math.min(lo, s.min); hi = Math.max(hi, s.max); }
        lo -= 0.6f; hi += 0.6f;
        float g = grow();
        for (int i = 0; i < n; i++) {
            float x = X0 + i * (cw + gap);
            off = stage(1 + i);
            boolean out = i < outside.length && outside[i];
            text(cv, names[i], x, 96f + off, 12f, false, SUB, Paint.Align.LEFT);
            text(cv, i < now.length && now[i] != null ? now[i] : "--", x - 1f, 140f + off, 36f, true, out ? accent : INK, Paint.Align.LEFT);
            if (i < hum.length && hum[i] != null) text(cv, "HUM " + hum[i], x + cw, 140f + off, 12f, false, SUB, Paint.Align.RIGHT);
            float cy0 = 162f + off, ch = 84f;
            p.setColor(c(TRACK)); cv.drawRect(x, cy0 + ch + 6f, x + cw, cy0 + ch + 7.5f, p);
            Spark s = series[i];
            if (s == null) {
                text(cv, loaded[i] ? "NO HISTORY" : "READING HISTORY", x, cy0 + ch / 2f, 11f, false, SUB, Paint.Align.LEFT);
                continue;
            }
            cv.save();
            cv.clipRect(x - 6f, cy0 - 8f, x + (cw + 6f) * g, cy0 + ch + 8f);
            s.draw(cv, p, x, cy0, cw - 5f, ch, lo, hi, c(out ? accent : INK));
            cv.restore();
            float ly = 284f + off;
            text(cv, "LOW", x, ly, 12f, false, SUB, Paint.Align.LEFT);
            text(cv, deg(s.min), x + 36f, ly, 14f, true, INK, Paint.Align.LEFT);
            text(cv, deg(s.max), x + cw, ly, 14f, true, INK, Paint.Align.RIGHT);
            text(cv, "HIGH", x + cw - width(deg(s.max), 14f, true) - 8f, ly, 12f, false, SUB, Paint.Align.RIGHT);
            if (i == 0) {
                text(cv, "24H AGO", x, 308f + off, 11f, false, SUB, Paint.Align.LEFT);
                text(cv, "NOW", x + cw, 308f + off, 11f, false, SUB, Paint.Align.RIGHT);
            }
        }
        return false;
    }
}
