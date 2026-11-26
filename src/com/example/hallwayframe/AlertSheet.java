package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Every current alert for home (tap one on the left to read it on the right: what, where, until when, and what the
 * agency says to do), then the fire danger for the next days and the air quality.
 */
public class AlertSheet extends Sheet {
    /** Australian Fire Danger Rating colours. */
    private static int fdrColor(String r) {
        if ("MODERATE".equals(r)) return 0xFF64BF30;
        if ("HIGH".equals(r)) return 0xFFFFE000;
        if ("EXTREME".equals(r)) return 0xFFF47E21;
        if ("CATASTROPHIC".equals(r)) return 0xFFAD1F23;
        return 0;
    }

    private Alerts alerts;
    private int sel = 0;
    private final float LIST_X1 = 392f, ROW_Y0 = 86f, ROW_H = 60f;

    public AlertSheet(Context c, Host h) { super(c, h); }

    public void open(Alerts a) { alerts = a; sel = 0; begin(); }

    public void refresh() { sel = 0; invalidate(); }                 // the list has changed: back to the most serious

    @Override
    protected boolean drawBody(Canvas cv, float dt) {
        if (alerts == null) return false;
        float w = getWidth();
        float off = stage(0);
        text(cv, "ALERTS", X0, 56f + off, 22f, true, INK, Paint.Align.LEFT);
        String sub = "FOR HOME · BUREAU OF METEOROLOGY, VICEMERGENCY, CFA" + (alerts.airStatus.equals("no key") ? "" : ", EPA");
        text(cv, clip(sub, w - X0 * 2 - 140f - width("ALERTS", 22f, true) - 18f, 12f, false), X0 + width("ALERTS", 22f, true) + 18f, 56f + off, 12f, false, SUB, Paint.Align.LEFT);
        List<Alerts.Alert> list = alerts.list;
        if (!alerts.known) {
            off = stage(1);
            text(cv, "NO WORD FROM THE ALERT SERVICE YET", X0, 120f + off, 15f, true, INK, Paint.Align.LEFT);
            text(cv, "THE HOME SERVER SENDS ALERTS THROUGH HOME ASSISTANT ONCE A MINUTE", X0, 144f + off, 11f, false, SUB, Paint.Align.LEFT);
        } else if (list.isEmpty()) {
            off = stage(1);
            text(cv, "NO WARNINGS FOR HOME", X0, 124f + off, 22f, true, INK, Paint.Align.LEFT);
            text(cv, "NOTHING FROM THE BUREAU, VICEMERGENCY OR CFA APPLIES HERE RIGHT NOW", X0, 150f + off, 11f, false, SUB, Paint.Align.LEFT);
        } else {
            // the list
            int n = Math.min(3, list.size());
            for (int i = 0; i < n; i++) {
                Alerts.Alert a = list.get(i);
                off = stage(1 + i);
                float y = ROW_Y0 + i * ROW_H + off;
                boolean on = i == sel;
                if (on) { p.setColor(c(TRACK)); cv.drawRoundRect(X0 - 12f, y - 4f, LIST_X1, y + ROW_H - 10f, 12f, 12f, p); }
                p.setColor(c(a.near ? Skin.alpha(Alerts.color(a.level), 0.45f) : Alerts.color(a.level)));
                cv.drawRoundRect(X0 - 2f, y + 2f, X0 + 4f, y + ROW_H - 16f, 3f, 3f, p);
                text(cv, (a.near ? "NEARBY · " : "") + Alerts.LEVEL_NAME[a.level], X0 + 16f, y + 14f, 10.5f, true, a.near ? SUB : Alerts.color(a.level), Paint.Align.LEFT);
                text(cv, clip(a.title, LIST_X1 - X0 - 28f, 15f, true), X0 + 16f, y + 33f, 15f, true, INK, Paint.Align.LEFT);
                text(cv, clip(a.where.toUpperCase(Locale.US), LIST_X1 - X0 - 28f, 10.5f, false), X0 + 16f, y + 47f, 10.5f, false, SUB, Paint.Align.LEFT);
            }
            if (list.size() > 3) text(cv, "+" + (list.size() - 3) + " MORE", LIST_X1 - 14f, ROW_Y0 + 2 * ROW_H + 14f + stage(3), 10.5f, true, SUB, Paint.Align.RIGHT);
            // the chosen one
            Alerts.Alert a = list.get(Math.min(sel, list.size() - 1));
            off = stage(2);
            float x = LIST_X1 + 34f, cw = w - X0 - x, y = 100f + off;
            for (String s : wrap(a.what.length() > 0 ? a.what : a.title, cw, 15f, true, 2)) { text(cv, s, x, y, 15f, true, INK, Paint.Align.LEFT); y += 19f; }
            String meta = a.where.toUpperCase(Locale.US) + (a.until > 0 ? " · UNTIL " + AlertCard.when(a.until) : "");
            for (String s : wrap(meta, cw, 10.5f, false, 2)) { text(cv, s, x, y, 10.5f, false, SUB, Paint.Align.LEFT); y += 14f; }
            y += 8f;
            for (int i = 0; i < a.advice.length && y < 250f; i++) {
                List<String> l = wrap(a.advice[i], cw - 16f, 11.5f, false, 2);
                p.setColor(c(SUB)); cv.drawCircle(x + 3f, y - 4f, 2.2f, p);
                for (String s : l) { if (y > 256f) break; text(cv, s, x + 14f, y, 11.5f, false, INK, Paint.Align.LEFT); y += 15f; }
                y += 4f;
            }
            String src = (a.src.length() > 0 ? "FROM " + a.src.toUpperCase(Locale.US) : "") + (a.issued > 0 ? " · ISSUED " + AlertCard.when(a.issued) : "");
            text(cv, clip(src, cw, 10f, false), x, 268f + off, 10f, false, SUB, Paint.Align.LEFT);
        }
        // fire danger for the next days, and the air
        off = stage(5);
        float by = 300f + off;
        text(cv, "FIRE DANGER", X0, by, 10.5f, false, SUB, Paint.Align.LEFT);
        float fx = X0 + 108f;
        SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd", Locale.US), out = new SimpleDateFormat("EEE", Locale.US);
        for (int i = 0; i < alerts.fire.size() && i < 4; i++) {
            Alerts.FireDay d = alerts.fire.get(i);
            String day;
            try { day = i == 0 ? "TODAY" : out.format(in.parse(d.date)).toUpperCase(Locale.US); } catch (Exception e) { day = d.date; }
            String r = d.rating.length() > 0 ? d.rating : "NO RATING";
            int col = fdrColor(d.rating);
            float cw = 30f + width(day, 10.5f, true) + width(r, 10.5f, false) + (d.tfb ? 40f : 0f);
            if (col != 0) { p.setColor(c(col)); cv.drawRoundRect(fx, by - 15f, fx + 8f, by + 5f, 3f, 3f, p); }
            else { p.setColor(c(TRACK)); cv.drawRoundRect(fx, by - 15f, fx + 8f, by + 5f, 3f, 3f, p); }
            text(cv, day, fx + 16f, by, 10.5f, true, INK, Paint.Align.LEFT);
            text(cv, r, fx + 22f + width(day, 10.5f, true), by, 10.5f, false, col != 0 ? INK : SUB, Paint.Align.LEFT);
            if (d.tfb) text(cv, "TFB", fx + 28f + width(day, 10.5f, true) + width(r, 10.5f, false), by, 10.5f, true, HOT, Paint.Align.LEFT);
            fx += cw + 14f;
        }
        if (alerts.fire.isEmpty()) text(cv, "NOT READ YET", fx, by, 10.5f, false, SUB, Paint.Align.LEFT);
        String air = !Double.isNaN(alerts.pm25) ? "AIR " + alerts.airAdvice.toUpperCase(Locale.US) + " · PM2.5 " + Math.round(alerts.pm25) + " · " + alerts.airSite.toUpperCase(Locale.US)
                : "";
        if (air.length() > 0) text(cv, clip(air, w - X0 - fx - 20f, 10.5f, false), w - X0, by, 10.5f, false, SUB, Paint.Align.RIGHT);
        return false;
    }

