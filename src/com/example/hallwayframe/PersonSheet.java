package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * One person's comings and goings: the last 24 hours as a bar (filled while home) with its totals, the past
 * week as one thin bar per day, and the most recent arrivals and departures. History comes from Home
 * Assistant's recorder, starting at midnight six days ago ({@link #historyStart}).
 */
public class PersonSheet extends Sheet {

    private static final long HOUR = 3600000L, DAY = 24L * HOUR;
    private static final int DAYS = 7;

    private String name = "";
    private int accent = 0xFFF2567C;
    private long[] times = null;        // state-change times (ms), oldest first; times[0] is the start of the query window
    private String[] states = null;
    private boolean failed = false;
    private final SimpleDateFormat clock = new SimpleDateFormat("h:mma", Locale.US);
    private final SimpleDateFormat day = new SimpleDateFormat("EEE", Locale.US);

    public PersonSheet(Context c, Host h) { super(c, h); }

    /** Where the history this sheet draws begins: midnight, six days before today. */
    public static long historyStart(long now) { return midnight(now) - (DAYS - 1) * DAY; }

    private static long midnight(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public void open(String person, int accentColor) {
        name = person; accent = accentColor; times = null; states = null; failed = false;
        begin();
    }

    public void setHistory(long[] t, String[] s) {
        if (t == null || t.length == 0) failed = true; else { times = t; states = s; }
        if (Anon.on && states != null) {                                  // demo: home or away, never where
            states = states.clone();
            for (int i = 0; i < states.length; i++) if (!home(states[i])) states[i] = "not_home";
        }
        begin();
    }

    private static boolean home(String s) { return "home".equals(s); }

    private static String dur(long ms) {
        long m = ms / 60000;
        if (m < 60) return m + "M";
        return (m / 60) + "H" + (m % 60 == 0 ? "" : " " + (m % 60 < 10 ? "0" : "") + (m % 60) + "M");
    }

    private String when(long t, long now) {
        return (midnight(t) == midnight(now) ? "" : day.format(new Date(t)).toUpperCase(Locale.US) + " ") + clock.format(new Date(t));
    }

    private static String place(String s) {
        return s == null ? "" : s.replace('_', ' ').toUpperCase(Locale.US);
    }

    /** A rounded track from xa to xb with the stretches spent at home between t0 and t1 filled in; returns the time at home. */
    private long bar(Canvas cv, float xa, float xb, float top, float bh, long t0, long t1, long now, float reveal) {
        long homeMs = 0;
        float r = bh / 2f, xr = xa + (xb - xa) * reveal;
        cv.save();
        cv.clipRect(xa, top, xr, top + bh);
        p.setColor(c(TRACK)); cv.drawRoundRect(xa, top, xb, top + bh, r, r, p);
        p.setColor(c(accent));
        int n = times.length;
        for (int i = 0; i < n; i++) {
            long a = Math.max(times[i], t0), b = Math.min(i + 1 < n ? times[i + 1] : now, Math.min(t1, now));
            if (b <= a || !home(states[i])) continue;
            homeMs += b - a;
            float fa = xa + (xb - xa) * (a - t0) / (float) (t1 - t0), fb = xa + (xb - xa) * (b - t0) / (float) (t1 - t0);
            cv.save(); cv.clipRect(fa, top, Math.max(fb, fa + 1.5f), top + bh);
            cv.drawRoundRect(xa, top, xb, top + bh, r, r, p);
            cv.restore();
        }
        cv.restore();
        return homeMs;
    }

    @Override
    protected boolean drawBody(Canvas cv, float dt) {
        float w = getWidth(), x1 = w - X0;
        long now = System.currentTimeMillis();
        float off = stage(0);
        text(cv, name, X0, 56f + off, 22f, true, INK, Paint.Align.LEFT);
        float tx0 = X0 + width(name, 22f, true) + 18f;
        if (times == null) {
            text(cv, failed ? "NO HISTORY AVAILABLE" : "READING HISTORY", tx0, 56f + off, 12f, false, SUB, Paint.Align.LEFT);
            return false;
        }
        int n = times.length;
        String cur = states[n - 1];
        String since = n > 1 ? "SINCE " + when(times[n - 1], now) + " · " + dur(now - times[n - 1]) : "ALL WEEK";
        text(cv, (home(cur) ? "HOME" : "not_home".equals(cur) ? "AWAY" : "AT " + place(cur)) + " · " + since,
                tx0, 56f + off, 12f, false, home(cur) ? INK : SUB, Paint.Align.LEFT);
        float g = grow();

        // ---- last 24 hours: one wide bar, its totals on the line above ----
        off = stage(1);
        float top = 100f + off, bh = 26f, bot = top + bh;
        long start = now - DAY;
        int trips = 0;
        for (int i = 1; i < n; i++) if (times[i] > start && !home(states[i]) && home(states[i - 1])) trips++;
        long homeMs = bar(cv, X0, x1, top, bh, start, now, now, g);
        text(cv, "LAST 24 HOURS", X0, top - 10f, 12f, false, SUB, Paint.Align.LEFT);
        String[] lab = {"WENT OUT", "AWAY", "HOME"}, val = {trips + (trips == 1 ? " TIME" : " TIMES"), dur(Math.max(0, DAY - homeMs)), dur(homeMs)};
        float sx = x1;
        for (int k = 0; k < 3; k++) {                                  // right-aligned: label then value, value bold
            text(cv, val[k], sx, top - 10f, 13f, true, INK, Paint.Align.RIGHT);
            sx -= width(val[k], 13f, true) + 8f;
            text(cv, lab[k], sx, top - 10f, 12f, false, SUB, Paint.Align.RIGHT);
            sx -= width(lab[k], 12f, false) + 26f;
        }
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(start);
        cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
        cal.add(Calendar.HOUR_OF_DAY, 1);
        while (cal.get(Calendar.HOUR_OF_DAY) % 3 != 0) cal.add(Calendar.HOUR_OF_DAY, 1);
        float xr = X0 + (x1 - X0) * g;
        for (; cal.getTimeInMillis() < now - 2 * HOUR; cal.add(Calendar.HOUR_OF_DAY, 3)) {
            float x = X0 + (x1 - X0) * (cal.getTimeInMillis() - start) / (float) DAY;
            if (x > xr || x < X0 + 20f) continue;
            p.setColor(c(BG)); cv.drawRect(x - 0.75f, top, x + 0.75f, bot, p);
            text(cv, SkyView.hourLabel(cal.get(Calendar.HOUR_OF_DAY), false), x, bot + 17f, 11f, false, SUB, Paint.Align.CENTER);
        }
        if (g >= 1f) text(cv, "NOW", x1, bot + 17f, 11f, false, SUB, Paint.Align.RIGHT);

        // ---- the week: a thin bar per day, midnight to midnight, today last ----
        off = stage(2);
        float wl = X0 + 54f, wr = w * 0.50f, wy = 196f, step = 17f;
        text(cv, "THE WEEK", X0, 176f + off, 12f, false, SUB, Paint.Align.LEFT);
        long today = midnight(now);
        for (int d = 0; d < DAYS; d++) {
            off = stage(3 + d);
            long t0 = today - (DAYS - 1 - d) * DAY, t1 = t0 + DAY;
            boolean isToday = d == DAYS - 1;
            float cy = wy + d * step + off;
            text(cv, isToday ? "TODAY" : day.format(new Date(t0)).toUpperCase(Locale.US), X0, base(cy, 11f), 11f, isToday, isToday ? INK : SUB, Paint.Align.LEFT);
            bar(cv, wl, wr, cy - 5f, 10f, t0, t1, now, g);
            p.setColor(c(BG));
            for (int q = 1; q < 4; q++) { float x = wl + (wr - wl) * q / 4f; cv.drawRect(x - 0.75f, cy - 5f, x + 0.75f, cy + 5f, p); }   // 6am, noon, 6pm
            if (isToday) {                                                 // the part of today still to come is not track, it is nothing yet
                float nx = wl + (wr - wl) * (now - t0) / (float) DAY;
                cv.drawRect(Math.min(wr, nx + 1f), cy - 6f, wr + 1f, cy + 6f, p);
                p.setColor(c(INK)); cv.drawRect(nx - 0.75f, cy - 8f, nx + 0.75f, cy + 8f, p);
            }
        }
        off = stage(3 + DAYS);
        String[] hrs = {"12A", "6A", "12P", "6P", "12A"};
        for (int q = 0; q < 5; q++)
            text(cv, hrs[q], wl + (wr - wl) * q / 4f, wy + (DAYS - 1) * step + 21f + off, 10.5f, false, Skin.alpha(SUB, 0.8f),
                    q == 0 ? Paint.Align.LEFT : q == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);

        // ---- recent arrivals and departures, newest first ----
        off = stage(2);
        float rx = w * 0.56f;
        text(cv, "RECENT", rx, 176f + off, 12f, false, SUB, Paint.Align.LEFT);
        int shown = 0;
        for (int i = n - 1; i >= 1 && shown < 6; i--) {
            String s = states[i], prev = states[i - 1];
            if (s.equals(prev)) continue;
            String what = home(s) ? "ARRIVED HOME" : "not_home".equals(s) ? (home(prev) ? "LEFT HOME" : "LEFT " + place(prev)) : "ARRIVED " + place(s);
            off = stage(3 + shown);
            float y = base(wy + shown * 21.6f, 13f) + off;
            text(cv, when(times[i], now), rx, y, 13f, shown == 0, shown == 0 ? INK : SUB, Paint.Align.LEFT);
            text(cv, clip(what, x1 - rx - 132f, 13f, shown == 0), rx + 132f, y, 13f, shown == 0, INK, Paint.Align.LEFT);
            shown++;
        }
        if (shown == 0) { off = stage(3); text(cv, "NO COMINGS OR GOINGS THIS WEEK", rx, base(wy, 13f) + off, 13f, false, SUB, Paint.Align.LEFT); }
        return false;
    }
}
