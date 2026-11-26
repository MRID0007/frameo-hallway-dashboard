package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The week ahead, opened by tapping the clock/date: seven day columns, each event a card with a
 * stripe in its calendar's colour, its time range and title. Today is picked out in the accent;
 * the event happening now is filled solid; finished ones fade back.
 *
 * Events come from whichever calendars Home Assistant exposes, so the Google account lives in
 * Home Assistant, not on the frame.
 */
public class CalendarSheet extends Sheet {

    /** One calendar event. allDay events carry local-midnight start/end. */
    public static final class Event {
        public long start, end;
        public boolean allDay;
        public String title = "", where = "";
        public int cal = 0;          // which calendar it came from (index into the names passed to setEvents)
    }

    private static final int DAYS = 7;
    private static final int[] CAL_COLORS = {0xFF34ACE1, 0xFFFF8200, 0xFF35D07F, 0xFFB974F2, 0xFFFFD43B, 0xFFFF4F9A};
    private static final float HEAD_Y = 84f, CARDS_Y = 126f, BOTTOM = 322f, GAP = 10f, CARD_GAP = 6f, PAD = 11f;

    private List<Event> events = null;
    private String[] calNames = {};
    private String problem = null;            // shown instead of events (no calendar connected, fetch failed)
    private String[] help = {};
    private int accent = 0xFFF2567C;
    private final SimpleDateFormat dayName = new SimpleDateFormat("EEE", Locale.US);
    private final SimpleDateFormat dayFull = new SimpleDateFormat("EEE d MMM", Locale.US);
    private final Calendar cal = Calendar.getInstance();

    public CalendarSheet(Context c, Host h) { super(c, h); }

    public void open(int accentColor) { accent = accentColor; events = null; problem = null; begin(); }

    public void setEvents(List<Event> list, String[] calendarNames) { events = list; calNames = calendarNames; problem = null; begin(); }

    public void setProblem(String headline, String[] helpLines) { problem = headline; help = helpLines; events = null; begin(); }