    @Override
    protected boolean touchBody(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP && alerts != null && e.getX() < LIST_X1) {
            int i = (int) ((e.getY() - ROW_Y0 + 4f) / ROW_H);
            if (i >= 0 && i < Math.min(3, alerts.list.size()) && i != sel) { sel = i; invalidate(); }
        }
        return true;
    }

    private List<String> wrap(String s, float maxW, float size, boolean bold, int maxLines) {
        List<String> out = new ArrayList<String>();
        String[] words = s == null || s.trim().length() == 0 ? new String[0] : s.trim().split("\\s+");
        int i = 0;
        while (i < words.length && out.size() < maxLines) {
            StringBuilder line = new StringBuilder(words[i++]);
            while (i < words.length && width(line + " " + words[i], size, bold) <= maxW) line.append(' ').append(words[i++]);
            out.add(line.toString());
        }
        if (i < words.length && !out.isEmpty()) {
            StringBuilder rest = new StringBuilder(out.get(out.size() - 1));
            for (int k = i; k < words.length && rest.length() < 200; k++) rest.append(' ').append(words[k]);
            out.set(out.size() - 1, clip(rest.toString(), maxW, size, bold));
        }
        for (int k = 0; k < out.size(); k++) out.set(k, clip(out.get(k), maxW, size, bold));
        return out;
    }
}
