package com.example.hallwayframe;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Warnings that matter at home, read from Home Assistant's `sensor.home_alerts`. The home server builds that sensor
 * (`server/alerts/frame_alerts.py`) from the Bureau of Meteorology, VicEmergency, CFA and EPA AirWatch, keeping only
 * what applies to the house, so the frame only has to show and announce it.
 *
 * Levels follow the Australian Warning System: 1 Advice (yellow), 2 Watch and Act (orange), 3 Emergency Warning (red).
 * An alert marked `near` is for somewhere close by (or for only part of the district): shown, never announced.
 *
 * Preview (`adb shell setprop debug.frame.alert "<level> <kind> <TITLE>|<what>|<where>"`, '' to clear) stands one
 * made-up alert in front of the real ones, e.g. `"3 fire BUSHFIRE|Take shelter now|Your area"`.
 */
final class Alerts {
    /** AWS colours, as the agencies print them. */
    static final int ADVICE = 0xFFFFD23F, WATCH = 0xFFFF7A00, EMERGENCY = 0xFFD7192D;
    static final String[] LEVEL_NAME = {"", "ADVICE", "WATCH AND ACT", "EMERGENCY WARNING"};

    static final class Alert {
        String id = "", src = "", kind = "other", title = "", what = "", where = "", speak = "";
        int level = 1;
        long issued, until;
        boolean near;
        String[] advice = new String[0];
        boolean preview;
    }

    static final class FireDay { String date = "", rating = ""; boolean tfb; }

    final List<Alert> list = new ArrayList<Alert>();
    final List<FireDay> fire = new ArrayList<FireDay>();
    String airSite = "", airAdvice = "", airStatus = "";
    double pm25 = Double.NaN;
    String checked = "";
    boolean known;                   // the sensor exists and has been read
    private String sig = "";

    static int color(int level) { return level >= 3 ? EMERGENCY : level == 2 ? WATCH : ADVICE; }
    static int inkOn(int level) { return level >= 3 ? 0xFFFFFFFF : 0xFF17130C; }

    /** The most serious alert for the house itself (not a nearby one), or null. */
    Alert top() {
        for (Alert a : list) if (!a.near) return a;
        return null;
    }

    /** What to show on the poster: the top alert for the house, else the most serious nearby one. */
    Alert shown() { return list.isEmpty() ? null : top() != null ? top() : list.get(0); }

    int countFor() { int n = 0; for (Alert a : list) if (!a.near) n++; return n; }

    /** Read the sensor (state + attributes). Returns true if what is shown has changed. */
    boolean update(String state, JSONObject attrs, String preview) {
        String s = (state == null ? "" : state) + '|' + (attrs == null ? "" : attrs.toString()) + '|' + preview;
        if (s.equals(sig)) return false;
        sig = s;
        list.clear(); fire.clear();
        known = state != null && attrs != null;
        if (preview != null && preview.length() > 0) {
            Alert p = parsePreview(preview);
            if (p != null) list.add(p);
        }
        if (attrs != null) {
            JSONArray a = attrs.optJSONArray("alerts");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Alert x = new Alert();
                x.id = o.optString("id"); x.src = o.optString("src"); x.kind = o.optString("kind", "other");
                x.title = o.optString("title"); x.what = o.optString("what"); x.where = o.optString("where"); x.speak = o.optString("speak");
                x.level = Math.max(1, Math.min(3, o.optInt("level", 1)));
                x.issued = o.optLong("issued"); x.until = o.optLong("until"); x.near = o.optBoolean("near");
                JSONArray ad = o.optJSONArray("advice");
                if (ad != null) { x.advice = new String[ad.length()]; for (int k = 0; k < ad.length(); k++) x.advice[k] = ad.optString(k); }
                if (x.until > 0 && x.until < System.currentTimeMillis()) continue;
                if (Anon.on) {                                     // demo mode: no place names (they would say where home is)
                    x.where = x.near ? "Near you" : "Your area";
                    if (!x.src.startsWith("Bureau")) { x.what = ""; x.advice = new String[0]; }
                }
                list.add(x);
            }
            JSONArray f = attrs.optJSONArray("fire");
            for (int i = 0; f != null && i < f.length(); i++) {
                JSONObject o = f.optJSONObject(i);
                if (o == null) continue;
                FireDay d = new FireDay(); d.date = o.optString("date"); d.rating = o.optString("rating"); d.tfb = o.optBoolean("tfb");
                fire.add(d);
            }
            JSONObject air = attrs.optJSONObject("air");
            airSite = air == null || Anon.on ? "" : air.optString("site"); airAdvice = air == null ? "" : air.optString("advice");
            airStatus = air == null ? "" : air.optString("status");
            pm25 = air == null ? Double.NaN : air.optDouble("pm25", Double.NaN);
            checked = attrs.optString("checked");
        }
        // most serious first; the house before nearby places
        java.util.Collections.sort(list, new java.util.Comparator<Alert>() {
            public int compare(Alert a, Alert b) {
                if (a.near != b.near) return a.near ? 1 : -1;
                if (a.level != b.level) return b.level - a.level;
                return a.issued > b.issued ? -1 : a.issued < b.issued ? 1 : 0;
            }
        });
        return true;
    }

    private static Alert parsePreview(String s) {
        try {
            String[] sp = s.trim().split(" ", 3);
            String[] parts = (sp.length > 2 ? sp[2] : "TEST ALERT").split("\\|");
            Alert a = new Alert();
            a.preview = true;
            a.level = Math.max(1, Math.min(3, Integer.parseInt(sp[0])));
            a.kind = sp.length > 1 ? sp[1] : "other";
            a.title = parts[0].toUpperCase(java.util.Locale.US);
            a.what = parts.length > 1 ? parts[1] : "";
            a.where = parts.length > 2 ? parts[2] : "Your area";
            a.id = "preview:" + s.hashCode();
            a.src = "Preview";
            a.advice = new String[]{"This is a preview set on the frame, not a real warning.", "Clear it with: adb shell setprop debug.frame.alert ''"};
            a.until = System.currentTimeMillis() + 3 * 3600000L;
            a.speak = (a.level == 3 ? "Emergency warning. " : a.level == 2 ? "Watch and act. " : "") + a.title.toLowerCase(java.util.Locale.US) + ". " + a.what + ". This is a test.";
            return a;
        } catch (Exception e) { return null; }
    }
}
