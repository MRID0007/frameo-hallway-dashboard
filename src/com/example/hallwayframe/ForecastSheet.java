package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import java.util.Calendar;
import java.util.Locale;

/**
 * Forecast, opened by tapping the big temperature: the next 24 hours as a temperature curve with
 * the rain falling underneath it hour by hour, and the days ahead as a list (a small clay icon of
 * the weather, the condition in words, rain, high/low).
 */
public class ForecastSheet extends Sheet {

    private long[] hourAt = {};
    private float[] hourRain = {};
    private Spark curve;
    private float tMin, tMax;
    private String[] dayName = {}, dayIcon = {}, dayCond = {}, dayRain = {};
    private WxIcon icon;
    private int[] dayHi = {}, dayLo = {};
    private int accent = 0xFFF2567C;
    private final Calendar cal = Calendar.getInstance();

    public ForecastSheet(Context c, Host h) { super(c, h); }

    /**
     * hourAt/hourTemp/hourRain: one entry per hour from now; day*: one entry per day, today first
     * (dayIcon = Home Assistant's condition id, dayCond = the same in words).
     */
    public void open(long[] hourAt, float[] hourTemp, float[] hourRain, String[] dayName, String[] dayIcon, String[] dayCond,
                     int[] dayHi, int[] dayLo, String[] dayRain, int accentColor) {
        this.hourAt = hourAt; this.hourRain = hourRain;
        this.dayName = dayName; this.dayIcon = dayIcon; this.dayCond = dayCond; this.dayHi = dayHi; this.dayLo = dayLo; this.dayRain = dayRain;
        if (icon == null) icon = new WxIcon(getContext(), 27f, Sys.ss);
        accent = accentColor;
        curve = null; tMin = 0; tMax = 0;
        if (hourAt.length > 1) {
            String[] s = new String[hourTemp.length];
            tMin = Float.MAX_VALUE; tMax = -Float.MAX_VALUE;
            for (int i = 0; i < hourTemp.length; i++) { s[i] = String.valueOf(hourTemp[i]); tMin = Math.min(tMin, hourTemp[i]); tMax = Math.max(tMax, hourTemp[i]); }
            curve = Spark.from(hourAt, s, hourAt[0], hourAt[hourAt.length - 1]);
            if (curve != null) curve.endDot = false;
        }
        begin();
    }

