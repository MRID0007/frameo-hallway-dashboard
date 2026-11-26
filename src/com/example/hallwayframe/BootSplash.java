package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * The last act of the boot splash. While Android starts, the frame plays a boot animation (tools/bootpack.py): the
 * station at night, a city train running in and then waiting at the platform with four pips filling above it. The
 * frame's boot player cannot play an ending, so the app does: it opens on the very same picture, put together from
 * the same three layers (the precinct, the train, and whatever stands in front of the track), keeps the pips going
 * until the house has answered, then lets the train leave for the city and fades away over the dashboard.
 *
 * Android shows the same picture as the app's window background while the app is starting (res/values/styles.xml),
 * so the splash is there on every start: in full when the app starts soon after power-on (or with
 * `adb shell setprop debug.frame.boot 1`, for a look); otherwise it only fades into the dashboard.
 */
final class BootSplash extends View {
    interface Host {
        /** The dashboard is about to show through: start drawing it. */
        void onSplashReveal();
        /** The splash has finished and can be taken away. */
        void onSplashGone();
    }

    private static final long SOON_MS = 180000;        // "just switched on": the app started within three minutes of power-on
    private static final long MIN_HOLD_MS = 1300;      // long enough to see that the picture carried over
    private static final long MAX_HOLD_MS = 12000;     // do not wait for the house longer than this
    private static final long FULL_MS = 420, PILL_MS = 260, RUN_MS = 3000, FADE_MS = 700;
    private static final long FADE_AT = FULL_MS + PILL_MS + 1750;      // the dashboard starts to show as the tail clears the station

    static boolean wanted() {
        String p = Sys.prop("debug.frame.boot");
        if ("1".equals(p)) return true;
        if ("0".equals(p)) return false;
        return SystemClock.elapsedRealtime() < SOON_MS;
    }

    /** The splash, or null if its pictures cannot be read (then the app simply starts as it always did). */
    static BootSplash make(Context c, Host host, boolean full) {
        try {
            long t = SystemClock.uptimeMillis();
            BootSplash s = new BootSplash(c, host);
            s.quick = !full;
            Log.i("FRAME", "boot splash ready in " + (SystemClock.uptimeMillis() - t) + " ms");
            return s;
        } catch (Throwable e) {
            Log.w("FRAME", "boot splash left out: " + e);
            return null;
        }
    }

