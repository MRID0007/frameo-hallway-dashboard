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
    private static final String[] DEST = {"CITY", "OUTBOUND", "TOWN CENTRE", "EASTSIDE", "NORTHSIDE", "SOUTHSIDE", "THE BEACH"};
    private static final String[][] ROUTES = {{}, {}, {"101", "202"}, {"303"}, {"303"}, {"101"}, {"202"}};
    private static final String[] WHERE = {"PLATFORM 1", "PLATFORM 2", "HIGH ST STOP", "PARK RD STOP", "PARK RD STOP", "HIGH ST STOP", "HIGH ST STOP"};
    /** The station board's shorter names for the same stops. */
    static final String[] STOP = {"PLATFORM 1", "PLATFORM 2", "HIGH ST", "PARK RD", "PARK RD", "HIGH ST", "HIGH ST"};

    /** Decide once, as the app starts, and put the stand-in names in place of the real ones. */
    static void init() {
        on = "1".equals(Sys.prop("debug.frame.anon"));
        if (!on) return;
        System.arraycopy(DEST, 0, Transit.DEST, 0, DEST.length);
        System.arraycopy(ROUTES, 0, Transit.ROUTES, 0, ROUTES.length);
        System.arraycopy(WHERE, 0, Transit.WHERE, 0, WHERE.length);
    }

    /** A real bus route number or train line, as the demo names it. */
    static String line(String real) {
        if (!on) return real;
        if ("LINE A".equals(real)) return "LINE A";
        if ("LINE B".equals(real)) return "LINE B";
        if ("101".equals(real)) return "101";
        if ("202".equals(real)) return "202";
        if ("303".equals(real)) return "303";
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