    @Override
    protected boolean drawBody(Canvas cv, float dt) {
        float w = getWidth(), x1 = w - X0;
        float off = stage(0);
        text(cv, "FORECAST", X0, 56f + off, 22f, true, INK, Paint.Align.LEFT);
        text(cv, "NEXT " + Math.max(0, hourAt.length - 1) + " HOURS · THE DAYS AHEAD", X0 + width("FORECAST", 22f, true) + 18f, 56f + off, 12f, false, SUB, Paint.Align.LEFT);

        // ---- hours: temperature curve over rain bars ----
        float cx0 = X0, cx1 = w * 0.55f, cw = cx1 - cx0;
        off = stage(1);
        float cy0 = 112f + off, ch = 92f, ry = 252f + off, rh = 30f;
        int n = hourAt.length;
        if (curve == null) text(cv, "NO HOURLY FORECAST", cx0, cy0 + 30f, 13f, false, SUB, Paint.Align.LEFT);
        else {
            float g = grow(), lo = tMin - 1.2f, hi = tMax + 1.2f, span = hi - lo;
            text(cv, "TEMPERATURE", cx0, 94f + off, 12f, false, SUB, Paint.Align.LEFT);
            text(cv, "LOW " + Math.round(tMin) + "°  HIGH " + Math.round(tMax) + "°", cx1, 94f + off, 12f, false, SUB, Paint.Align.RIGHT);
            cv.save();
            cv.clipRect(cx0 - 6f, cy0 - 26f, cx0 + (cw + 8f) * g, ry + rh + 30f);
            curve.draw(cv, p, cx0, cy0, cw, ch, lo, hi, c(INK));
            float maxRain = 0.6f;
            for (float r : hourRain) maxRain = Math.max(maxRain, r);
            float cell = cw / Math.max(1, n - 1);
            for (int i = 0; i < n; i++) {
                float x = cx0 + i * cell;
                cal.setTimeInMillis(hourAt[i]);
                int hr = cal.get(Calendar.HOUR_OF_DAY);
                if (i % 3 == 0) {                                           // a reading on the curve every three hours
                    float vy = cy0 + ch - (curve.v[Math.min(curve.v.length - 1, Math.round(i / (float) Math.max(1, n - 1) * (curve.v.length - 1)))] - lo) / span * ch;
                    p.setColor(c(i == 0 ? accent : INK)); cv.drawCircle(x, vy, i == 0 ? 5f : 3.4f, p);
                    Paint.Align al = i == 0 ? Paint.Align.LEFT : i >= n - 1 ? Paint.Align.RIGHT : Paint.Align.CENTER;
                    text(cv, Math.round(curve.v[Math.min(curve.v.length - 1, Math.round(i / (float) Math.max(1, n - 1) * (curve.v.length - 1)))]) + "°", x, vy - 11f, 12f, true, i == 0 ? accent : INK, al);
                    text(cv, i == 0 ? "NOW" : SkyView.hourLabel(hr, false), x, ry + rh + 20f, 11f, false, SUB, al);
                }
                // rain: a bar per hour hanging under the baseline, taller = heavier
                float bw = Math.max(4f, cell * 0.56f), bx = Math.min(cx1 - bw, Math.max(cx0, x - bw / 2f));
                if (i < hourRain.length && hourRain[i] > 0.05f) {
                    float bh = Math.max(4f, hourRain[i] / maxRain * rh);
                    p.setColor(c(accent)); cv.drawRoundRect(bx, ry, bx + bw, ry + bh, 2.5f, 2.5f, p);
                } else { p.setColor(c(TRACK)); cv.drawRect(bx, ry, bx + bw, ry + 2f, p); }
            }
            cv.restore();
            text(cv, "RAIN", cx0, ry - 9f, 12f, false, SUB, Paint.Align.LEFT);
            float total = 0; for (float r : hourRain) total += r;
            text(cv, total < 0.05f ? "NONE EXPECTED" : (Math.round(total * 10) / 10f) + "MM IN " + Math.max(0, n - 1) + "H", cx1, ry - 9f, 12f, false, total < 0.05f ? SUB : accent, Paint.Align.RIGHT);
        }

        // ---- days ----
        float dx0 = w * 0.60f;
        off = stage(2);
        text(cv, "DAYS", dx0, 94f + off, 12f, false, SUB, Paint.Align.LEFT);
        for (int i = 0; i < dayName.length && i < 6; i++) {
            off = stage(3 + i);
            float y = 124f + i * 34f + off;
            boolean today = i == 0;
            text(cv, dayName[i], dx0, y, 13f, today, today ? accent : INK, Paint.Align.LEFT);
            String hl = "↑" + dayHi[i] + " ↓" + dayLo[i];
            text(cv, hl, x1, y, 14f, true, INK, Paint.Align.RIGHT);
            float rx = x1 - 96f;
            if (dayRain[i] != null) text(cv, dayRain[i], rx, y, 12f, false, accent, Paint.Align.RIGHT);
            if (icon != null && i < dayIcon.length) icon.draw(cv, dayIcon[i], dx0 + 74f, y - 5f, am);
            text(cv, clip(dayCond[i], rx - (dayRain[i] != null ? 50f : 0f) - (dx0 + 100f), 13f, false), dx0 + 100f, y, 13f, false, SUB, Paint.Align.LEFT);
            if (i < dayName.length - 1 && i < 5) { p.setColor(c(TRACK)); cv.drawRect(dx0, y + 11f, x1, y + 12.2f, p); }
        }
        return false;
    }
}
