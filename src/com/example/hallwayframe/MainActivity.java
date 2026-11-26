package com.example.hallwayframe;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Hallway frame: weather poster + 3D temperature on top, control deck below. Native views only;
 * talks to Home Assistant over its WebSocket API, through the house's Cloudflare tunnel.
 */
public class MainActivity extends Activity implements HaWs.Listener, DeckView.Listener, LightSheet.Listener, LightSheet.Rooms, Sheet.Host, ThemeSheet.Picker, AirSheet.Control, StationView.Host {

    // Home Assistant is reached through its Cloudflare tunnel (see Net), not by its address on the LAN
    private static final String HA_HOST = Net.HOME;
    private static final int HA_PORT = 443;
    private static final String TOKEN = Secrets.HA_TOKEN;      // secrets.properties (build.sh writes Secrets.java from it)

    // The house: entities, rooms, people and the calendar keyword, from assets/frame_config.json (FrameConfig, read
    // first thing in onCreate). An entity left empty there switches its feature off.
    private String E_WEATHER, E_OUTTEMP, E_INSIDE, E_BALCONY, E_AIR, E_SUN, E_ALERTS, E_AIR_ROOM, E_MOTION, AIR_ROOM;
    private String[] PERSONS, PERSON_NAMES, LIGHTS, LIGHT_NAMES;           // lights: rooms, not individual lamps
    private String[] TEMP_IDS, HUM_IDS, TEMP_NAMES;                        // home temperatures sheet: rooms first, outside last
    private boolean[] TEMP_OUTSIDE;
    private boolean CALENDAR;
    // Calendar -> transit: events whose title contains this are reached on this board row, and you want to be at
    // the end of that ride (the town centre bus interchange) this long before the event starts.
    private String WORK_WORD;
    private int WORK_ROW;
    private long WORK_EARLY_MS;
    private static final String BACKLIGHT = "/sys/class/backlight/rk28_bl";

    private void configure(FrameConfig c) {
        E_WEATHER = c.weather; E_OUTTEMP = c.outsideTemp; E_INSIDE = c.insideTemp; E_BALCONY = c.door; E_AIR = c.air;
        E_SUN = c.sun; E_ALERTS = c.alerts; E_AIR_ROOM = c.airRoomTemp; E_MOTION = c.motion; AIR_ROOM = c.airRoom;
        PERSONS = c.personIds; PERSON_NAMES = c.personNames; LIGHTS = c.lightIds; LIGHT_NAMES = c.lightNames;
        TEMP_IDS = c.tempIds; HUM_IDS = c.humIds; TEMP_NAMES = c.tempNames; TEMP_OUTSIDE = c.tempOutside;
        CALENDAR = c.calendar;
        WORK_WORD = c.workWord; WORK_ROW = c.workRow < Transit.ROWS ? c.workRow : -1; WORK_EARLY_MS = c.workEarlyMs;
    }

    private static final int GO = 0xFF35D07F, HOT = 0xFFFF4F3D;

    private static final long IDLE_MS = 60000, SHEET_IDLE_MS = 75000, AGENDA_MS = 10 * 60000L;
    private static final long CLOCK_SET_MS = 1793491200000L;      // 1 Nov 2026: any time before this build existed means the clock has not been set yet
    private static final int OUTLOOK_HOURS = 12;

    private HaWs ha;
    private final Handler handler = new Handler();
    private FrameLayout root;
    private BootSplash splash;                  // the end of the boot splash, while it lasts
    private View dimOverlay;
    private boolean dimmed = false;
    private boolean manualOff = false;       // switched off with the power key: stays dark until it is touched or the key is pressed again
    private long powerKeyAt = 0;
    private PowerManager.WakeLock wakeLock;
    private SkyView sky;
    private DeckView deck;
    private LightSheet sheet;
    private StationView station;             // the full-screen transit board
    private View deckCol;                    // poster + deck, hidden while the board covers them
    private FrameLayout stage;
    private PersonSheet personSheet;
    private ThemeSheet themeSheet;
    private TempSheet tempSheet;
    private AirSheet airSheet;
    private CalendarSheet calendarSheet;
    private ForecastSheet forecastSheet;
    private AlertSheet alertSheet;
    private AlertCard alertCard;             // the alert on the poster (a card, or the whole poster for an emergency)
    private final Alerts alerts = new Alerts();
    private AlertVoice voice;
    private String alertPreview = "";        // debug.frame.alert
    private int alertInk = 0;
    private TextView tvNext;                 // next calendar event / when to leave for it
    private int nextTint = 0;                // 0 = skin ink
    private List<CalendarSheet.Event> agenda = new ArrayList<CalendarSheet.Event>();
    private String[] agendaNames = {};
    private long agendaAt = 0, agendaTried = 0;   // uptime of the last successful load (0 = never) and of the last attempt
    private long wallSkew = Long.MIN_VALUE;         // wall clock minus uptime: a jump means the clock was set (it starts months out after a cold boot)
    private boolean agendaBusy = false, motionWas = false;
    private float brightNow = -2f;
    private java.io.OutputStream rootShell;  // one long-lived root shell: backlight switching must be instant
    private Skin autoSkin;                 // what AUTO resolves to right now
    private View openSheet = null;          // whichever sheet is up over the deck
    private FrameLayout bottom, deckLayer;
    private int accentNow = 0xFFF2567C;
    private Transit transit;
    private DigitView dgTemp;
    private TextView tvCond, tvClock, tvDate;
    private String wxOverride = "";
    private int theme = 0;                     // index into Skin.THEMES; 0 = follow the weather
    private int themeOverride = -1;            // preview hook (debug.frame.theme): show this theme without changing the saved choice
    private String enterSeen = "";
    private Skin skinNow, skinTarget, skinA, skinB;
    private long skinT0 = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameConfig.load(this);                                      // the house and the transit rows: before anything reads them
        configure(FrameConfig.get());
        Anon.init();                                                 // demo mode (debug.frame.anon): before any name is shown
        Net.init(this);                                              // before anything opens a connection
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        applyPerformance();

