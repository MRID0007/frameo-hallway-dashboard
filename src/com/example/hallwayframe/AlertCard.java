package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The alert on the poster. Two forms, both flat panels in the warning system's colours:
 *  - a card in the empty corner under the date (Advice, Watch and Act, and anything nearby), leaving the weather in view;
 *  - for an Emergency Warning, the whole poster, in red, with what to do.
 * Tapping either opens the alert sheet.
 */
final class AlertCard extends View {
    static final float W = 206f, H = 126f;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Typeface monoR, monoB;
    private final Path tri = new Path();
    private Alerts.Alert a;
    private int more, ink = 0xFF000000;
    private boolean full;

    AlertCard(Context c) {
        super(c);
        monoR = Fonts.regular(c); monoB = Fonts.bold(c);
        tx.setLetterSpacing(0.04f); tx.setHinting(Paint.HINTING_OFF);
    }

    /** @param ink the poster's ink, for the outlined form a nearby alert takes */
    void set(Alerts.Alert alert, int others, boolean fullPoster, int ink) {
        a = alert; more = others; full = fullPoster; this.ink = ink;
        invalidate();
    }

    boolean isFull() { return full; }

    @Override
    protected void onDraw(Canvas cv) {
        if (a == null) return;
        if (full) drawFull(cv); else drawCard(cv);
    }

    // ---------------------------------------------------------------- the card