    private final Host host;
    private Bitmap bg, train, front;
    private final float w, h, perX, perY, trainX, trainY, frontX, frontY, pillX, pillY, pipW, pipH, pipGap, leaveM;
    private final long pipMs;
    private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG), p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private long t0 = 0, leaveAt = 0;
    private boolean ready = false, revealed = false, gone = false, quick = false;

    private BootSplash(Context c, Host host) throws Exception {
        super(c);
        this.host = host;
        JSONObject j = new JSONObject(new String(bytes(c, "boot.json"), "UTF-8"));
        w = (float) j.getJSONArray("size").getDouble(0); h = (float) j.getJSONArray("size").getDouble(1);
        perX = (float) j.getJSONArray("per_m").getDouble(0); perY = (float) j.getJSONArray("per_m").getDouble(1);
        JSONObject tr = j.getJSONObject("train"), fr = j.getJSONObject("front");
        trainX = (float) tr.getJSONArray("at").getDouble(0); trainY = (float) tr.getJSONArray("at").getDouble(1);
        frontX = (float) fr.getJSONArray("at").getDouble(0); frontY = (float) fr.getJSONArray("at").getDouble(1);
        pillX = (float) j.getJSONArray("pill").getDouble(0); pillY = (float) j.getJSONArray("pill").getDouble(1);
        pipW = (float) j.getJSONArray("pip").getDouble(0); pipH = (float) j.getJSONArray("pip").getDouble(1); pipGap = (float) j.getJSONArray("pip").getDouble(2);
        pipMs = j.getLong("pip_ms"); leaveM = (float) j.getDouble("leave_m");
        bg = picture(c, j.getString("bg")); train = picture(c, tr.getString("img")); front = picture(c, fr.getString("img"));
        if (bg == null || train == null || front == null) throw new IllegalStateException("a picture is missing");
    }

    private static byte[] bytes(Context c, String name) throws Exception {
        InputStream is = c.getAssets().open(name);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = is.read(b)) > 0; ) o.write(b, 0, n);
        is.close();
        return o.toByteArray();
    }

    private static Bitmap picture(Context c, String name) throws Exception {
        InputStream is = c.getAssets().open(name);
        Bitmap b = BitmapFactory.decodeStream(is);
        is.close();
        return b;
    }

    /** The house has answered (or the app has whatever it needs to show): the train may go. */
    void ready() { ready = true; }

    @Override public boolean onTouchEvent(MotionEvent e) { return !gone; }      // nothing underneath is touched while the splash is up

    @Override
    protected void onDraw(Canvas c) {
        if (gone || bg == null) return;
        long now = SystemClock.uptimeMillis();
        if (t0 == 0) t0 = now;
        long held = now - t0;
        if (!quick && leaveAt == 0 && ((ready && held >= MIN_HOLD_MS) || held >= MAX_HOLD_MS)) {
            leaveAt = now;
            if (!revealed) { revealed = true; host.onSplashReveal(); }           // while the train still stands: a hitch here cannot be seen
        }
        int lit = 1 + (int) ((held / pipMs) % 4);
        float pill = 1f, run = 0f, fade = 1f;
        if (quick) {                                                         // not a boot: the picture simply gives way to the dashboard
            if (leaveAt == 0) { leaveAt = now; if (!revealed) { revealed = true; host.onSplashReveal(); } }
            long d = now - leaveAt;
            lit = 0;
            fade = d < 150 ? 1f : Math.max(0f, 1f - (d - 150) / 450f);
            if (fade <= 0f) { finish(); return; }
        } else if (leaveAt != 0) {
            long d = now - leaveAt;
            lit = 4;
            pill = d < FULL_MS ? 1f : Math.max(0f, 1f - (d - FULL_MS) / (float) PILL_MS);
            float t = Math.max(0f, Math.min(1f, (d - FULL_MS - PILL_MS * 0.5f) / (float) RUN_MS));
            run = leaveM * t * t * (0.35f + 0.65f * t);                          // pulling away: gently, then gathering speed
            if (d >= FADE_AT) fade = Math.max(0f, 1f - (d - FADE_AT) / (float) FADE_MS);
            if (fade <= 0f) { finish(); return; }
        }
        if (fade < 1f) { if (getLayerType() != LAYER_TYPE_HARDWARE) setLayerType(LAYER_TYPE_HARDWARE, null); setAlpha(fade * fade * (3f - 2f * fade)); }
        float k = getWidth() / w;
        c.save();
        c.scale(k, k);
        c.drawBitmap(bg, 0f, 0f, img);
        c.drawBitmap(train, trainX - run * perX, trainY - run * perY, img);      // toward the city is toward the top left
        c.drawBitmap(front, frontX, frontY, img);
        if (pill > 0.01f) {
            float tw = 4f * pipW + 3f * pipGap, pw = tw + 26f, ph = pipH + 15f, cy = pillY - 7f * (1f - pill);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Skin.alpha(Skin.PANEL, 0.94f * pill));
            c.drawRoundRect(pillX - pw / 2f, cy - ph / 2f, pillX + pw / 2f, cy + ph / 2f, ph / 2f, ph / 2f, p);
            for (int i = 0; i < 4; i++) {
                p.setColor(i < lit ? Skin.alpha(0xFF35D07F, pill) : Skin.alpha(Skin.PANEL_INK, 0.20f * pill));
                float l = pillX - tw / 2f + i * (pipW + pipGap);
                c.drawRoundRect(l, cy - pipH / 2f, l + pipW, cy + pipH / 2f, pipW * 0.4f, pipW * 0.4f, p);
            }
        }
        c.restore();
        postInvalidateOnAnimation();
    }

    private void finish() {
        if (gone) return;
        gone = true;
        setVisibility(GONE);
        final Bitmap a = bg, b = train, f = front;
        bg = train = front = null;
        post(new Runnable() { public void run() {
            host.onSplashGone();
            if (a != null) a.recycle();
            if (b != null) b.recycle();
            if (f != null) f.recycle();
        } });
    }
}