        // No window background and no root background: the poster and the deck between them cover every pixel, and on
        // this GPU each full-screen fill underneath them is a real cost (two of them were a third of every frame).
        getWindow().setBackgroundDrawable(null);
        root = new FrameLayout(this);
        transit = new Transit(this, new Transit.Listener() {
            public void onTransit() { runOnUiThread(render); }
        });
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        float sc = dm.widthPixels / 1024f;                  // lay out 1024 wide, render at native res
        Sys.ss = sc;
        int totalH = Math.round(dm.heightPixels / sc);
        final View content = buildUi(sc, totalH);
        content.setPivotX(0); content.setPivotY(0); content.setScaleX(sc); content.setScaleY(sc);
        root.addView(content, new FrameLayout.LayoutParams(1024, totalH));
        // Just switched on: the boot animation hands over to the same picture here, and the train leaves as the dashboard
        // appears (BootSplash). The dashboard is not drawn underneath until then: on this GPU that would cost every frame.
        // (On any other start Android has still been showing that picture as the window background, so the splash fades
        // it into the dashboard instead of cutting.)
        splash = BootSplash.make(this, new BootSplash.Host() {
            public void onSplashReveal() { content.setVisibility(View.VISIBLE); }
            public void onSplashGone() { if (splash != null) { root.removeView(splash); splash = null; } content.setVisibility(View.VISIBLE); }
        }, BootSplash.wanted());
        if (splash != null) {
            content.setVisibility(View.INVISIBLE);
            root.addView(splash, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        sky.setSuper(sc);
        station.setSuper(sc);
        int hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        station.setNight(hr < 6 || hr >= 20);                    // start decoding the board now; corrected once the sun's state is known
        theme = getPreferences(MODE_PRIVATE).getInt("theme", 0) % Skin.THEMES.length;
        sky.setHoldListener(new SkyView.HoldListener() {
            public void onHold(float x, float y) { openThemes(); }      // two-second hold on the poster
        });

        dimOverlay = new View(this);
        dimOverlay.setBackgroundColor(Color.BLACK);
        dimOverlay.setVisibility(View.GONE);
        dimOverlay.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) { wake(); return true; }
        });
        root.addView(dimOverlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        // Again, now that the window's frame exists: asked for before that, Android goes back to the theme's background,
        // which is the boot picture (res/values/styles.xml), and would draw it under every frame.
        getWindow().setBackgroundDrawable(null);
        hideSystemUi();
        registerReceiver(powerRx, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        if (!((PowerManager) getSystemService(Context.POWER_SERVICE)).isInteractive()) wakeAndroid();   // started while Android was asleep

        List<String> ids = new ArrayList<String>();
        for (String s : new String[]{E_WEATHER, E_OUTTEMP, E_INSIDE, E_BALCONY, E_AIR, E_SUN}) addId(ids, s);
        for (String s : PERSONS) addId(ids, s);
        for (String s : LIGHTS) addId(ids, s);
        addId(ids, E_MOTION);
        addId(ids, E_ALERTS);
        for (String s : TEMP_IDS) addId(ids, s);
        for (String s : HUM_IDS) addId(ids, s);
        addId(ids, E_AIR_ROOM);
        android.util.Log.i("FRAME", "following " + ids.size() + " entities");
        ha = new HaWs(HA_HOST, HA_PORT, true, TOKEN, ids, this);
        ha.setForecastEntity(E_WEATHER.length() > 0 ? E_WEATHER : null);
        ha.start();
        transit.start();

        root("echo 0 > " + BACKLIGHT + "/bl_power; echo 255 > " + BACKLIGHT + "/brightness");   // never start with the panel dark
        tick.run();
        resetIdle();
        handler.postDelayed(new Runnable() { public void run() { playEntrance(); } }, 350);
        handler.postDelayed(new Runnable() { public void run() { DigitView.trim(); } }, 20000);   // every size of numeral in use has been made by now
    }

    /** Follow an entity: once, and only if it is configured. */
    private static void addId(List<String> ids, String id) { if (id != null && id.length() > 0 && !ids.contains(id)) ids.add(id); }

    private TextView mono(String s, int sp, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextColor(0xFFFFFFFF);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTypeface(bold ? Fonts.bold(this) : Fonts.regular(this));
        v.setLetterSpacing(0.04f);
        v.getPaint().setHinting(android.graphics.Paint.HINTING_OFF);
        v.getPaint().setSubpixelText(true);
        v.setIncludeFontPadding(false);
        v.setSingleLine(true);
        v.setHorizontallyScrolling(true);
        return v;
    }

    /** @param sc panel pixels per layout pixel; @param totalH the screen's height in layout pixels */
    private View buildUi(float sc, int totalH) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        FrameLayout top = new FrameLayout(this);
        sky = new SkyView(this);
        top.addView(sky, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        dgTemp = new DigitView(this, 184);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.gravity = Gravity.START | Gravity.TOP; tl.leftMargin = 40; tl.topMargin = 4;       // multiples of 4 land on whole panel pixels
        top.addView(dgTemp, tl);

        tvCond = mono("", 15, true);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cl.gravity = Gravity.START | Gravity.BOTTOM; cl.leftMargin = 44; cl.bottomMargin = 26;
        top.addView(tvCond, cl);

        tvNext = mono("", 13, true);
        FrameLayout.LayoutParams nl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nl.gravity = Gravity.START | Gravity.BOTTOM; nl.leftMargin = 44; nl.bottomMargin = 52;
        top.addView(tvNext, nl);
        dgTemp.setOnTap(new Runnable() { public void run() { openForecast(); } });

        LinearLayout tr = new LinearLayout(this);
        tr.setOrientation(LinearLayout.VERTICAL);
        tr.setGravity(Gravity.END);
        tvClock = mono("", 44, true);
        tvClock.setGravity(Gravity.END);
        tr.addView(tvClock, new LinearLayout.LayoutParams(230, ViewGroup.LayoutParams.WRAP_CONTENT));
        tvDate = mono("", 14, false);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dl.topMargin = 6; dl.gravity = Gravity.END;
        tr.addView(tvDate, dl);
        FrameLayout.LayoutParams trl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trl.gravity = Gravity.END | Gravity.TOP; trl.rightMargin = 44; trl.topMargin = 26;
        top.addView(tr, trl);
        tr.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openCalendar(); } });

        // a warning for home: a card in the empty corner under the date, or the whole poster for an emergency
        alertCard = new AlertCard(this);
        alertCard.setVisibility(View.GONE);
        alertCard.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openAlerts(); } });
        top.addView(alertCard, cardParams(false));
        voice = new AlertVoice();

        // The deck takes a little over half the height, on a whole number of panel pixels so its layer lands on them exactly.
        int deckPx = Math.round(totalH * sc * 1.08f / 2.08f), deckH = Math.round(deckPx / sc);
        col.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, totalH - deckH));

        // The deck, with the sheets sliding up over it. Everything down here is drawn into ONE hardware layer at the
        // panel's own resolution (a view of panel size, scaled back down to fit the 1024-wide layout, holding the
        // 1024-wide content scaled up again). While only the poster above is animating, which is nearly always, the
        // whole lower half then costs the GPU a single textured quad instead of ~150 draw commands per frame:
        // measured 6.4 ms of every frame, the difference between ~47 fps and the panel's full 56.
        FrameLayout slot = new FrameLayout(this);
        deckLayer = new FrameLayout(this);
        deckLayer.setBackgroundColor(Skin.PANEL);
        deckLayer.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        deckLayer.setPivotX(0); deckLayer.setPivotY(0); deckLayer.setScaleX(1f / sc); deckLayer.setScaleY(1f / sc);
        slot.addView(deckLayer, new FrameLayout.LayoutParams(Math.round(1024 * sc), Math.round(deckH * sc)));
        bottom = new FrameLayout(this);
        bottom.setPivotX(0); bottom.setPivotY(0); bottom.setScaleX(sc); bottom.setScaleY(sc);
        deckLayer.addView(bottom, new FrameLayout.LayoutParams(1024, deckH));
        deck = new DeckView(this, this);
        bottom.addView(deck, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sheet = new LightSheet(this, this, this);
        personSheet = new PersonSheet(this, this);
        themeSheet = new ThemeSheet(this, this, this);
        tempSheet = new TempSheet(this, this);
        airSheet = new AirSheet(this, this, this);
        calendarSheet = new CalendarSheet(this, this);
        forecastSheet = new ForecastSheet(this, this);
        alertSheet = new AlertSheet(this, this);
        for (View v : new View[]{sheet, personSheet, themeSheet, tempSheet, airSheet, calendarSheet, forecastSheet, alertSheet}) {
            v.setVisibility(View.GONE);
            bottom.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        col.addView(slot, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, deckH));

        // the transit board takes the whole screen, over both the poster and the deck
        stage = new FrameLayout(this);
        stage.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        station = new StationView(this, this, transit);
        station.setVisibility(View.GONE);
        stage.addView(station, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        deckCol = col;
        return stage;
    }

    // ---------- deck actions ----------

    @Override public void lightPower(int i, boolean on) { if (ha != null) ha.callService("light", on ? "turn_on" : "turn_off", LIGHTS[i]); }

    @Override public void lightLevel(int i, int pct) {
        if (ha == null) return;
        try { ha.callService("light", "turn_on", LIGHTS[i], new JSONObject().put("brightness_pct", pct)); } catch (Exception e) {}
    }

    @Override public void allOff() { if (ha != null && LIGHTS.length > 0) ha.callService("light", "turn_off", LIGHTS, null); }

    /** LEAVING key: every light off, and the air con too if it is running. */
    @Override public void leaving() {
        if (ha == null) return;
        if (LIGHTS.length > 0) ha.callService("light", "turn_off", LIGHTS, null);
        String ac = E_AIR.length() > 0 ? ha.state(E_AIR) : null;
        if (ac != null && !ac.equals("off") && !ac.equals("unavailable") && !ac.equals("unknown")) airMode("off");
    }

    /** LIGHTS title: the whole house on one sheet, every room driven together. */
    @Override public void houseLights() {
        if (ha == null || openSheet != null) return;
        int lo = 0, hi = 100000, lead = -1; float brightest = 0f;
        for (int i = 0; i < LIGHTS.length; i++) {
            lo = Math.max(lo, (int) ha.attrNum(LIGHTS[i], "min_color_temp_kelvin", 2200));
            hi = Math.min(hi, (int) ha.attrNum(LIGHTS[i], "max_color_temp_kelvin", 6500));
            if (roomOn(i) && roomLevel(i) > brightest) { brightest = roomLevel(i); lead = i; }
        }
        // the fader shows the brightest room, wearing that room's colour (and its white, if it is on a white)
        boolean white = lead >= 0 && "color_temp".equals(ha.attrStr(LIGHTS[lead], "color_mode"));
        sheet.open(-1, "HOUSE", lo, hi, lead < 0 ? 0 : lightColorNow(lead),
                white ? (int) Math.round(ha.attrNum(LIGHTS[lead], "color_temp_kelvin", 0)) : 0, brightest);
        showSheet(sheet);
    }

    // LightSheet.Rooms
    @Override public int roomCount() { return LIGHTS.length; }
    @Override public String roomName(int i) { return LIGHT_NAMES[i]; }
    @Override public boolean roomOn(int i) { return ha != null && "on".equals(ha.state(LIGHTS[i])); }
    @Override public float roomLevel(int i) { double br = ha == null ? -1 : ha.attrNum(LIGHTS[i], "brightness", -1); return br > 0 ? (float) (br / 255.0) : 1f; }
    @Override public int roomColor(int i) { return lightColorNow(i); }

    /** Send a light command to one room, or to every room at once (i < 0). */
    private void lightCmd(int i, JSONObject data) {
        if (ha == null || LIGHTS.length == 0) return;
        if (i < 0) ha.callService("light", "turn_on", LIGHTS, data); else ha.callService("light", "turn_on", LIGHTS[i], data);
    }

    @Override public void sheetToggle(int i) { lightPower(i, !roomOn(i)); }

    // ---------- calendar sheet (events come from Home Assistant's calendar entities) ----------

    /** ISO-8601 with an offset or Z -> epoch ms; a bare date -> local midnight. */
    private static long eventMs(String s) throws Exception {
        if (s.length() <= 10) {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(s).getTime();
        }
        long utc = isoMs(s);                                       // the wall-clock fields, read as if UTC
        String tail = s.substring(19);
        int sign = tail.lastIndexOf('+') >= 0 ? 1 : tail.lastIndexOf('-') >= 0 ? -1 : 0;
        if (sign == 0) return utc;                                 // Z or no offset
        String off = tail.substring(Math.max(tail.lastIndexOf('+'), tail.lastIndexOf('-')) + 1).replace(":", "");
        long ms = (Integer.parseInt(off.substring(0, 2)) * 60L + (off.length() >= 4 ? Integer.parseInt(off.substring(2, 4)) : 0)) * 60000L;
        return utc - sign * ms;
    }

    private void openCalendar() {
        if (ha == null || openSheet != null || !CALENDAR) return;
        calendarSheet.open(accentNow);
        showSheet(calendarSheet);
        if (agendaAt > 0) calendarSheet.setEvents(agenda, agendaNames);      // show what we have, then refresh
        agendaBusy = false;
        loadAgenda();
    }

    /**
     * Refresh the calendar when it is ten minutes old; if it has never loaded (Home Assistant not reachable yet, as just
     * after a power cut), try again once a minute. Compared against "never", not against an uptime of zero: straight
     * after a boot the uptime itself is under ten minutes.
     */
    private void agendaIfDue() {
        if (!CALENDAR) return;
        long up = android.os.SystemClock.uptimeMillis();
        if (agendaAt != 0 ? up - agendaAt > AGENDA_MS : agendaTried == 0 || up - agendaTried > 60000) loadAgenda();
    }

    /** Read the week's events from Home Assistant's calendars (background thread), for the sheet and the main screen. */
    private void loadAgenda() {
        if (ha == null || agendaBusy) return;
        if (Anon.on) {                                               // demo: a made-up week, nothing read from the calendars
            agendaTried = agendaAt = android.os.SystemClock.uptimeMillis();
            agenda = Anon.week(); agendaNames = Anon.CALS;
            if (openSheet == calendarSheet) calendarSheet.setEvents(agenda, agendaNames);
            renderNow();
            return;
        }
        agendaBusy = true;
        agendaTried = android.os.SystemClock.uptimeMillis();
        new Thread(new Runnable() {
            public void run() {
                String problem = null; String[] help = {}; String[] names = {};
                final List<CalendarSheet.Event> out = new ArrayList<CalendarSheet.Event>();
                try {
                    String list = ha.httpGet("/api/calendars");
                    if (list == null) problem = "COULD NOT REACH HOME ASSISTANT";
                    else {
                        JSONArray cals = list.length() == 0 ? new JSONArray() : new JSONArray(list);
                        if (cals.length() == 0) {
                            problem = "NO CALENDAR CONNECTED YET";
                            help = new String[]{
                                "THE FRAME READS CALENDARS THROUGH HOME ASSISTANT, SO YOUR GOOGLE LOGIN NEVER TOUCHES IT.",
                                "1  GOOGLE CALENDAR \u00B7 SETTINGS \u00B7 YOUR CALENDAR \u00B7 COPY THE SECRET ADDRESS IN ICAL FORMAT",
                                "2  HOME ASSISTANT \u00B7 SETTINGS \u00B7 DEVICES & SERVICES \u00B7 ADD INTEGRATION \u00B7 REMOTE CALENDAR \u00B7 PASTE IT",
                                "3  TAP THE DATE AGAIN"};
                        }
                        SimpleDateFormat q = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
                        q.setTimeZone(TimeZone.getTimeZone("UTC"));
                        Calendar c0 = Calendar.getInstance();
                        c0.set(Calendar.HOUR_OF_DAY, 0); c0.set(Calendar.MINUTE, 0); c0.set(Calendar.SECOND, 0); c0.set(Calendar.MILLISECOND, 0);
                        long from = c0.getTimeInMillis(); c0.add(Calendar.DAY_OF_YEAR, 8); long to = c0.getTimeInMillis();
                        names = new String[cals.length()];
                        for (int i = 0; i < cals.length(); i++) {
                            String id = cals.getJSONObject(i).optString("entity_id");
                            String nm = cals.getJSONObject(i).optString("name", id).toUpperCase(Locale.US);
                            if (nm.contains("@")) nm = "PERSONAL";           // a Google account's main calendar is named after its address
                            int sp = nm.indexOf(' ');
                            names[i] = sp > 0 ? nm.substring(0, sp) : nm;
                            String body = ha.httpGet("/api/calendars/" + id + "?start=" + q.format(new Date(from)) + "&end=" + q.format(new Date(to)));
                            if (body == null) continue;
                            JSONArray ev = new JSONArray(body);
                            for (int k = 0; k < ev.length(); k++) {
                                JSONObject o = ev.getJSONObject(k), s = o.optJSONObject("start"), e = o.optJSONObject("end");
                                if (s == null || e == null) continue;
                                CalendarSheet.Event x = new CalendarSheet.Event();
                                x.allDay = !s.has("dateTime");
                                x.start = eventMs(s.optString(x.allDay ? "date" : "dateTime"));
                                x.end = eventMs(e.optString(e.has("dateTime") ? "dateTime" : "date"));
                                x.title = o.optString("summary", "(NO TITLE)");
                                x.where = o.isNull("location") ? "" : o.optString("location", "");
                                x.cal = i;
                                out.add(x);
                            }
                        }
                        java.util.Collections.sort(out, new java.util.Comparator<CalendarSheet.Event>() {
                            public int compare(CalendarSheet.Event a, CalendarSheet.Event b) {
                                if (a.allDay != b.allDay && Math.abs(a.start - b.start) < 86400000L) return a.allDay ? -1 : 1;
                                return a.start < b.start ? -1 : a.start > b.start ? 1 : 0;
                            }
                        });
                    }
                } catch (Exception e) { problem = "COULD NOT READ THE CALENDAR"; }
                final String pr = problem; final String[] hl = help, nm2 = names;
                runOnUiThread(new Runnable() {
                    public void run() {
                        agendaBusy = false;
                        if (pr == null) { agenda = out; agendaNames = nm2; agendaAt = android.os.SystemClock.uptimeMillis(); renderNow(); }
                        if (openSheet != calendarSheet) return;
                        if (pr != null) calendarSheet.setProblem(pr, hl); else calendarSheet.setEvents(out, nm2);
                    }
                });
            }
        }, "Calendar").start();
    }

    // ---------- temperature + air con sheets ----------

    private float numF(String eid) {
        try { return Float.parseFloat(ha.state(eid)); } catch (Exception e) { return Float.NaN; }
    }

    /** Push current readings into whichever of the two sheets is open. */
    private void feedSheets() {
        if (openSheet == tempSheet) {
            String[] t = new String[TEMP_IDS.length], h = new String[TEMP_IDS.length];
            for (int i = 0; i < TEMP_IDS.length; i++) {
                float v = numF(TEMP_IDS[i]);
                t[i] = Float.isNaN(v) ? "--" : (Math.round(v * 10) / 10f) + "\u00B0";
                float hv = HUM_IDS[i] == null ? Float.NaN : numF(HUM_IDS[i]);
                h[i] = Float.isNaN(hv) ? null : Math.round(hv) + "%";
            }
            tempSheet.setNow(t, h);
        } else if (openSheet == airSheet && E_AIR.length() > 0) {
            airSheet.setState(ha.state(E_AIR), (float) ha.attrNum(E_AIR, "temperature", Double.NaN), numF(E_AIR_ROOM));
        }
    }

    private void loadSpark(final String eid, final SparkCb cb) {
        final long end = System.currentTimeMillis(), start = end - 24L * 3600000L;
        final HaWs.HistoryCb deliver = new HaWs.HistoryCb() {
            public void onHistory(final long[] t, final String[] s) {
                final Spark sp = Spark.from(t, s, start, end);
                runOnUiThread(new Runnable() { public void run() { cb.got(sp); } });
            }
        };
        // 5-minute statistics first: some sensors log ~21,000 raw readings a day, far too much to parse here
        ha.stats(eid, start, new HaWs.HistoryCb() {
            public void onHistory(long[] t, String[] s) {
                if (t != null && t.length > 1) deliver.onHistory(t, s); else ha.history(eid, start, deliver);
            }
        });
    }
    private interface SparkCb { void got(Spark s); }

    @Override public void insideInfo() {
        if (ha == null || openSheet != null || TEMP_IDS.length == 0) return;
        tempSheet.open(TEMP_NAMES, TEMP_OUTSIDE, accentNow);
        showSheet(tempSheet);
        feedSheets();
        for (int i = 0; i < TEMP_IDS.length; i++) {
            final int k = i;
            loadSpark(TEMP_IDS[i], new SparkCb() { public void got(Spark s) { if (openSheet == tempSheet) tempSheet.setSeries(k, s); } });
        }
    }

    @Override public void airInfo() {
        if (ha == null || openSheet != null || E_AIR.length() == 0) return;
        JSONArray m = ha.attrArr(E_AIR, "hvac_modes");
        String[] modes = new String[m == null ? 0 : m.length()];
        for (int i = 0; i < modes.length; i++) modes[i] = m.optString(i);
        airSheet.open(AIR_ROOM, modes, (float) ha.attrNum(E_AIR, "min_temp", 16), (float) ha.attrNum(E_AIR, "max_temp", 30));
        showSheet(airSheet);
        feedSheets();
        if (E_AIR_ROOM.length() > 0) loadSpark(E_AIR_ROOM, new SparkCb() { public void got(Spark s) { if (openSheet == airSheet) airSheet.setHistory(s); } });
    }

    @Override public void airMode(String mode) {
        try { ha.callService("climate", "set_hvac_mode", E_AIR, new JSONObject().put("hvac_mode", mode)); } catch (Exception e) {}
    }

    @Override public void airTarget(float t) {
        try { ha.callService("climate", "set_temperature", E_AIR, new JSONObject().put("temperature", t)); } catch (Exception e) {}
    }

    // ---------- colour sheet ----------

    private int lightColorNow(int i) {
        JSONArray rgb = ha == null ? null : ha.attrArr(LIGHTS[i], "rgb_color");
        if (rgb == null || rgb.length() < 3) return 0;
        return 0xFF000000 | (rgb.optInt(0) << 16) | (rgb.optInt(1) << 8) | rgb.optInt(2);
    }

    @Override public void lightColor(int i) {
        if (ha == null || openSheet != null) return;
        String id = LIGHTS[i];
        boolean on = "on".equals(ha.state(id));
        double br = ha.attrNum(id, "brightness", -1);
        boolean white = "color_temp".equals(ha.attrStr(id, "color_mode"));
        int kNow = white ? (int) Math.round(ha.attrNum(id, "color_temp_kelvin", 0)) : 0;
        sheet.open(i, LIGHT_NAMES[i], (int) ha.attrNum(id, "min_color_temp_kelvin", 2200), (int) ha.attrNum(id, "max_color_temp_kelvin", 6500),
                on ? lightColorNow(i) : 0, kNow, on && br > 0 ? (float) (br / 255.0) : 1f);
        showSheet(sheet);
    }

    @Override public void transitInfo(int row) {
        if (openSheet != null || !FrameConfig.get().board) return;     // no board data: the deck's rows are all there is
        station.setNight(effNight());
        station.open(row);
        openSheet = station;
        handler.removeCallbacks(sheetIdle); handler.postDelayed(sheetIdle, SHEET_IDLE_MS);
        station.setVisibility(View.VISIBLE);
        station.setTranslationY(stage.getHeight() > 0 ? stage.getHeight() : 640);
        slide(station, 0f, 340, new DecelerateInterpolator(1.8f), new Runnable() { public void run() {
            if (openSheet == station) { deckCol.setVisibility(View.INVISIBLE); sky.pause(); }   // nothing underneath needs drawing now
        } });
    }

    // ---------- sliding things in and out, on the paced beat ----------

    private final java.util.HashMap<View, Pace.Anim> moving = new java.util.HashMap<View, Pace.Anim>();

    private void stopMoving(View v) { Pace.Anim a = moving.remove(v); if (a != null) a.stop(); }

    /** Slide a view to a vertical offset; whatever was already moving it is dropped (and its end action with it). */
    private void slide(final View v, final float to, long ms, android.animation.TimeInterpolator ease, Runnable end) {
        stopMoving(v);
        final float from = v.getTranslationY();
        moving.put(v, Pace.animate(new Pace.Step() { public void at(float k) { v.setTranslationY(from + (to - from) * k); } }, 0, ms, ease, end));
    }

    @Override public void stationDone() { closeSheet(true); }

    @Override public void personInfo(final int i) {
        if (ha == null || openSheet != null) return;
        personSheet.open((Anon.on ? Anon.people(PERSONS.length) : PERSON_NAMES)[i], accentNow);
        showSheet(personSheet);
        ha.history(PERSONS[i], PersonSheet.historyStart(System.currentTimeMillis()), new HaWs.HistoryCb() {
            public void onHistory(final long[] t, final String[] s) {
                runOnUiThread(new Runnable() { public void run() { if (openSheet == personSheet) personSheet.setHistory(t, s); } });
            }
        });
    }

    private void openThemes() {
        if (openSheet != null) closeSheet(false);
        boolean night = effNight();
        int n = Skin.THEMES.length;
        int[] f = new int[n], k = new int[n];
        for (int i = 0; i < n; i++) {
            Skin t = i == 0 ? (autoSkin != null ? autoSkin : Skin.of(effCond(), night, Double.NaN)) : Skin.theme(i, night);
            f[i] = t.field; k[i] = t.ink;
        }
        themeSheet.open(f, k, theme);
        showSheet(themeSheet);
    }

    @Override public void themePicked(int index, float swatchX) {
        theme = index;
        getPreferences(MODE_PRIVATE).edit().putInt("theme", theme).apply();
        sky.setWipeOrigin(swatchX, sky.getHeight());            // the colour rises from above the swatch
        renderNow();
    }

    private final Runnable sheetIdle = new Runnable() { public void run() { closeSheet(true); } };

    private void showSheet(final View v) {
        openSheet = v;
        handler.removeCallbacks(sheetIdle); handler.postDelayed(sheetIdle, SHEET_IDLE_MS);
        v.setVisibility(View.VISIBLE);
        v.setTranslationY(bottom.getHeight() > 0 ? bottom.getHeight() : 340);
        slide(v, 0f, 380, new OvershootInterpolator(0.9f), new Runnable() { public void run() {
            if (openSheet == v) deck.setVisibility(View.INVISIBLE);                             // covered: nothing to draw
        } });
    }

    @Override public void sheetKelvin(int i, int k) {
        try { lightCmd(i, new JSONObject().put("color_temp_kelvin", k)); } catch (Exception e) {}
    }

    @Override public void sheetRgb(int i, int rgb) {
        try {
            JSONArray a = new JSONArray().put((rgb >> 16) & 0xFF).put((rgb >> 8) & 0xFF).put(rgb & 0xFF);
            lightCmd(i, new JSONObject().put("rgb_color", a));
        } catch (Exception e) {}
    }

    @Override public void sheetLevel(int i, int pct) {
        try { lightCmd(i, new JSONObject().put("brightness_pct", pct)); } catch (Exception e) {}
    }

    @Override public void sheetDone() { closeSheet(true); }

    private void closeSheet(boolean animate) {
        final View v = openSheet;
        if (v == null) return;
        openSheet = null;
        if (v == station) {                                         // the board slides back down off the whole screen
            station.close();
            deckCol.setVisibility(View.VISIBLE);
            if (!dimmed) sky.resume();
            stopMoving(station);
            if (!animate) { station.setVisibility(View.GONE); station.hidden(); return; }
            slide(station, stage.getHeight(), 260, new android.view.animation.AccelerateInterpolator(1.4f),
                    new Runnable() { public void run() { if (openSheet != station) { station.setVisibility(View.GONE); station.hidden(); } } });
            return;
        }
        deck.setVisibility(View.VISIBLE);
        stopMoving(v);
        if (!animate) { v.setVisibility(View.GONE); return; }
        slide(v, bottom.getHeight(), 240, new DecelerateInterpolator(), new Runnable() { public void run() { if (openSheet != v) v.setVisibility(View.GONE); } });
    }

    // ---------- data -> UI ----------

    @Override public void onUpdate() { haAnswered = true; runOnUiThread(render); }
    private volatile boolean haAnswered;        // the house has sent its state at least once
    private final Runnable render = new Runnable() { public void run() { renderNow(); if (splash != null && haAnswered) splash.ready(); } };

    private String pretty(String s) {
        if (s == null || s.length() == 0) return "";
        if (s.equals("partlycloudy")) return "PARTLY CLOUDY";
        if (s.equals("clear-night")) return "CLEAR";
        if (s.equals("lightning-rainy")) return "THUNDERSTORM";
        if (s.equals("lightning")) return "LIGHTNING";
        if (s.equals("snowy-rainy")) return "SLEET";
        if (s.equals("windy-variant")) return "WINDY";
        if (s.equals("pouring")) return "HEAVY RAIN";
        if (s.equals("rainy")) return "RAIN";
        if (s.equals("snowy")) return "SNOW";
        return s.replace('-', ' ').replace('_', ' ').toUpperCase(Locale.US);
    }

    private String num(String eid) {
        String s = ha.state(eid);
        if (s == null || s.equals("unknown") || s.equals("unavailable")) return "--";
        try { return String.valueOf(Math.round(Double.parseDouble(s))); } catch (Exception e) { return s; }
    }

    private static long isoMs(String iso) throws Exception {
        SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
        in.setTimeZone(TimeZone.getTimeZone("UTC"));
        return in.parse(iso.substring(0, 19)).getTime();        // HA sends these in UTC (+00:00)
    }

    private String sunT(String attr) {
        try {
            String ns = ha.attrStr(E_SUN, attr);
            if (ns == null || ns.length() < 19) return "--";
            return new SimpleDateFormat("h:mma", Locale.US).format(new Date(isoMs(ns)));
        } catch (Exception e) { return "--"; }
    }

    private String compass(double deg) {
        String[] d = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        return d[(int) Math.round(((deg % 360) + 360) % 360 / 45.0) % 8];
    }

    /** Effective condition: real weather, or `adb shell setprop debug.frame.wx "<cond> [night] [golden|dusk]"` for previews. */
    private String effCond() {
        if (wxOverride.length() > 0) return wxOverride.split(" ")[0];
        String c = ha == null ? null : ha.state(E_WEATHER);
        return c == null ? "" : c;
    }

    private boolean effNight() {
        if (wxOverride.length() > 0) return wxOverride.contains("night");
        return ha != null && "below_horizon".equals(ha.state(E_SUN));
    }

    /** Feed the 12-hour bar from HA's hourly forecast; returns the one-line rain summary for the data label. */
    private String pushOutlook() {
        JSONArray f = ha.hourly();
        long hourStart = System.currentTimeMillis() / 3600000L * 3600000L;
        int[] hrs = new int[OUTLOOK_HOURS], tmp = new int[OUTLOOK_HOURS];
        float[] rain = new float[OUTLOOK_HOURS];
        int n = 0;
        Calendar cal = Calendar.getInstance();
        for (int i = 0; i < f.length() && n < OUTLOOK_HOURS; i++) {
            JSONObject o = f.optJSONObject(i);
            if (o == null) continue;
            try {
                long ms = isoMs(o.optString("datetime"));
                if (ms < hourStart) continue;
                cal.setTimeInMillis(ms);
                hrs[n] = cal.get(Calendar.HOUR_OF_DAY);
                tmp[n] = (int) Math.round(o.optDouble("temperature", 0));
                rain[n] = (float) o.optDouble("precipitation", 0);
                n++;
            } catch (Exception e) { /* skip malformed entry */ }
        }
        if (n < OUTLOOK_HOURS) {
            hrs = java.util.Arrays.copyOf(hrs, n); tmp = java.util.Arrays.copyOf(tmp, n); rain = java.util.Arrays.copyOf(rain, n);
        }
        sky.setForecast(hrs, tmp, rain);
        if (n == 0) return null;
        int first = -1;
        for (int i = 0; i < n; i++) if (rain[i] > 0.05f) { first = i; break; }
        if (first < 0) return "NONE " + n + "H";
        if (first == 0) return (Math.round(rain[0] * 10) / 10f) + "MM/H";       // raining now: the rate (kept short: this label sits beside the clouds)
        return "FROM " + SkyView.hourLabel(hrs[first], true);
    }

    private void renderNow() {
        if (ha == null) return;
        boolean motion = "on".equals(ha.state(E_MOTION));
        if (motion && !motionWas && !manualOff) resetIdle();       // someone walked into the hallway: wake / stay awake
        motionWas = motion;
        applyBrightness();
        updateAlerts();
        String cnd = effCond();
        boolean night = effNight();

        double wt = ha.attrNum(E_WEATHER, "temperature", Double.NaN);
        dgTemp.setText((Double.isNaN(wt) ? num(E_OUTTEMP) : String.valueOf(Math.round(wt))) + "°");
        String hilo = "";
        JSONObject today = ha.daily().optJSONObject(0);
        if (today != null && today.has("temperature") && today.has("templow"))
            hilo = "  ↑" + Math.round(today.optDouble("temperature")) + " ↓" + Math.round(today.optDouble("templow"));
        tvCond.setText(pretty(cnd) + hilo);

        String rainSum = pushOutlook();
        int hum = (int) Math.round(ha.attrNum(E_WEATHER, "humidity", 0));
        int ws = (int) Math.round(ha.attrNum(E_WEATHER, "wind_speed", 0));
        String wu = ha.attrStr(E_WEATHER, "wind_speed_unit");
        double cc = ha.attrNum(E_WEATHER, "cloud_coverage", Double.NaN);
        double brg = ha.attrNum(E_WEATHER, "wind_bearing", Double.NaN);
        List<String> a = new ArrayList<String>();
        if (!Double.isNaN(cc)) a.add("CLOUDS:" + Math.round(cc) + "%");
        a.add("HUM:" + hum + "%");
        a.add("WIND:" + ws + (wu == null ? "KM/H" : wu.toUpperCase(Locale.US)) + (Double.isNaN(brg) ? "" : " " + compass(brg)));
        if (rainSum != null) a.add("RAIN:" + rainSum);
        sky.setInfo(a.toArray(new String[0]), new String[]{"RISE:" + sunT("next_rising"), "SET:" + sunT("next_setting")});

        // skin: a colour poster for the weather; the deck only borrows its accent
        double elev = wxOverride.length() > 0 ? (wxOverride.contains("golden") ? 3.0 : wxOverride.contains("dusk") ? -4.0 : Double.NaN) : ha.attrNum(E_SUN, "elevation", Double.NaN);
        autoSkin = Skin.of(cnd, night, elev);
        int th = themeOverride >= 0 ? themeOverride : theme;
        Skin skin = th == 0 ? autoSkin : Skin.theme(th, night);
        sky.setWeather(cnd, skin, (float) Math.min(1.0, ws / 45.0));
        station.setWeather(cnd);
        if (skinNow == null) paintSkin(skin);                     // first frame: no transition
        else if (!skin.same(skinTarget)) {                       // colours changed: ease everything across with the wipe
            skinA = skinNow; skinB = skin; skinT0 = android.os.SystemClock.uptimeMillis();
            Pace.cancel(skinStep); Pace.post(skinStep);
        }
        skinTarget = skin;

        // lights (rooms)
        int n = LIGHTS.length;
        boolean[] on = new boolean[n], av = new boolean[n];
        float[] lv = new float[n];
        int[] colr = new int[n];
        for (int i = 0; i < n; i++) {
            String st = ha.state(LIGHTS[i]);
            av[i] = st != null && !st.equals("unavailable");
            on[i] = "on".equals(st);
            double br = ha.attrNum(LIGHTS[i], "brightness", -1);
            lv[i] = on[i] ? (br > 0 ? (float) (br / 255.0) : 1f) : 0f;
            colr[i] = on[i] ? lightColorNow(i) : 0;
        }
        deck.setLights(LIGHT_NAMES, on, lv, av, colr);

        boolean[] home = new boolean[PERSONS.length];
        for (int i = 0; i < PERSONS.length; i++) home[i] = "home".equals(ha.state(PERSONS[i]));
        deck.setPeople(Anon.on ? Anon.people(PERSONS.length) : PERSON_NAMES, home);

        String bs = ha.state(E_BALCONY);
        boolean bOpen = "on".equals(bs);
        String as = ha.state(E_AIR);
        boolean aOn = as != null && !as.equals("off") && !as.equals("unavailable") && !as.equals("unknown");
        String airTxt = as == null || as.equals("unavailable") ? "N/A"
                : aOn ? as.toUpperCase(Locale.US) + " " + Math.round(ha.attrNum(E_AIR, "temperature", 0)) + "°" : "OFF";
        if (transit != null) {
            deck.setTransit(transit.board());
            int active = 0;
            for (Transit.Alert al : transit.alerts()) if (al.activeNow()) active++;
            deck.setStatus(ha.online(), transit.trainFresh(), transit.busFresh(), active, ha.dry());
            updateNextLine();
        }
        station.setNight(night);
        if (openSheet == station) station.refresh();
        if (openSheet == sheet) sheet.invalidate();
        feedSheets();
        deck.setHouse(num(E_INSIDE) + "°", bs == null ? "--" : bOpen ? "OPEN" : "CLOSED", bOpen, airTxt, aOn);
    }

    private static boolean sameDay(long a, long b) {
        Calendar x = Calendar.getInstance(), y = Calendar.getInstance();
        x.setTimeInMillis(a); y.setTimeInMillis(b);
        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR);
    }

    /** "9AM", "12:30PM". */
    private static String hm(long t) {
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(t);
        int h = c.get(Calendar.HOUR_OF_DAY), m = c.get(Calendar.MINUTE), h12 = h % 12 == 0 ? 12 : h % 12;
        return h12 + (m == 0 ? "" : ":" + (m < 10 ? "0" : "") + m) + (h < 12 ? "AM" : "PM");
    }

    /**
     * The line above the conditions: your next calendar event, and for work the bus to catch — the latest
     * town centre bus that reaches the bus loop at least 20 minutes before the shift, as "leave in N min".
     */
    private void updateNextLine() {
        long now = System.currentTimeMillis();
        CalendarSheet.Event next = null, live = null;
        for (CalendarSheet.Event e : agenda) {
            if (e.allDay || e.end <= now) continue;
            if (e.start <= now) { if (live == null) live = e; continue; }
            if (next == null || e.start < next.start) next = e;
        }
        String text = ""; int tint = 0; int markRow = -1; long markWhen = 0;
        if (next != null && next.start - now < 6L * 86400000L) {
            String title = next.title.toUpperCase(Locale.US);
            if (title.length() > 18) title = title.substring(0, 17).trim() + "\u2026";
            String when = (sameDay(next.start, now) ? "" : new SimpleDateFormat("EEE", Locale.US).format(new Date(next.start)).toUpperCase(Locale.US) + " ") + hm(next.start);
            text = title + " " + when;
            if (WORK_WORD.length() > 0 && WORK_ROW >= 0 && title.contains(WORK_WORD) && next.start - now < 18L * 3600000L) {
                long walk = Transit.WALK_S[WORK_ROW] * 1000L;
                Transit.Dep d = transit.latestArriving(WORK_ROW, next.start - WORK_EARLY_MS);
                long leave = d == null ? -1 : d.when - walk - now;
                if (d != null && leave >= 0) {
                    String bus = d.line() + " AT " + hm(d.when);
                    markRow = WORK_ROW; markWhen = d.when;
                    if (leave < 60000) { text = "LEAVE NOW FOR " + title + " \u00B7 " + bus; tint = GO; }
                    else if (leave < 3L * 3600000L) text = title + " " + when + " \u00B7 LEAVE IN " + (leave < 100 * 60000L ? (leave / 60000) + " MIN" : (leave / 3600000) + "H " + (leave / 60000 % 60) + "M") + " \u00B7 " + bus;
                    else text = title + " " + when + " \u00B7 LEAVE " + hm(d.when - walk);
                } else {                                             // no bus gets you there 20 minutes early any more
                    Transit.Dep f = transit.firstArriving(WORK_ROW, now + walk);
                    if (f != null) {
                        markRow = WORK_ROW; markWhen = f.when;
                        text = title + " " + when + " \u00B7 GO NOW \u00B7 " + f.line() + " GETS IN " + hm(f.arrAt);
                        tint = HOT;
                    }
                }
            }
        } else if (live != null) text = live.title.toUpperCase(Locale.US) + " UNTIL " + hm(live.end);
        if (!text.equals(tvNext.getText().toString())) tvNext.setText(text);
        if (tint != nextTint) { nextTint = tint; if (skinNow != null) tvNext.setTextColor(tint != 0 ? tint : skinNow.ink); }
        deck.setMark(markRow, markWhen);
    }

    // ---------- forecast sheet (tap the temperature) ----------

    private void openForecast() {
        if (ha == null || openSheet != null) return;
        JSONArray hrs = ha.hourly(), days = ha.daily();
        long hourStart = System.currentTimeMillis() / 3600000L * 3600000L;
        int n = 0;
        long[] at = new long[25]; float[] tp = new float[25], rn = new float[25];
        for (int i = 0; i < hrs.length() && n < 25; i++) {
            JSONObject o = hrs.optJSONObject(i);
            try {
                long ms = isoMs(o.optString("datetime"));
                if (ms < hourStart) continue;
                at[n] = ms; tp[n] = (float) o.optDouble("temperature", 0); rn[n] = (float) o.optDouble("precipitation", 0); n++;
            } catch (Exception e) { /* skip */ }
        }
        int m = Math.min(6, days.length());
        String[] dn = new String[m], dc = new String[m], dr = new String[m], di = new String[m]; int[] hi = new int[m], lo = new int[m];
        for (int i = 0; i < m; i++) {
            JSONObject o = days.optJSONObject(i);
            long ms = 0; try { ms = isoMs(o.optString("datetime")); } catch (Exception e) { /* keep 0 */ }
            dn[i] = i == 0 ? "TODAY" : new SimpleDateFormat("EEE", Locale.US).format(new Date(ms)).toUpperCase(Locale.US);
            di[i] = o.optString("condition");
            dc[i] = pretty(di[i]);
            hi[i] = (int) Math.round(o.optDouble("temperature", 0)); lo[i] = (int) Math.round(o.optDouble("templow", 0));
            double r = o.optDouble("precipitation", 0);
            dr[i] = r > 0.05 ? (r >= 10 ? String.valueOf(Math.round(r)) : String.valueOf(Math.round(r * 10) / 10.0)) + "MM" : null;
        }
        forecastSheet.open(java.util.Arrays.copyOf(at, n), java.util.Arrays.copyOf(tp, n), java.util.Arrays.copyOf(rn, n), dn, di, dc, hi, lo, dr, accentNow);
        showSheet(forecastSheet);
    }

    // ---------- alerts ----------

    private static FrameLayout.LayoutParams cardParams(boolean full) {
        if (full) return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(AlertCard.W), Math.round(AlertCard.H));
        lp.gravity = Gravity.END | Gravity.TOP; lp.rightMargin = 40; lp.topMargin = 118;
        return lp;
    }

    /** Follow sensor.home_alerts: the card (or the emergency poster), the open sheet, and anything new to announce. */
    private void updateAlerts() {
        int ink = skinNow != null ? skinNow.ink : 0xFF000000;
        boolean changed = alerts.update(ha.state(E_ALERTS), ha.attrs(E_ALERTS), alertPreview);
        if (!changed && ink == alertInk) return;
        alertInk = ink;
        Alerts.Alert a = alerts.shown();
        if (a == null) {
            if (alertCard.getVisibility() == View.VISIBLE)
                alertCard.animate().alpha(0f).setDuration(260).withEndAction(new Runnable() { public void run() { if (alerts.shown() == null) alertCard.setVisibility(View.GONE); } });
        } else {
            boolean full = a.level >= 3 && !a.near;
            if (full != alertCard.isFull() || alertCard.getLayoutParams() == null) alertCard.setLayoutParams(cardParams(full));
            alertCard.set(a, alerts.list.size() - 1, full, ink);
            if (alertCard.getVisibility() != View.VISIBLE) {
                alertCard.setAlpha(0f); alertCard.setVisibility(View.VISIBLE);
                alertCard.animate().alpha(1f).setDuration(320).withEndAction(null);
            }
        }
        if (openSheet == alertSheet) alertSheet.refresh();
        if (changed) announceNew();
    }

    /**
     * Sound the alarm once for each new Watch and Act or Emergency Warning for the house. Emergency
     * Warnings at any hour, and they wake the screen even if it was switched off by hand; Watch and Act between 7 am
     * and 10 pm (one that arrives in the night is said at 7 if it is still current), and not while the screen has been
     * switched off by hand. Advice and nearby alerts are only shown. What has been said is remembered across restarts.
     */
    private void announceNew() {
        if (!haAnswered || voice == null) return;
        SharedPreferences sp = getPreferences(MODE_PRIVATE);
        JSONObject said;
        try { said = new JSONObject(sp.getString("alerts_said", "{}")); } catch (Exception e) { said = new JSONObject(); }
        long now = System.currentTimeMillis();
        int hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        boolean quiet = hr < 7 || hr >= 22, dirty = false;
        for (Alerts.Alert a : alerts.list) {
            if (a.near || a.level < 2) continue;
            String key = a.id + "#" + a.level;
            if (said.has(key)) continue;
            if (a.level < 3 && quiet) continue;                      // said in the morning instead, if it is still current
            try { said.put(key, now); } catch (Exception ignored) {}
            dirty = true;
            if (a.level < 3 && manualOff) continue;
            android.util.Log.i("FRAME", "alert: announcing " + Alerts.LEVEL_NAME[a.level] + " " + a.title);
            resetIdle();                                              // wakes the screen (and clears a manual switch-off)
            voice.announce(a.level);
        }
        if (!dirty) return;
        java.util.Iterator<String> it = said.keys();
        java.util.List<String> old = new java.util.ArrayList<String>();
        while (it.hasNext()) { String k = it.next(); if (now - said.optLong(k) > 7L * 86400000L) old.add(k); }
        for (String k : old) said.remove(k);
        sp.edit().putString("alerts_said", said.toString()).apply();
    }

    private void openAlerts() {
        if (openSheet == station) return;
        if (openSheet != null) closeSheet(false);
        alertSheet.open(alerts);
        showSheet(alertSheet);
    }

    private void paintSkin(Skin s) {
        skinNow = s;
        tvClock.setTextColor(s.ink); tvCond.setTextColor(s.ink);
        tvNext.setTextColor(nextTint != 0 ? nextTint : s.ink);
        tvDate.setTextColor(s.sub());
        dgTemp.setInk(s.ink, s.field);
        deck.setAccent(s.accent);
        accentNow = s.accent;
    }

    private final Runnable skinStep = new Runnable() {
        public void run() {
            float t = Math.min(1f, (android.os.SystemClock.uptimeMillis() - skinT0) / 750f);
            float e = 1f - (1f - t) * (1f - t) * (1f - t);
            paintSkin(Skin.mix(skinA, skinB, e));
            if (t < 1f) Pace.post(this);
        }
    };

    /** debug.frame.theme: a theme's name or position ("" = use the saved choice). */
    private static int themeIndex(String v) {
        if (v.length() == 0) return -1;
        for (int i = 0; i < Skin.THEMES.length; i++) if (Skin.THEMES[i].equalsIgnoreCase(v)) return i;
        try { int i = Integer.parseInt(v); return i >= 0 && i < Skin.THEMES.length ? i : -1; } catch (Exception e) { return -1; }
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            Date now = new Date();
            String hm = new SimpleDateFormat("h:mm", Locale.US).format(now);
            SpannableString clock = new SpannableString(hm + " " + new SimpleDateFormat("a", Locale.US).format(now).toUpperCase(Locale.US));
            clock.setSpan(new RelativeSizeSpan(0.36f), hm.length(), clock.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            // After a power cut the frame starts with its clock months out until the network sets it: show no time rather than a wrong one.
            boolean set = now.getTime() > CLOCK_SET_MS;
            tvClock.setText(set ? clock : "");
            tvDate.setText(set ? new SimpleDateFormat("EEE d MMM", Locale.US).format(now).toUpperCase(Locale.US) : "");
            // preview hooks, set with `adb shell setprop`: weather, theme, and rehearsal mode (controls act on a local copy only)
            wxOverride = Sys.prop("debug.frame.wx");
            themeOverride = themeIndex(Sys.prop("debug.frame.theme"));
            if (ha != null) ha.setDry("1".equals(Sys.prop("debug.frame.dry")));
            String mo = Sys.prop("debug.frame.motion");                    // rehearsal only: pretend the hallway sensor is "on" / "off"
            if (ha != null && mo.length() > 0 && E_MOTION.length() > 0) ha.pretend(E_MOTION, mo);
            alertPreview = Sys.prop("debug.frame.alert");                   // a made-up alert in front of the real ones
            String again = Sys.prop("debug.frame.enter");                  // any new value replays the wake choreography
            if (!again.equals(enterSeen)) { enterSeen = again; if (again.length() > 0 && !dimmed) playEntrance(); }
            renderNow();
            long skew = System.currentTimeMillis() - android.os.SystemClock.uptimeMillis();
            if (wallSkew != Long.MIN_VALUE && Math.abs(skew - wallSkew) > 30000) {     // the clock has been set: what was read under the old one is for the wrong day
                android.util.Log.i("FRAME", "clock changed by " + (skew - wallSkew) / 1000 + " s: reloading the calendar");
                agendaAt = 0; agendaTried = 0;
                if (transit != null) transit.clockChanged();
            }
            wallSkew = skew;
            if (!dimmed) agendaIfDue();
            handler.postDelayed(this, 5000 - System.currentTimeMillis() % 5000 + 20);     // on the 5-second marks, so the minute turns on time
        }
    };

    // ---------- wake choreography ----------

    private void playEntrance() {
        sky.enter(); dgTemp.enter(); deck.enter();
        View[] fade = {tvClock, tvDate, tvNext, tvCond};
        for (int i = 0; i < fade.length; i++) {
            final View f = fade[i];
            stopMoving(f);
            f.setAlpha(0f); f.setTranslationY(14f);
            moving.put(f, Pace.animate(new Pace.Step() { public void at(float k) { f.setAlpha(k); f.setTranslationY(14f * (1f - k)); } },
                    160 + i * 90, 420, new DecelerateInterpolator(1.6f), null));
        }
    }

    // ---------- idle dim ----------

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            resetIdle();
            if (openSheet != null) { handler.removeCallbacks(sheetIdle); handler.postDelayed(sheetIdle, SHEET_IDLE_MS); }
        }
        return super.dispatchTouchEvent(ev);
    }

    private void resetIdle() {
        if (dimmed) wake();
        handler.removeCallbacks(idleDim);
        handler.postDelayed(idleDim, IDLE_MS);
    }

    private final Runnable idleDim = new Runnable() {
        public void run() {
            if (ha != null && "on".equals(ha.state(E_MOTION))) {     // someone is still there
                android.util.Log.i("FRAME", "idle: staying awake, hallway motion is on");
                handler.postDelayed(this, 15000); return;
            }
            android.util.Log.i("FRAME", "idle: screen off");
            sleepNow(false);
        }
    };

    /** Blank the panel: black overlay, everything paused, backlight power cut (at once, or after Android has dimmed it). */
    private void sleepNow(boolean atOnce) {
        dimmed = true;
        closeSheet(false);
        if (sky != null) sky.pause();
        if (deck != null) deck.setAwake(false);
        if (transit != null) transit.setActive(false);
        dimOverlay.setVisibility(View.VISIBLE);
        setBrightness(0f); brightNow = -2f;
        // Brightness 0 still leaves the backlight glowing; cut its power once Android has finished dimming.
        handler.removeCallbacks(backlightOff);
        if (atOnce) backlightOff.run(); else handler.postDelayed(backlightOff, 700);
    }

    // ---------- the power key ----------

    private final BroadcastReceiver powerRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { powerKey(); }
    };

    /**
     * The power key on the back puts Android to sleep, and a sleeping tablet ignores both touch and the hallway
     * sensor: the frame would stay dead until someone found the key again. So the key is treated as a screen
     * switch instead. Android is brought straight back and the panel is blanked (or lit) by the app itself.
     * Switched off this way it stays off, whatever moves in the hallway, until it is touched or the key is pressed again.
     */
    private void powerKey() {
        long now = android.os.SystemClock.uptimeMillis();
        boolean bounce = now - powerKeyAt < 1500;                 // never let a sleep/wake echo flip the state twice
        powerKeyAt = now;
        if (!bounce) {
            boolean wasOff = dimmed;
            android.util.Log.i("FRAME", "power key: screen " + (wasOff ? "on" : "off"));
            if (wasOff) resetIdle();
            else { manualOff = true; handler.removeCallbacks(idleDim); sleepNow(true); }
        }
        wakeAndroid();
    }

    /** Bring Android's own display state back to "on" (the window's KEEP_SCREEN_ON holds it there). */
    private void wakeAndroid() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "frame:wake");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(4000);
        } catch (Exception e) { root("input keyevent 224"); }
    }

    private final Runnable backlightOff = new Runnable() {
        public void run() { if (dimmed) root("echo 0 > " + BACKLIGHT + "/brightness; echo 4 > " + BACKLIGHT + "/bl_power"); }
    };

    /** Run a command in the long-lived root shell (restarted if it has died). */
    private synchronized void root(String cmd) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (rootShell == null) rootShell = Runtime.getRuntime().exec("su").getOutputStream();
                rootShell.write((cmd + "\n").getBytes()); rootShell.flush();
                return;
            } catch (Exception e) { rootShell = null; }
        }
    }

    /**
     * Awake brightness is never adjusted by the app (the owner does not want it changed): it is always the
     * device's own setting. This only puts that level back after the idle backlight cut-off.
     */
    private void applyBrightness() {
        if (dimmed) return;
        float b = -1f;
        if (b != brightNow) { brightNow = b; setBrightness(b); root("echo " + sysfsLevel(b) + " > " + BACKLIGHT + "/brightness"); }
    }

    /** Kernel backlight value (0-255) for a window brightness (negative = use the system setting). */
    private int sysfsLevel(float b) {
        if (b < 0f) {
            try { return Math.max(30, android.provider.Settings.System.getInt(getContentResolver(), android.provider.Settings.System.SCREEN_BRIGHTNESS)); }
            catch (Exception e) { return 255; }
        }
        return Math.max(20, Math.round(b * 255f));
    }

    private void wake() {
        android.util.Log.i("FRAME", "wake (motion=" + (ha == null ? "?" : ha.state(E_MOTION)) + ")");
        dimmed = false; manualOff = false;
        handler.removeCallbacks(backlightOff);
        root("echo 0 > " + BACKLIGHT + "/bl_power");
        dimOverlay.setVisibility(View.GONE);
        if (sky != null) sky.resume();
        if (deck != null) deck.setAwake(true);
        if (transit != null) transit.setActive(true);
        setBrightness(-1f); brightNow = -2f; applyBrightness();
        playEntrance();
        agendaIfDue();
    }

    private void setBrightness(float b) {
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = b;
            getWindow().setAttributes(lp);
        } catch (Exception ignored) {}
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
              | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
              | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) hideSystemUi(); }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) { closeSheet(true); return true; }
        return super.onKeyDown(keyCode, event);
    }

    private void applyPerformance() {
        new Thread(new Runnable() {
            public void run() {
                try {
                    Process p = Runtime.getRuntime().exec("su");
                    OutputStream os = p.getOutputStream();
                    os.write(("for c in 0 1 2 3; do "
                        + "echo performance > /sys/devices/system/cpu/cpu$c/cpufreq/scaling_governor 2>/dev/null; "
                        + "cat /sys/devices/system/cpu/cpu$c/cpufreq/cpuinfo_max_freq 2>/dev/null > "
                        + "/sys/devices/system/cpu/cpu$c/cpufreq/scaling_min_freq 2>/dev/null; done\nexit\n").getBytes());
                    os.flush(); os.close(); p.waitFor();
                } catch (Exception ignored) {}
            }
        }).start();
    }
}