    private void drawCard(Canvas cv) {
        float w = getWidth(), h = getHeight(), pad = 13f;
        boolean near = a.near;
        int bg = Alerts.color(a.level), fg = near ? ink : Alerts.inkOn(a.level);
        p.setStyle(Paint.Style.FILL);
        if (near) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.6f); p.setColor(Skin.alpha(ink, 0.55f));
            cv.drawRoundRect(0.8f, 0.8f, w - 0.8f, h - 0.8f, 14f, 14f, p);
            p.setStyle(Paint.Style.FILL);
        } else {
            p.setColor(bg); cv.drawRoundRect(0f, 0f, w, h, 14f, 14f, p);
        }
        // the warning triangle, then the level
        triangle(cv, pad, pad + 1f, 15f, near ? bg : fg, near ? 0xFF17130C : bg, near);
        String lvl = (near ? "NEARBY · " : "") + Alerts.LEVEL_NAME[a.level];
        text(cv, clip(lvl, w - pad * 2 - 22f, 10.5f, true), pad + 22f, pad + 12f, 10.5f, true, fg);
        // what it is
        List<String> t = wrap(a.title, w - pad * 2, 15f, true, 2);
        float y = pad + 36f;
        for (String s : t) { text(cv, s, pad, y, 15f, true, fg); y += 18f; }
        String sub = a.what.length() > 0 && !a.kind.equals("flood") ? a.what : a.where;
        for (String s : wrap(sub.toUpperCase(Locale.US), w - pad * 2, 10f, false, t.size() > 1 ? 1 : 2)) { text(cv, s, pad, y + 1f, 10f, false, fg); y += 13f; }
        // until when, and how many more
        String foot = a.until > 0 ? "UNTIL " + when(a.until) : "";
        if (more > 0) {
            String m = "+" + more + " MORE";
            text(cv, m, w - pad - width(m, 10f, true), h - pad + 1f, 10f, true, fg);
            foot = clip(foot, w - pad * 3 - width(m, 10f, true), 10f, true);
        }
        if (foot.length() > 0) text(cv, foot, pad, h - pad + 1f, 10f, true, fg);
    }

    // ---------------------------------------------------------------- the whole poster

    private void drawFull(Canvas cv) {
        float w = getWidth(), h = getHeight(), x0 = 44f;
        int bg = Alerts.color(a.level), fg = Alerts.inkOn(a.level);
        cv.drawColor(bg);
        triangle(cv, x0, 30f, 26f, fg, bg, false);
        text(cv, Alerts.LEVEL_NAME[a.level], x0 + 38f, 50f, 15f, true, fg);
        String clock = new SimpleDateFormat("h:mm a", Locale.US).format(new Date()).toUpperCase(Locale.US);
        text(cv, clock, w - 44f - width(clock, 15f, true), 50f, 15f, true, fg);
        float colW = w * 0.56f - x0;
        float y = 104f;
        for (String s : wrap(a.title, colW, 36f, true, 2)) { text(cv, s, x0 - 2f, y, 36f, true, fg); y += 40f; }
        y += 4f;
        for (String s : wrap(a.what, colW, 16f, false, 2)) { text(cv, s, x0, y, 16f, false, fg); y += 21f; }
        y += 6f;
        for (String s : wrap(a.where.toUpperCase(Locale.US), colW, 12f, true, 2)) { text(cv, s, x0, y, 12f, true, fg); y += 16f; }
        // what to do
        float ax = w * 0.60f, aw = w - 44f - ax, ay = 98f;
        for (int i = 0; i < a.advice.length && i < 4 && ay < h - 50f; i++) {
            List<String> l = wrap(a.advice[i], aw - 16f, 12.5f, false, 3);
            p.setColor(fg); cv.drawCircle(ax + 3f, ay - 4f, 2.6f, p);
            for (String s : l) { if (ay > h - 46f) break; text(cv, s, ax + 16f, ay, 12.5f, false, fg); ay += 16f; }
            ay += 7f;
        }
        String foot = "TAP FOR DETAILS" + (a.src.length() > 0 ? " · " + a.src.toUpperCase(Locale.US) : "") + (a.until > 0 ? " · UNTIL " + when(a.until) : "")
                + (more > 0 ? " · +" + more + " MORE" : "");
        text(cv, clip(foot, w - 88f, 11f, true), x0, h - 22f, 11f, true, fg);
    }

    // ---------------------------------------------------------------- helpers

    private void triangle(Canvas cv, float x, float y, float s, int fill, int mark, boolean outline) {
        tri.reset();
        tri.moveTo(x + s / 2f, y); tri.lineTo(x + s, y + s * 0.88f); tri.lineTo(x, y + s * 0.88f); tri.close();
        p.setStyle(Paint.Style.FILL); p.setColor(fill); cv.drawPath(tri, p);
        if (outline) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1f); p.setColor(0x40000000); cv.drawPath(tri, p); p.setStyle(Paint.Style.FILL); }
        p.setColor(mark);
        float cx = x + s / 2f, bw = Math.max(1.6f, s * 0.11f);
        cv.drawRect(cx - bw / 2f, y + s * 0.30f, cx + bw / 2f, y + s * 0.60f, p);
        cv.drawRect(cx - bw / 2f, y + s * 0.67f, cx + bw / 2f, y + s * 0.67f + bw, p);
    }

    static String when(long t) {
        Date d = new Date(t), now = new Date();
        boolean today = new SimpleDateFormat("yyyyMMdd", Locale.US).format(d).equals(new SimpleDateFormat("yyyyMMdd", Locale.US).format(now));
        String hm = new SimpleDateFormat("h:mm", Locale.US).format(d).replace(":00", "") + new SimpleDateFormat("a", Locale.US).format(d);
        return (hm + (today ? "" : " " + new SimpleDateFormat("EEE", Locale.US).format(d))).toUpperCase(Locale.US);
    }

    private void text(Canvas cv, String s, float x, float y, float size, boolean bold, int col) {
        tx.setTypeface(bold ? monoB : monoR); tx.setTextSize(size); tx.setColor(col); tx.setTextAlign(Paint.Align.LEFT);
        cv.drawText(s, x, y, tx);
    }

    private float width(String s, float size, boolean bold) {
        tx.setTypeface(bold ? monoB : monoR); tx.setTextSize(size);
        return tx.measureText(s);
    }

    private String clip(String s, float maxW, float size, boolean bold) {
        if (width(s, size, bold) <= maxW) return s;
        int n = s.length();
        while (n > 1 && width(s.substring(0, n) + "…", size, bold) > maxW) n--;
        return s.substring(0, n).trim() + "…";
    }

    /** Words onto at most maxLines lines; if they do not all fit, the last line ends in an ellipsis. */
    private List<String> wrap(String s, float maxW, float size, boolean bold, int maxLines) {
        List<String> out = new ArrayList<String>();
        String[] words = s == null || s.trim().length() == 0 ? new String[0] : s.trim().split("\\s+");
        int i = 0;
        while (i < words.length && out.size() < maxLines) {
            StringBuilder line = new StringBuilder(words[i++]);
            while (i < words.length && width(line + " " + words[i], size, bold) <= maxW) line.append(' ').append(words[i++]);
            out.add(line.toString());
        }
        if (i < words.length && !out.isEmpty()) {                     // more than fits: end the last line with an ellipsis
            StringBuilder rest = new StringBuilder(out.get(out.size() - 1));
            for (int k = i; k < words.length && rest.length() < 200; k++) rest.append(' ').append(words[k]);
            out.set(out.size() - 1, clip(rest.toString(), maxW, size, bold));
        }
        for (int k = 0; k < out.size(); k++) out.set(k, clip(out.get(k), maxW, size, bold));
        return out;
    }
}