    private static long dayStart(long t, int plusDays) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.DAY_OF_YEAR, plusDays);
        return c.getTimeInMillis();
    }

    /** "9AM", "12:30PM" — minutes only when they matter. */
    private String hm(long t) {
        cal.setTimeInMillis(t);
        int h = cal.get(Calendar.HOUR_OF_DAY), m = cal.get(Calendar.MINUTE), h12 = h % 12 == 0 ? 12 : h % 12;
        return h12 + (m == 0 ? "" : ":" + (m < 10 ? "0" : "") + m) + (h < 12 ? "AM" : "PM");
    }

    /** Shorten s with an ellipsis so it fits maxW at the given size. */
    private String fit(String s, float maxW, float size, boolean bold) {
        if (width(s, size, bold) <= maxW) return s;
        int n = s.length();
        while (n > 1 && width(s.substring(0, n) + "…", size, bold) > maxW) n--;
        return s.substring(0, n).trim() + "…";
    }

    /** Wrap a title onto at most two lines of maxW (the second is ellipsised if it still overflows). */
    private String[] wrap(String s, float maxW, float size) {
        if (width(s, size, true) <= maxW) return new String[]{s};
        String[] words = s.split(" ");
        String a = "";
        int i = 0;
        for (; i < words.length; i++) {
            String t = a.length() == 0 ? words[i] : a + " " + words[i];
            if (width(t, size, true) > maxW) break;
            a = t;
        }
        if (a.length() == 0) return new String[]{fit(s, maxW, size, true)};        // one long word
        StringBuilder b = new StringBuilder();
        for (; i < words.length; i++) { if (b.length() > 0) b.append(' '); b.append(words[i]); }
        return new String[]{a, fit(b.toString(), maxW, size, true)};
    }

    @Override
    protected boolean drawBody(Canvas cv, float dt) {
        float w = getWidth();
        long now = System.currentTimeMillis();
        float off = stage(0);
        text(cv, "CALENDAR", X0, 56f + off, 22f, true, INK, Paint.Align.LEFT);
        float hx = X0 + width("CALENDAR", 22f, true) + 18f;
        if (problem != null) {
            text(cv, dayFull.format(new Date(now)).toUpperCase(Locale.US), hx, 56f + off, 12f, false, SUB, Paint.Align.LEFT);
            off = stage(1);
            text(cv, problem, X0, 124f + off, 17f, true, INK, Paint.Align.LEFT);
            for (int i = 0; i < help.length; i++) {
                off = stage(2 + i);
                text(cv, help[i], X0, 160f + i * 26f + off, 13f, false, SUB, Paint.Align.LEFT);
            }
            return false;
        }
        if (events == null) { text(cv, "READING CALENDAR", hx, 56f + off, 12f, false, SUB, Paint.Align.LEFT); return false; }

        // legend: one dot per calendar
        for (int i = 0; i < calNames.length && calNames.length > 1; i++) {
            p.setColor(c(CAL_COLORS[i % CAL_COLORS.length])); cv.drawCircle(hx + 4f, 51.5f + off, 4f, p);
            text(cv, calNames[i], hx + 14f, 56f + off, 11f, false, SUB, Paint.Align.LEFT);
            hx += 14f + width(calNames[i], 11f, false) + 18f;
        }

        float cw = (w - 2 * X0 - GAP * (DAYS - 1)) / DAYS, tw = cw - PAD - 9f;
        for (int d = 0; d < DAYS; d++) {
            float x = X0 + d * (cw + GAP);
            long from = dayStart(now, d), to = dayStart(now, d + 1);
            off = stage(1 + d);
            boolean today = d == 0;

            // day header: weekday over the date, today in the accent
            cal.setTimeInMillis(from);
            text(cv, today ? "TODAY" : dayName.format(new Date(from)).toUpperCase(Locale.US), x, HEAD_Y + off, 11f, today, today ? accent : SUB, Paint.Align.LEFT);
            text(cv, String.valueOf(cal.get(Calendar.DAY_OF_MONTH)), x - 1f, HEAD_Y + 26f + off, 22f, true, today ? accent : INK, Paint.Align.LEFT);
            p.setColor(c(today ? accent : TRACK));
            cv.drawRoundRect(x, HEAD_Y + 33f + off, x + cw, HEAD_Y + (today ? 35.5f : 34.5f) + off, 1.2f, 1.2f, p);

            ArrayList<Event> in = new ArrayList<Event>();
            for (Event e : events) if (e.start < to && e.end > from) in.add(e);
            float y = CARDS_Y + off;
            int drawn = 0;
            for (int k = 0; k < in.size(); k++) {
                Event e = in.get(k);
                String[] lines = wrap(e.title.toUpperCase(Locale.US), tw, 12f);
                String place = e.where == null ? "" : e.where.trim().toUpperCase(Locale.US);
                int comma = place.indexOf(',');
                if (comma > 0) place = place.substring(0, comma);                 // the venue, not its whole street address
                boolean showPlace = place.length() > 0 && lines.length == 1;
                float ch = 14f + 15f + lines.length * 15f + (showPlace ? 14f : 0f) + 6f;
                boolean more = k < in.size() - 1;
                if (y - off + ch > BOTTOM - (more ? 18f : 0f)) break;              // keep room for "+N MORE"
                boolean over = e.end <= now, live = e.start <= now && e.end > now && !e.allDay;
                int calCol = CAL_COLORS[e.cal % CAL_COLORS.length];
                // card: panel-grey slab with the calendar's colour down its leading edge (solid colour while it is on now)
                p.setColor(c(live ? calCol : over ? Skin.alpha(TRACK, 0.55f) : TRACK));
                cv.drawRoundRect(x, y, x + cw, y + ch, 9f, 9f, p);
                if (!live) {
                    cv.save(); cv.clipRect(x, y, x + 5f, y + ch);
                    p.setColor(c(Skin.alpha(calCol, over ? 0.45f : 1f))); cv.drawRoundRect(x, y, x + cw, y + ch, 9f, 9f, p);
                    cv.restore();
                }
                String when = e.allDay ? "ALL DAY"
                        : (e.start < from ? "…" : hm(e.start)) + "–" + (e.end > to ? "…" : hm(e.end));
                int tCol = live ? 0xFFFFFFFF : over ? SUB : INK, sCol = live ? Skin.alpha(0xFFFFFFFF, 0.85f) : over ? Skin.alpha(SUB, 0.7f) : SUB;
                text(cv, fit(when, tw, 11f, false), x + PAD, y + 17f, 11f, false, sCol, Paint.Align.LEFT);
                for (int l = 0; l < lines.length; l++) text(cv, lines[l], x + PAD, y + 34f + l * 15f, 12f, true, tCol, Paint.Align.LEFT);
                if (showPlace) text(cv, fit(place, tw, 10.5f, false), x + PAD, y + 48f, 10.5f, false, sCol, Paint.Align.LEFT);
                y += ch + CARD_GAP; drawn++;
            }
            if (in.isEmpty()) text(cv, today ? "NOTHING ON" : "–", x, CARDS_Y + 16f + off, 11f, false, Skin.alpha(SUB, 0.7f), Paint.Align.LEFT);
            else if (drawn < in.size()) text(cv, "+" + (in.size() - drawn) + " MORE", x, y + 11f, 11f, false, SUB, Paint.Align.LEFT);
        }
        return false;
    }
}
