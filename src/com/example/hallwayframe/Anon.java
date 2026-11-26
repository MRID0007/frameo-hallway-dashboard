package com.example.hallwayframe;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Demo mode, for recordings that will be shown to people outside the house (`adb shell setprop debug.frame.anon 1`,
 * read when the app starts; force-stop it to change). Nothing on the screen then says who lives here or where:
 *
 *  - the people are stand-ins, and the calendar is a made-up week (nothing is read from Home Assistant's calendars);
 *  - the transit boards name no station, street, stop, bus route, suburb or train line, and leave service alerts out
 *    (they name stations);
 *  - the station board marks no home and draws no walk from it (a walk would end at the front door), and a shop's
 *    card gives only what kind of shop it is, with no name, address, phone or walk.
 *
 * The precinct itself is still the real one, so the station board shows a real place even with every label gone.
 * Everything else works as usual: set `debug.frame.dry 1` as well so the controls never reach the house (the deck
 * then does not say REHEARSAL, so that it is not in the pictures; the controls are still held back).
 */
final class Anon {
    static boolean on;

    static final String[] PEOPLE = {"ALEX", "SAM", "JORDAN", "RILEY"};
    // the stand-ins for the two train rows, then for the bus rows, in order
    private static final String[] DEST = {"CITY", "OUTBOUND", "TOWN CENTRE", "EASTSIDE", "NORTHSIDE", "SOUTHSIDE", "THE BEACH"};
    private static final String[] WHERE = {"PLATFORM 1", "PLATFORM 2", "HIGH ST STOP", "PARK RD STOP", "PARK RD STOP", "HIGH ST STOP", "HIGH ST STOP"};
    /** The station board's shorter names for the same stops. */
    static final String[] STOP = new String[Transit.ROWS];
    private static final String[] STOP_NAMES = {"PLATFORM 1", "PLATFORM 2", "HIGH ST", "PARK RD", "PARK RD", "HIGH ST", "HIGH ST"};

    /** The stand-in for row r (the same list whatever the configured rows are called), or `other` past its end. */
    private static String pick(String[] names, int r, String other) {
        int k = r < Transit.TRAIN_ROWS ? r : 2 + r - Transit.TRAIN_ROWS;
        return r < Transit.TRAIN_ROWS && r >= 2 || k >= names.length ? other : names[k];
    }

    /** People in the order configured, as stand-ins (as many as there are). */
    static String[] people(int n) {
        String[] s = new String[n];
        for (int i = 0; i < n; i++) s[i] = i < PEOPLE.length ? PEOPLE[i] : "GUEST " + (i + 1);
        return s;
    }

    /** Decide once, as the app starts, and put the stand-in names in place of the real ones. */
    static void init() {
        on = "1".equals(Sys.prop("debug.frame.anon"));
        for (int r = 0; r < STOP.length; r++) STOP[r] = pick(STOP_NAMES, r, "STOP");
        if (!on) return;
        for (int r = 0; r < Transit.ROWS; r++) {
            Transit.DEST[r] = pick(DEST, r, "SERVICE");
            Transit.WHERE[r] = pick(WHERE, r, "STOP");
            String[] rt = new String[Transit.ROUTES[r].length];
            for (int k = 0; k < rt.length; k++) rt[k] = line(Transit.ROUTES[r][k]);
            Transit.ROUTES[r] = rt;
        }
    }

    /**
     * A real bus route number or train line, as the demo names it: the configured lines become LINE A, LINE B ...,
     * and the bus routes 101, 202, 303 ... in the order they first appear in the rows.
     */
    static String line(String real) {
        if (!on) return real;
        FrameConfig c = FrameConfig.get();
        for (int i = 0; i < c.lineNames.length; i++) if (c.lineNames[i].equals(real)) return "LINE " + (char) ('A' + Math.min(i, 25));
        java.util.List<String> seen = new java.util.ArrayList<String>();
        for (String[] rr : c.routes) for (String r : rr) if (!seen.contains(r)) seen.add(r);
        int k = seen.indexOf(real);
        if (k >= 0) return String.valueOf(101 * (k + 1));
        return real.length() > 0 ? "LINE" : real;
    }

    /** A week of ordinary events, the same shape as what Home Assistant's calendars give. */
    static final String[] CALS = {"PERSONAL", "WORK", "FAMILY"};
    static List<CalendarSheet.Event> week() {
        List<CalendarSheet.Event> out = new ArrayList<CalendarSheet.Event>();
        Object[][] plan = {
            // day, start h, start min, length min (0: all day), title, calendar
            {0, 0, 0, 0, "Bin night", 2},
            {0, 18, 30, 60, "Gym", 0},
            {1, 9, 0, 480, "Work", 1},
            {1, 19, 0, 120, "Dinner with friends", 0},
            {2, 10, 30, 45, "Dentist", 0},
            {2, 13, 0, 300, "Work", 1},
            {3, 9, 0, 480, "Work", 1},
            {3, 17, 30, 60, "Swimming lessons", 2},
            {4, 9, 0, 480, "Work", 1},
            {5, 8, 0, 90, "Farmers market", 2},
            {5, 14, 0, 180, "Footy", 0},
            {6, 12, 0, 120, "Lunch at Mum's", 2},
            {7, 9, 0, 480, "Work", 1},
        };
        for (Object[] e : plan) {
            Calendar c = Calendar.getInstance();
            c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
            c.add(Calendar.DAY_OF_YEAR, (Integer) e[0]);
            CalendarSheet.Event x = new CalendarSheet.Event();
            int len = (Integer) e[3];
            x.allDay = len == 0;
            if (!x.allDay) { c.set(Calendar.HOUR_OF_DAY, (Integer) e[1]); c.set(Calendar.MINUTE, (Integer) e[2]); }
            x.start = c.getTimeInMillis();
            x.end = x.allDay ? x.start + 86400000L : x.start + len * 60000L;
            x.title = (String) e[4]; x.where = ""; x.cal = (Integer) e[5];
            out.add(x);
        }
        return out;
    }

    private Anon() {}
}
