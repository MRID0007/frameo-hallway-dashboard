package com.example.hallwayframe;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Everything about this house and this place that the app needs, read once at start from assets/frame_config.json:
 * the Home Assistant entities (people, lights, rooms, sensors), the calendar keyword, and the transit rows (stops,
 * routes, walks, line names, the feeds).
 *
 * If the file is missing or cannot be read, the built-in defaults below are used instead (they are this frame's
 * own values, so a build without the file behaves exactly as before). A file that is read replaces the defaults as
 * a whole: a key left out (or an entity left empty) means that feature is off, except the feed addresses and
 * colours, which default to Transport Victoria's and the Melbourne line colours. The log says which was used.
 *
 * Parsing needs nothing of Android but org.json, so the desk tools can check a file (see {@link #parse}).
 */
final class FrameConfig {

    // ---------------------------------------------------------------- Home Assistant
    String weather = "", outsideTemp = "", insideTemp = "", sun = "", motion = "", alerts = "";
    String door = "", doorLabel = "DOOR";
    String air = "", airRoom = "", airRoomTemp = "";
    String[] personIds = {}, personNames = {};
    String[] lightIds = {}, lightNames = {};
    String[] tempIds = {}, humIds = {}, tempNames = {};      // humIds[i] null: that room has no humidity sensor
    boolean[] tempOutside = {};
    boolean calendar = false;
    String workWord = "";                                    // calendar events whose title contains this ...
    int workRow = -1;                                        // ... are reached on this transit row ...
    long workEarlyMs = 0;                                    // ... and you want to arrive this long before they start

    // ---------------------------------------------------------------- transit
    String station = "";                                     // the station board's title: "<station> · DEPARTURES"
    String trainFeed = TV + "/metro", busFeed = TV + "/bus", keyHeader = "KeyID";
    String roadsUrl = "https://api.opendata.transport.vic.gov.au/opendata/roads/bluetooth-travel-time/v1/links/";
    String timetablePath = "/local/frame/timetable.txt";     // where Home Assistant serves the refreshed timetable
    String[] lineCodes = {}, lineNames = {};                 // a train trip id containing "-<code>-" is on that line
    int cityRow = -1;                                        // the train row whose trips also get their arrival at ...
    String[] cityStops = {};                                 // ... any of these stops (the city) ...
    String cityLabel = "";                                   // ... shown as "AT <label>"
    int trainColour = 0xFF34ACE1, busColour = 0xFFFF8200;
    int[] timetableRows = {};                                // timetable.txt's row numbers -> board rows (-1: not shown)
    int trainRows = 0;                                       // the first rows are trains, the rest buses
    String[] dest = {}, where = {}, boardWhere = {};
    String[][] routes = {}, stops = {};
    int[] walkS = {}, direction = {};                        // direction: 0 toward the city, 1 away (trains)
    boolean[] arrives = {};                                  // the timetable carries the arrival at the end of the trip

    // ---------------------------------------------------------------- the station board
    boolean board = true;                                    // false (or no assets/st_board.json): tapping a row does nothing

    String source = "built-in defaults";

    static final String TV = "https://api.opendata.transport.vic.gov.au/opendata/public-transport/gtfs/realtime/v1";
    static final int MAX_LIGHTS = 4, MAX_PEOPLE = 4, MAX_TRAIN_ROWS = 2, MAX_BUS_ROWS = 5;    // what the deck has room for

    private static volatile FrameConfig cfg;

    /** The configuration in use (the built-in defaults if {@link #load} has not run). */
    static FrameConfig get() {
        FrameConfig c = cfg;
        if (c == null) { c = defaults(); cfg = c; }
        return c;
    }

    /** Read assets/frame_config.json once, before anything else reads the configuration. */
    static void load(android.content.Context ctx) {
        FrameConfig c = null;
        String why = "assets/frame_config.json not found";
        try {
            java.io.InputStream is = ctx.getAssets().open("frame_config.json");
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(8192);
            byte[] buf = new byte[8192]; int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close();
            List<String> notes = new ArrayList<String>();
            c = parse(new String(bo.toByteArray(), "UTF-8"), notes);
            c.source = "assets/frame_config.json";
            for (String s : notes) android.util.Log.w("FRAME", "config: " + s);
        } catch (java.io.FileNotFoundException e) { c = null;
        } catch (Exception e) { c = null; why = "assets/frame_config.json unusable (" + e.getMessage() + ")"; }
        if (c == null) { c = defaults(); c.source = "built-in defaults: " + why; }
        boolean art = false;
        try { art = Arrays.asList(ctx.getAssets().list("")).contains("st_board.json"); } catch (Exception ignored) {}
        if (!art) c.board = false;
        cfg = c;
        android.util.Log.i("FRAME", "config: " + c.summary() + (art ? "" : " (no assets/st_board.json: the station board is off)"));
    }

    String summary() {
        return source + ": " + personIds.length + " people, " + lightIds.length + " lights, " + tempIds.length + " rooms, "
                + trainRows + " train + " + (dest.length - trainRows) + " bus rows" + (station.length() > 0 ? " at " + station : "")
                + "; door " + on(door) + ", air con " + on(air) + ", motion " + on(motion) + ", alerts " + on(alerts)
                + ", calendar " + (calendar ? "on" : "off") + ", board " + (board ? "on" : "off");
    }
    private static String on(String e) { return e.length() > 0 ? "on" : "off"; }

    /** This frame's own values: what the app used before the configuration file existed. */
    static FrameConfig defaults() {
        FrameConfig c = new FrameConfig();
        c.weather = "weather.forecast_home";
        c.outsideTemp = "sensor.outside_temperature";
        c.insideTemp = "sensor.hallway_air_purifier_temperature";
        c.sun = "sun.sun";
        c.motion = "binary_sensor.hallway_motion_sensor";                  // IKEA sensor in the hallway
        c.alerts = "sensor.home_alerts";                                   // published by the home server (server/alerts/frame_alerts.py)
        c.door = "binary_sensor.balcony_door_door"; c.doorLabel = "BALCONY";
        c.air = "climate.bedroom_air_conditioner"; c.airRoom = "BEDROOM";
        c.airRoomTemp = "sensor.bedroom_temperature";             // the climate entity's own reading is a placeholder
        c.personIds = new String[]{"person.alex", "person.sam", "person.jordan", "person.riley"};
        c.personNames = new String[]{"ALEX", "SAM", "JORDAN", "RILEY"};
        c.lightIds = new String[]{"light.hallway_lamp", "light.living_room_lights", "light.bedroom_lights", "light.bathroom_lights"};
        c.lightNames = new String[]{"HALLWAY", "LIVING ROOM", "BEDROOM", "BATHROOM"};       // rooms, not individual lamps
        c.tempIds = new String[]{"sensor.hallway_air_purifier_temperature", "sensor.kitchen_temperature", "sensor.bedroom_temperature", "sensor.outside_temperature"};
        c.humIds = new String[]{"sensor.hallway_air_purifier_humidity", "sensor.kitchen_humidity", null, "sensor.outside_humidity"};
        c.tempNames = new String[]{"HALLWAY", "KITCHEN", "BEDROOM", "OUTSIDE"};
        c.tempOutside = new boolean[]{false, false, false, true};
        c.calendar = true;
        c.workWord = "WORK"; c.workRow = 2; c.workEarlyMs = 20 * 60000L;  // the town centre bus interchange, 20 minutes early

        c.station = "THE STATION";
        c.lineCodes = new String[]{"LNA", "LNB"}; c.lineNames = new String[]{"LINE A", "LINE B"};
        c.cityRow = 0; c.cityStops = new String[]{"20001", "20002"}; c.cityLabel = "CITY";
        c.timetableRows = new int[]{0, 1, 3, 4, 2, 2, 5, 6};
        c.trainRows = 2;
        // Door-to-stop times: 60 s to get out of the apartment + the walk along the mapped footpaths, crossings and the
        // Rail Trail at 80 m/min (tools/precinct.py, not in the public copy: platforms 410 m, +45 s for the stairs up; bus stops: town centre
        // 457 m, 303 Eastside 475 m, 303 Northside 450 m, Southside / the beach 415 m). Both town centre routes leave from
        // the same stop, so they share the first bus row.
        c.dest = new String[]{"CITY", "OUTBOUND", "TOWN CENTRE", "EASTSIDE", "NORTHSIDE", "SOUTHSIDE", "THE BEACH"};
        c.where = new String[]{"PLATFORM 1", "PLATFORM 2", "HIGH ST STOP", "PARK RD STOP", "PARK RD STOP", "HIGH ST STOP", "HIGH ST STOP"};
        c.boardWhere = new String[]{"PLATFORM 1", "PLATFORM 2", "HIGH ST", "PARK RD", "PARK RD", "HIGH ST", "HIGH ST"};
        c.routes = new String[][]{{}, {}, {"101", "202"}, {"303"}, {"303"}, {"101"}, {"202"}};
        c.stops = new String[][]{{"10001"}, {"10002"}, {"30004"}, {"30001"}, {"30002"}, {"30003"}, {"30003"}};
        c.walkS = new int[]{410, 410, 405, 415, 400, 370, 370};
        c.direction = new int[]{0, 1, 0, 0, 0, 0, 0};
        c.arrives = new boolean[]{false, false, true, false, false, false, false};
        return c;
    }

    // ---------------------------------------------------------------- reading the file

    /** A configuration from the text of a frame_config.json. Anything odd that is let through is said in notes. */
    static FrameConfig parse(String text, List<String> notes) throws Exception {
        JSONObject j = new JSONObject(text);
        FrameConfig c = new FrameConfig();
        JSONObject h = obj(j, "home_assistant");
        c.weather = str(h, "weather"); c.outsideTemp = str(h, "outside_temperature"); c.insideTemp = str(h, "inside_temperature");
        c.sun = str(h, "sun"); c.motion = str(h, "motion"); c.alerts = str(h, "alerts");
        JSONObject d = obj(h, "door");
        c.door = str(d, "entity"); c.doorLabel = upper(d, "label", "DOOR");
        JSONObject a = obj(h, "air_conditioner");
        c.air = str(a, "entity"); c.airRoom = upper(a, "room", ""); c.airRoomTemp = str(a, "room_temperature");

        JSONArray pa = arr(h, "people");
        int np = Math.min(pa.length(), MAX_PEOPLE);
        if (pa.length() > np) notes.add(pa.length() + " people listed, the deck shows the first " + np);
        c.personIds = new String[np]; c.personNames = new String[np];
        for (int i = 0; i < np; i++) { JSONObject o = pa.getJSONObject(i); c.personIds[i] = need(o, "entity", "people"); c.personNames[i] = upper(o, "name", "?"); }

        JSONArray la = arr(h, "lights");
        int nl = Math.min(la.length(), MAX_LIGHTS);
        if (la.length() > nl) notes.add(la.length() + " lights listed, the deck shows the first " + nl);
        c.lightIds = new String[nl]; c.lightNames = new String[nl];
        for (int i = 0; i < nl; i++) { JSONObject o = la.getJSONObject(i); c.lightIds[i] = need(o, "entity", "lights"); c.lightNames[i] = upper(o, "name", "?"); }

        JSONArray ta = arr(h, "temperatures");
        int nt = ta.length();
        c.tempIds = new String[nt]; c.humIds = new String[nt]; c.tempNames = new String[nt]; c.tempOutside = new boolean[nt];
        for (int i = 0; i < nt; i++) {
            JSONObject o = ta.getJSONObject(i);
            c.tempIds[i] = need(o, "entity", "temperatures"); c.tempNames[i] = upper(o, "name", "?");
            String hu = str(o, "humidity"); c.humIds[i] = hu.length() > 0 ? hu : null;
            c.tempOutside[i] = o.optBoolean("outside", false);
        }

        JSONObject cal = obj(h, "calendar");
        c.calendar = cal.optBoolean("enabled", cal.length() > 0);
        c.workWord = str(cal, "work_word").toUpperCase(java.util.Locale.US);
        c.workRow = cal.optInt("work_row", -1);
        c.workEarlyMs = Math.round(cal.optDouble("work_early_min", 0) * 60000.0);

        JSONObject t = obj(j, "transit");
        c.station = upper(t, "station", "");
        c.trainFeed = str(t, "train_feed", c.trainFeed); c.busFeed = str(t, "bus_feed", c.busFeed);
        c.keyHeader = str(t, "key_header", c.keyHeader); c.roadsUrl = str(t, "roads_url", c.roadsUrl);
        c.timetablePath = str(t, "timetable_path", c.timetablePath);
        c.trainColour = colour(t, "train_colour", c.trainColour); c.busColour = colour(t, "bus_colour", c.busColour);
        JSONArray ln = arr(t, "lines");
        c.lineCodes = new String[ln.length()]; c.lineNames = new String[ln.length()];
        for (int i = 0; i < ln.length(); i++) { JSONObject o = ln.getJSONObject(i); c.lineCodes[i] = need(o, "code", "lines"); c.lineNames[i] = upper(o, "name", c.lineCodes[i]); }

        // rows: trains first, then buses (the deck draws them in two groups)
        JSONArray ra = arr(t, "rows");
        List<JSONObject> trains = new ArrayList<JSONObject>(), buses = new ArrayList<JSONObject>();
        List<int[]> placed = new ArrayList<int[]>();                     // per row of the file: {train?, index in its group}, or null
        for (int i = 0; i < ra.length(); i++) {
            JSONObject o = ra.getJSONObject(i);
            boolean train = "train".equals(o.optString("mode", "bus"));
            if (train && !buses.isEmpty()) throw new Exception("transit.rows: train rows must come before bus rows");
            List<JSONObject> to = train ? trains : buses;
            if (to.size() >= (train ? MAX_TRAIN_ROWS : MAX_BUS_ROWS)) {
                notes.add("transit row " + i + " left out: the deck has room for " + MAX_TRAIN_ROWS + " train and " + MAX_BUS_ROWS + " bus rows");
                placed.add(null); continue;
            }
            placed.add(new int[]{train ? 1 : 0, to.size()}); to.add(o);
        }
        c.trainRows = trains.size();
        int n = trains.size() + buses.size();
        c.dest = new String[n]; c.where = new String[n]; c.boardWhere = new String[n]; c.routes = new String[n][]; c.stops = new String[n][];
        c.walkS = new int[n]; c.direction = new int[n]; c.arrives = new boolean[n];
        for (int i = 0; i < n; i++) {
            JSONObject o = i < c.trainRows ? trains.get(i) : buses.get(i - c.trainRows);
            c.dest[i] = upper(o, "dest", "?");
            c.where[i] = upper(o, "where", "");
            c.boardWhere[i] = upper(o, "board_where", c.where[i]);
            c.routes[i] = strings(o, "routes");
            c.stops[i] = strings(o, "stops");
            if (c.stops[i].length == 0) notes.add("transit row " + i + " (" + c.dest[i] + ") has no stops: it can only show the timetable");
            c.walkS[i] = Math.max(0, o.optInt("walk_s", 0));
            String dir = o.optString("direction", i == 0 ? "city" : "out");
            c.direction[i] = "city".equals(dir) ? 0 : 1;
            c.arrives[i] = o.optBoolean("arrives", false);
        }
        int[] fileRow = new int[placed.size()];                            // the row each row of the file became (-1: left out)
        for (int i = 0; i < fileRow.length; i++) { int[] q = placed.get(i); fileRow[i] = q == null ? -1 : q[0] == 1 ? q[1] : c.trainRows + q[1]; }

        JSONObject city = obj(t, "city");
        c.cityRow = city.length() == 0 ? -1 : row(city.optInt("row", 0), fileRow);
        if (c.cityRow >= c.trainRows) { notes.add("transit.city.row is not a train row: no city arrival times"); c.cityRow = -1; }
        c.cityStops = strings(city, "stops"); c.cityLabel = upper(city, "label", "CITY");
        if (c.workRow >= 0) c.workRow = row(c.workRow, fileRow);
        if (c.workRow < 0 && c.workWord.length() > 0) { notes.add("calendar.work_row is not a transit row: no leave-by line for " + c.workWord); c.workWord = ""; }

        JSONArray tr = t.optJSONArray("timetable_rows");
        if (tr == null) { c.timetableRows = new int[ra.length()]; for (int i = 0; i < c.timetableRows.length; i++) c.timetableRows[i] = row(i, fileRow); }
        else { c.timetableRows = new int[tr.length()]; for (int i = 0; i < tr.length(); i++) c.timetableRows[i] = row(tr.getInt(i), fileRow); }

        c.board = j.optBoolean("board", true);
        return c;
    }

    private static int row(int fileIndex, int[] fileRow) { return fileIndex >= 0 && fileIndex < fileRow.length ? fileRow[fileIndex] : -1; }
    private static JSONObject obj(JSONObject o, String k) { JSONObject v = o.optJSONObject(k); return v == null ? new JSONObject() : v; }
    private static JSONArray arr(JSONObject o, String k) { JSONArray v = o.optJSONArray(k); return v == null ? new JSONArray() : v; }
    private static String str(JSONObject o, String k) { return str(o, k, ""); }
    private static String str(JSONObject o, String k, String dflt) { return o.isNull(k) ? dflt : o.optString(k, dflt).trim(); }
    private static String upper(JSONObject o, String k, String dflt) { return str(o, k, dflt).toUpperCase(java.util.Locale.US); }
    private static String need(JSONObject o, String k, String where) throws Exception {
        String s = str(o, k);
        if (s.length() == 0) throw new Exception(where + ": an entry has no " + k);
        return s;
    }
    private static String[] strings(JSONObject o, String k) {
        JSONArray a = arr(o, k); String[] s = new String[a.length()];
        for (int i = 0; i < s.length; i++) s[i] = a.optString(i).trim();
        return s;
    }
    private static int colour(JSONObject o, String k, int dflt) {
        String s = str(o, k);
        if (s.length() == 0) return dflt;
        if (s.startsWith("#")) s = s.substring(1);
        long v = Long.parseLong(s, 16);
        return (int) (s.length() <= 6 ? 0xFF000000L | v : v);
    }

    private FrameConfig() {}
}
