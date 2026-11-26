package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import java.io.InputStream;
import java.util.Random;

/**
 * The weather poster: a flat colour field with the weather as a physical object in the middle —
 * a shaded sun (or the real moon phase), Blender-rendered clay clouds hovering in front, and
 * per-condition motion (rain, sleet, hail, snow, lightning, fog bands, wind streaks, a starry night).
 * Monospace data labels with leader lines, and a 12-hour rain/temperature bar along the bottom.
 *
 * Everything is on springs: the clouds fly in on wake, and scatter from your finger when touched.
 */
public class SkyView extends View {

    public interface HoldListener { void onHold(float x, float y); }

    private static final float HOLD_S = 2f, HOLD_SHOW_S = 0.3f, WIPE_S = 0.75f;

    private static final int P_NONE = 0, P_RAIN = 1, P_SNOW = 2, P_HAIL = 3, P_SLEET = 4;
    private static final int MOON_FRAMES = 12;
    private static final float CK = 38f, CC = 7.5f;          // cloud spring
    private static final float DK = 120f, DC = 11f;          // disc scale spring

    private Skin skin = Skin.of("", false, Double.NaN);      // colours being drawn this frame
    private Skin skinTo = skin, skinFrom = skin;                // wipe: from -> to
    private float wipe = 1f, wipeX = -1f, wipeY = -1f;
    private HoldListener holdListener;
    private boolean holding = false;
    private float holdX, holdY, holdT = 0f;
    // static pieces are drawn once into bitmaps: far fewer draw commands per frame
    private Bitmap labBmpA, labBmpB, barBmp;
    private boolean labDirty = true, barDirty = true;
    private final Paint maskPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint barPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private int maskInk = 0;
    private String cond = "clear";
    private boolean night = false, wet = false, fog = false, storm = false, streaks = false;
    private int mode = P_NONE;
    private float intensity = 0f, wind = 0.25f;
    private volatile boolean running = true;
    private float ss = 1f;
    private String[] labA = {}, labB = {};

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint tb = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint sunPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint cloudPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint boltPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF dst = new RectF();
    private final Random rnd = new Random(7);
    private long last = 0;
    private float t = 0, nextBolt = 2f, boltEnd = 0f, boltSide = 1f;
    private float ax, ay, R;

    // cloud slots
    private static final int[] SPR = {0, 1, 2, 0, 1};
    private static final float[] SW = {4.2f, 3.8f, 2.3f, 3.3f, 2.8f};
    private static final float[] SDX = {0.95f, -1.55f, 2.02f, -0.05f, 2.15f};      // slots 2 and 3 sit where they clear the data labels above them
    private static final float[] SDY = {0.62f, 0.80f, -0.52f, -0.92f, 0.95f};
    private static final float[] SPD = {0.17f, 0.13f, 0.23f, 0.11f, 0.19f};
    private static final float[] PH = {0.0f, 2.1f, 4.0f, 1.2f, 5.3f};
    private static final int[] PRIORITY = {2, 0, 1, 3, 4};
    private static final int[] ZORDER = {3, 1, 4, 2, 0};
    // The sun: a clay ball with a ring of twelve rays turning slowly behind it. The ring is three renders of one
    // symmetry period (0, 10 and 20 degrees; it repeats every 30): the nearest one is shown, turned by the few
    // degrees left over, so the ring can stand at any angle while the light on it stays where it is.
    private static final float SUN_ALONE = 1.12f;             // the sun is this much larger with the sky to itself
    private static final float RAY_TURN = 6.5f;               // degrees a second
    private static final float RAY_REACH = 1.86f / 1.06f;     // ray sprite half-width, in sun sprite half-widths
    private static final float RAY_TIP = 1.74f / 1.86f;       // where the ray tips are within their sprite
    private final Bitmap[] rayBmp = new Bitmap[3];
    private boolean alone = false, rays = false;
    private float sunK = 1f, sunKV = 0f;                      // size: 1, or SUN_ALONE
    private float rayS = 0f, rayV = 0f;                       // rays: 0 tucked in behind the ball .. 1 out
    private float rayA = 0f, rayW = RAY_TURN;                 // ring angle, and how fast it is turning (a tap spins it)
    private final Bitmap[] slotBmp = new Bitmap[SPR.length];
    private final float[] slotW = new float[SPR.length], slotH = new float[SPR.length];
    private final float[] cx = new float[SPR.length], cy = new float[SPR.length];          // last drawn centre
    private final float[] cox = new float[SPR.length], coy = new float[SPR.length];        // spring offset
    private final float[] cvx = new float[SPR.length], cvy = new float[SPR.length], cdelay = new float[SPR.length];
    private Bitmap sunBmp, moonBmp, boltBmp;
    private int moonFrame = -1;
    private final boolean[] on = new boolean[SPR.length];
    private float discS = 1f, discV = 0f, reveal = 1f;

    // particles
    private static final int ND = 120;
    private final float[] px = new float[ND], py = new float[ND], pl = new float[ND], pv = new float[ND], pp = new float[ND];
    // night sky: three twinkle groups drawn as point batches, three haloed bright stars, a shooting star
    private static final int SG = 3, SPG = 30;
    private final float[][] stars = new float[SG][SPG * 2];
    private static final int NH = 3;
    private final float[] hx = new float[NH], hy = new float[NH];
    private final float[] hk = new float[NH];                    // each bright star's size
    private final Bitmap[] ringBmp = new Bitmap[3];
    private Bitmap swirlBmp;
    private static final float RING_HALF = 36f, SWIRL_R = 96f;
    private static final float[] RING_A = {0.92f, 0.62f, 0.36f}, RING_W = {11f, -7.5f, 5f};
    private float shootT = 5f, shootX, shootY, shootLife = 0f;
    private static final int NW = 7;
    private final float[] wx = new float[NW], wy = new float[NW], wl = new float[NW], wv = new float[NW];
    private static final int NR = 4;
    private final float[] rx = new float[NR], ry = new float[NR], rt = new float[NR];
    private int rNext = 0;

    // 12-hour outlook
    private int[] fcHour = new int[0], fcTemp = new int[0];
    private float[] fcRain = new float[0];

    public SkyView(Context c) {
        super(c);
        tp.setTypeface(Fonts.regular(c)); tp.setTextSize(13f); tp.setLetterSpacing(0.04f); tp.setHinting(Paint.HINTING_OFF);
        tb.setTypeface(Fonts.bold(c)); tb.setTextSize(12f); tb.setLetterSpacing(0.04f); tb.setHinting(Paint.HINTING_OFF);
        tb.setTextAlign(Paint.Align.CENTER);
        boltPaint.setColorFilter(new LightingColorFilter(0xFFFFFFFF, 0x00503408));
        for (int i = 0; i < NR; i++) rt[i] = 9f;
    }

    public void setSuper(float s) { ss = Math.max(1f, s); }
    public void setHoldListener(HoldListener l) { holdListener = l; }
    /** Where the next skin change should wipe out from (defaults to the sun/moon). */
    public void setWipeOrigin(float x, float y) { wipeX = x; wipeY = y; }

    public void setInfo(String[] a, String[] b) {
        if (!java.util.Arrays.equals(a, labA) || !java.util.Arrays.equals(b, labB)) { labA = a; labB = b; labDirty = true; invalidate(); }
    }

    /** Hours (0-23), temperatures and rain in mm for the next hours, starting with the current hour. */
    public void setForecast(int[] hours, int[] temps, float[] rain) {
        if (java.util.Arrays.equals(hours, fcHour) && java.util.Arrays.equals(temps, fcTemp) && java.util.Arrays.equals(rain, fcRain)) return;
        fcHour = hours; fcTemp = temps; fcRain = rain; barDirty = true;
        invalidate();
    }

    static String hourLabel(int h, boolean full) {
        int h12 = h % 12 == 0 ? 12 : h % 12;
        return h12 + (h < 12 ? (full ? "AM" : "A") : (full ? "PM" : "P"));
    }

    public void setWeather(String condition, Skin s, float windN) {
        String c = condition == null ? "clear" : condition;
        cond = c; night = s.night;
        if (!s.same(skinTo)) {                                   // new colours: wipe them in
            skinFrom = skin; skinTo = s;
            if (getWidth() == 0) { skin = s; wipe = 1f; } else { wipe = 0f; if (wipeX < 0) { wipeX = ax; wipeY = ay; } }
            barDirty = true;
        }
        wind = windN < 0 ? 0 : windN > 1 ? 1 : windN;
        storm = c.contains("lightning") || c.contains("thunder");
        boolean rainy = c.contains("rain") || c.contains("pour") || storm;
        fog = c.contains("fog") || c.contains("mist") || c.contains("haz");
        if (c.contains("snowy-rainy") || c.contains("sleet")) { mode = P_SLEET; intensity = 0.7f; }
        else if (c.contains("snow")) { mode = P_SNOW; intensity = 0.6f; }
        else if (c.contains("hail")) { mode = P_HAIL; intensity = 0.6f; }
        else if (rainy) { mode = P_RAIN; intensity = c.contains("pour") ? 1f : storm ? 0.85f : 0.5f; }
        else { mode = P_NONE; intensity = 0f; }
        wet = rainy || mode == P_HAIL || mode == P_SLEET;
        streaks = c.contains("wind") || wind > 0.6f;
        int n;
        if (wet || mode == P_SNOW) n = 5;
        else if (c.equals("cloudy") || fog || c.equals("windy-variant")) n = 4;
        else if (c.contains("partly") || c.equals("windy")) n = 2;
        else if (c.contains("clear") || c.contains("sunny")) n = 0;
        else n = 2;
        alone = n == 0 && !night && s.disc != 0;
        rays = !night && s.disc != 0 && s.mood != Skin.SUNSET && n <= 2 && !fog;     // a sun that is out, not a setting or smothered one
        for (int i = 0; i < on.length; i++) on[i] = false;
        for (int k = 0; k < n; k++) on[PRIORITY[k]] = true;
        applyTints();
        if (night) loadMoon(moonFrameNow());
        invalidate();
    }

    /** Which of the 12 rendered phases is in the sky right now (0 = new, 6 = full). */
    private static int moonFrameNow() {
        double days = (System.currentTimeMillis() - 947182440000L) / 86400000.0;     // new moon 2000-01-06 18:14 UTC
        double age = days / 29.530588853;
        age -= Math.floor(age);
        return (int) Math.round(age * MOON_FRAMES) % MOON_FRAMES;
    }

    private void loadMoon(int frame) {
        if (frame == moonFrame && moonBmp != null || R <= 0) return;
        Bitmap b = asset(getContext(), (frame < 10 ? "moon0" : "moon") + frame + ".png");
        if (b == null) return;
        int m = Math.round(2.1f * R * ss);
        moonBmp = Sys.scaled(b, m, m);
        moonFrame = frame;
    }

    /** Sprite tints for the current skin: lit surfaces take the skin's colour, shadows a hue-shifted, sky-tinted one. */
    private void applyTints() {
        cloudPaint.setColorFilter(Skin.ramp(skin.cloud, Skin.shade(skin.cloud, skin.field, 0.40f), 0.60f, 0.98f));
        if (skin.disc != 0) sunPaint.setColorFilter(Skin.ramp(skin.disc, Skin.shade(skin.disc, skin.field, 0.30f), 0.50f, 0.95f));
    }


    public void pause() { running = false; holding = false; }
    public void resume() { if (!running) { running = true; last = 0; Pace.next(this); } }

    /** Wake choreography: disc grows from nothing, clouds fly in from the sides, labels and bar follow. */
    public void enter() {
        discS = 0f; discV = 0f; reveal = -0.25f; rayS = 0f; rayV = 0f;
        for (int i = 0; i < SPR.length; i++) {
            cox[i] = (SDX[i] >= 0 ? 1f : -1f) * getWidth() * 0.62f; coy[i] = -30f + i * 14f;
            cvx[i] = 0; cvy[i] = 0; cdelay[i] = 0.06f * i;
        }
        for (int i = 0; i < NR; i++) rt[i] = 9f;
        invalidate();
    }

    private static Bitmap asset(Context c, String name) {
        try { InputStream is = c.getAssets().open(name); Bitmap b = BitmapFactory.decodeStream(is); is.close(); return b; }
        catch (Exception e) { return null; }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        R = h * 0.19f; ax = w * 0.56f; ay = h * 0.42f;
        // the renders are only needed long enough to scale them to this screen
        Bitmap[] raw = {asset(getContext(), "cw1.png"), asset(getContext(), "cw2.png"), asset(getContext(), "cw3.png")};
        Bitmap rawSun = asset(getContext(), "sun.png"), rawBolt = asset(getContext(), "bolt.png");
        for (int i = 0; i < SPR.length; i++) {
            Bitmap src = raw[SPR[i]];
            if (src == null) { slotBmp[i] = null; continue; }
            slotW[i] = SW[i] * R;
            slotH[i] = slotW[i] * src.getHeight() / (float) src.getWidth();
            slotBmp[i] = Sys.scaled(src, Math.max(8, Math.round(slotW[i] * ss)), Math.max(8, Math.round(slotH[i] * ss)));
        }
        if (rawSun != null) { int m = Math.round(2.1f * R * SUN_ALONE * ss); sunBmp = Sys.scaled(rawSun, m, m); }
        for (int i = 0; i < rayBmp.length; i++) {
            Bitmap rr = asset(getContext(), "ray" + i + ".png");
            if (rr == null) continue;
            int m = Math.round(2.1f * R * SUN_ALONE * RAY_REACH * ss);
            rayBmp[i] = Sys.scaled(rr, m, m);
        }
        if (rawBolt != null) {
            int bh = Math.round(1.9f * R * ss);
            boltBmp = Sys.scaled(rawBolt, Math.max(4, bh * rawBolt.getWidth() / rawBolt.getHeight()), bh);
        }
        moonFrame = -1; moonBmp = null; labDirty = true; barDirty = true;
        if (night) loadMoon(moonFrameNow());
        for (int i = 0; i < ND; i++) resetP(i, h, true);
        for (int g = 0; g < SG; g++) for (int i = 0; i < SPG; i++) { stars[g][2 * i] = rnd.nextFloat() * w; stars[g][2 * i + 1] = rnd.nextFloat() * h * 0.80f; }
        float[][] hp = {{0.385f, 0.66f, 1.00f}, {0.955f, 0.50f, 0.70f}, {0.62f, 0.13f, 0.62f}};
        for (int i = 0; i < NH; i++) { hx[i] = w * hp[i][0]; hy[i] = h * hp[i][1]; hk[i] = hp[i][2]; }
        // the painted parts of the night sky, drawn once as white masks: three rings of strokes for the bright stars' halos, and the swirl
        Random brush = new Random(3);
        ringBmp[0] = dashRing(13f, 7, 0.52f, 3.4f, brush);
        ringBmp[1] = dashRing(22f, 10, 0.50f, 2.9f, brush);
        ringBmp[2] = dashRing(31f, 14, 0.48f, 2.4f, brush);
        swirlBmp = swirl(SWIRL_R, brush);
        for (int i = 0; i < NW; i++) { wx[i] = rnd.nextFloat(); wy[i] = ay + (rnd.nextFloat() - 0.30f) * 2.0f * R; wl[i] = 30 + rnd.nextFloat() * 60; wv[i] = 0.10f + rnd.nextFloat() * 0.12f; }
    }

    private void resetP(int i, int h, boolean anywhere) {
        float top = ay + 0.9f * R;
        px[i] = ax - 3.2f * R + rnd.nextFloat() * 6.6f * R;
        py[i] = anywhere ? top + rnd.nextFloat() * Math.max(1, h - top) : top + rnd.nextFloat() * 14f;
        pl[i] = 9 + rnd.nextFloat() * 14;
        pv[i] = 420 + rnd.nextFloat() * 320;
        pp[i] = rnd.nextFloat() * 6.28f;
    }

    // ---------- touch: push the clouds around, poke the sun ----------

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        float x = e.getX(), y = e.getY();
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { holding = false; return true; }
        if (a != MotionEvent.ACTION_DOWN && a != MotionEvent.ACTION_MOVE) return true;
        boolean down = a == MotionEvent.ACTION_DOWN;
        if (down) { holding = true; holdX = x; holdY = y; holdT = 0f; }
        else if (holding && (Math.abs(x - holdX) > 26f || Math.abs(y - holdY) > 26f)) holding = false;
        for (int i = 0; i < SPR.length; i++) {
            if (!on[i]) continue;
            float dx = cx[i] - x, dy = cy[i] - y, d = (float) Math.sqrt(dx * dx + dy * dy), reach = slotW[i] * 0.62f;
            if (d > reach) continue;
            float push = (down ? 620f : 150f) * (1f - d / reach + 0.25f);
            if (d < 1f) { dx = 0; dy = -1; d = 1; }
            cvx[i] += dx / d * push; cvy[i] += dy / d * push;
        }
        if (down) {
            float dx = x - ax, dy = y - ay;
            if (dx * dx + dy * dy < 2.1f * R * 2.1f * R) { discV += 4.2f; if (rays) { rayW += 250f; rayV += 4.5f; } }   // poke the sun: it squashes, its rays jump out and spin
            rx[rNext] = x; ry[rNext] = y; rt[rNext] = 0f; rNext = (rNext + 1) % NR;
        }
        if (!running) invalidate();
        return true;
    }

    @Override
    protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        if (w == 0) return;
        long now = System.nanoTime();
        float dt = last == 0 ? 0.016f : Math.min(0.05f, (now - last) / 1e9f);
        last = now; t += dt;

        p.setStyle(Paint.Style.FILL);
        if (wipe < 1f) {                                         // new field spreads out from the origin as a disc
            wipe = Math.min(1f, wipe + dt / WIPE_S);
            float k = 1f - (1f - wipe) * (1f - wipe) * (1f - wipe);
            skin = Skin.mix(skinFrom, skinTo, Math.min(1f, wipe * 1.35f));
            applyTints(); barDirty = true;
            cv.drawColor(skinFrom.field);
            float far = (float) Math.hypot(Math.max(wipeX, w - wipeX), Math.max(wipeY, h - wipeY));
            p.setColor(skinTo.field); cv.drawCircle(wipeX, wipeY, far * k + 2f, p);
            if (wipe >= 1f) { skin = skinTo; applyTints(); wipeX = -1f; }
        } else cv.drawColor(skin.field);
        int ink = skin.ink, inkRGB = ink & 0x00FFFFFF;

        // springs
        discV += (DK * (1f - discS) - DC * discV) * dt; discS += discV * dt;
        if (reveal < 1f) reveal = Math.min(1f, reveal + dt * 1.5f);
        float show = reveal < 0 ? 0 : reveal;
        float ease = 1f - (1f - show) * (1f - show);

        if (skin.mood == Skin.STARRY || skin.mood == Skin.DUSK) drawNightSky(cv, w, h, dt, ease, inkRGB);

        // the sun: larger when it has the sky to itself, its rays springing out from behind it and turning
        sunKV += (70f * ((alone ? SUN_ALONE : 1f) - sunK) - 13f * sunKV) * dt; sunK += sunKV * dt;
        rayV += (95f * ((rays ? 1f : 0f) - rayS) - 12f * rayV) * dt; rayS += rayV * dt;
        rayW += (RAY_TURN - rayW) * Math.min(1f, dt * 1.5f);
        rayA = (rayA + rayW * dt) % 360f;
        float ds = Math.max(0f, discS) * (1f + 0.012f * (float) Math.sin(t * 1.1f));
        float sx = ax, sy = ay - (sunK - 1f) * 0.35f * R;         // a lone sun sits a little higher, clear of the outlook bar
        float dr = 1.05f * R * ds * (night ? 1f : sunK), rayOut = 0.56f + 0.44f * rayS;
        boolean sun = !night && skin.disc != 0 && sunBmp != null;
        if (sun && rayS > 0.02f) {
            float ph = rayA % 30f;
            int near = Math.round(ph / 10f);
            Bitmap rb = rayBmp[near % 3];
            if (rb != null) {
                float rr = dr * RAY_REACH * rayOut;
                cv.save();
                cv.rotate(ph - 10f * near, sx, sy);
                dst.set(sx - rr, sy - rr, sx + rr, sy + rr);
                cv.drawBitmap(rb, null, dst, sunPaint);
                cv.restore();
            }
        }

        // disc: the moon in its real phase, or the sun
        dst.set(sx - dr, sy - dr, sx + dr, sy + dr);
        if (night) { if (moonBmp != null) cv.drawBitmap(moonBmp, null, dst, bmpPaint); }
        else if (sun) {
            cv.drawBitmap(sunBmp, null, dst, sunPaint);
            if (skin.mood == Skin.SUNSET) {                       // the setting sun: bands of sky slide down across its lower half
                p.setColor(wipe < 1f ? skinTo.field : skin.field);
                for (int k = 0; k < 5; k++) {
                    float ph = (t * 0.10f + k / 5f) % 1f;
                    float y = sy + dr * (-0.08f + 1.12f * ph), th = (1.5f + 9.5f * ph) * ds;
                    cv.drawRect(sx - dr - 2f, y, sx + dr + 2f, y + th, p);
                }
            }
        }

        // precipitation from beneath the clouds
        int shown = Math.round(intensity * ND);
        if (mode == P_RAIN) {
            float wxv = wind * 240f, sp = cond.contains("pour") ? 1.35f : 1f;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.6f); p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0xD9000000 | inkRGB);
            for (int i = 0; i < shown; i++) {
                py[i] += pv[i] * sp * dt; px[i] += wxv * dt;
                if (py[i] > h + pl[i]) resetP(i, h, false);
                float ang = wxv / pv[i];
                cv.drawLine(px[i], py[i], px[i] - pl[i] * ang, py[i] - pl[i], p);
            }
            p.setStyle(Paint.Style.FILL);
        } else if (mode == P_HAIL) {
            p.setColor(0xFF000000 | inkRGB);
            for (int i = 0; i < shown; i++) {
                py[i] += pv[i] * 1.2f * dt; px[i] += wind * 120f * dt;
                if (py[i] > h + 6) resetP(i, h, false);
                cv.drawCircle(px[i], py[i], 2.8f, p);
            }
        } else if (mode == P_SNOW) {
            p.setColor(night ? 0xFFFFFFFF : 0xFF000000 | inkRGB);
            for (int i = 0; i < shown; i++) {
                py[i] += pv[i] * 0.13f * dt;
                px[i] += ((float) Math.sin(t * 1.3f + pp[i]) * 16f + wind * 50f) * dt;
                if (py[i] > h + 6) resetP(i, h, false);
                cv.drawCircle(px[i], py[i], 1.6f + pl[i] * 0.12f, p);
            }
        } else if (mode == P_SLEET) {                              // sleet: rain and wet flakes coming down together
            float wxv = wind * 200f;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.4f); p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0xD9000000 | inkRGB);
            for (int i = 0; i < shown; i += 2) {
                py[i] += pv[i] * 0.8f * dt; px[i] += wxv * dt;
                if (py[i] > h + pl[i]) resetP(i, h, false);
                float ang = wxv / pv[i], len = pl[i] * 0.7f;
                cv.drawLine(px[i], py[i], px[i] - len * ang, py[i] - len, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(night ? 0xFFFFFFFF : 0xFF000000 | inkRGB);
            for (int i = 1; i < shown; i += 2) {
                py[i] += pv[i] * 0.30f * dt;
                px[i] += ((float) Math.sin(t * 1.6f + pp[i]) * 10f + wind * 80f) * dt;
                if (py[i] > h + 6) resetP(i, h, false);
                cv.drawCircle(px[i], py[i], 1.8f + pl[i] * 0.10f, p);
            }
        }

        // lightning bolt (drawn before the clouds so it emerges from under them)
        boolean flash = false;
        if (storm) {
            if (t > nextBolt) { boltEnd = t + 0.26f; nextBolt = t + 2.2f + rnd.nextFloat() * 4.5f; boltSide = rnd.nextBoolean() ? 0.55f : -0.95f; }
            if (cond.endsWith("hold")) boltEnd = t + 0.1f;   // preview hook
            if (t < boltEnd) {
                flash = boltEnd - t > 0.19f && !cond.endsWith("hold");
                if ((cond.endsWith("hold") || ((int) (t * 28f)) % 3 != 1) && boltBmp != null) {
                    float bh = 2.25f * R, bw = bh * boltBmp.getWidth() / (float) boltBmp.getHeight();
                    float bx = ax + boltSide * R, by = ay + 0.50f * R;
                    dst.set(bx - bw / 2f, by, bx + bw / 2f, by + bh);
                    cv.drawBitmap(boltBmp, null, dst, boltPaint);
                }
            }
        }

        // clouds: sway + spring offset
        float amp = 5f + wind * 18f;
        for (int z = 0; z < ZORDER.length; z++) {
            int i = ZORDER[z];
            if (cdelay[i] > 0) cdelay[i] -= dt;
            else {
                cvx[i] += (-CK * cox[i] - CC * cvx[i]) * dt; cvy[i] += (-CK * coy[i] - CC * cvy[i]) * dt;
                cox[i] += cvx[i] * dt; coy[i] += cvy[i] * dt;
            }
            Bitmap b = slotBmp[i];
            if (!on[i] || b == null) continue;
            float x = ax + SDX[i] * R + (float) Math.sin(t * SPD[i] + PH[i]) * amp + cox[i];
            float y = ay + SDY[i] * R + (float) Math.sin(t * 0.21f + PH[i] * 2f) * 3f + coy[i];
            cx[i] = x; cy[i] = y;
            dst.set(x - slotW[i] / 2f, y - slotH[i] / 2f, x + slotW[i] / 2f, y + slotH[i] / 2f);
            cv.drawBitmap(b, null, dst, cloudPaint);
        }

        // fog bands drifting across the object
        if (fog) {
            p.setColor(0x2E000000 | inkRGB);
            for (int k = 0; k < 5; k++) {
                float len = (4.6f + (k % 3) * 0.9f) * R, bh = 0.24f * R;
                float fx = ax + (float) Math.sin(t * 0.09f + k * 1.7f) * 1.3f * R;
                float fy = ay + (k - 2) * 0.58f * R, left = fx - len / 2f;
                if (k < 2) left = Math.max(left, ax - 1.9f * R);              // the upper bands never drift over the data labels
                cv.drawRoundRect(left, fy - bh / 2f, fx + len / 2f, fy + bh / 2f, bh / 2f, bh / 2f, p);
            }
        }

        // wind streaks
        if (streaks) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3f); p.setStrokeCap(Paint.Cap.ROUND);
            float span = 7.4f * R, left = ax - 3.7f * R;
            for (int i = 0; i < NW; i++) {
                wx[i] += wv[i] * (0.6f + wind) * dt;
                if (wx[i] > 1f) { wx[i] = 0f; wy[i] = ay + (rnd.nextFloat() - 0.30f) * 2.0f * R; }
                float a = (float) Math.sin(Math.PI * wx[i]) * 0.6f * ease;
                p.setColor(((int) (a * 255) << 24) | inkRGB);
                float x0 = left + wx[i] * span;
                cv.drawLine(x0, wy[i], x0 + wl[i], wy[i], p);
            }
            p.setStyle(Paint.Style.FILL);
        }

        // data labels with leader lines
        int inkA = Skin.alpha(ink, ease);
        if (labDirty) { labBmpA = labelMask(labA); labBmpB = labelMask(labB); labDirty = false; }
        if (maskInk != ink) { maskPaint.setColorFilter(new PorterDuffColorFilter(ink, PorterDuff.Mode.SRC_IN)); maskInk = ink; }
        maskPaint.setAlpha(Math.round(255 * ease));
        p.setColor(inkA); p.setStrokeWidth(1.2f);
        // the leaders stop at the object: at the tips of the sun's rays when they are out, otherwise at its surface
        float tip = sun && rayS > 0.5f ? dr * RAY_REACH * RAY_TIP * rayOut + 0.10f * R : 0f;
        float la = Math.max(1.32f * R, tip), lb = Math.max(1.02f * R * (night ? 1f : sunK), tip);
        float lx = ax - 4.15f * R, ly = ay - 1.72f * R;          // far enough left to clear the clouds and a full-size sun
        drawMask(cv, labBmpA, lx, ly);
        if (labA.length > 0) cv.drawLine(lx + 60f, ly + labA.length * 17f - 6f, sx - 0.795f * la, sy + 0.606f * la, p);
        float qx = ax + 2.02f * R, qy = ay - 1.72f * R;          // no further right: a five-figure clock starts just beyond it
        drawMask(cv, labBmpB, qx, qy);
        if (labB.length > 0) cv.drawLine(qx - 8f, qy + 4f, sx + 0.7071f * lb, sy - 0.7071f * lb, p);

        // 12-hour bar (cached; grows left to right on wake)
        if (fcHour.length > 0) {
            float x0 = w * 0.42f, x1 = w - 44f, bt = h - 44f - 14f, bb = h - 44f + 26f;
            if (barDirty || barBmp == null) { renderBar(w, h); barDirty = false; }
            cv.save();
            cv.clipRect(x0, bt, x0 + (x1 - x0) * ease, bb);
            dst.set(x0, bt, x1, bb);
            cv.drawBitmap(barBmp, null, dst, barPaint);
            cv.restore();
        }

        // hold-to-switch-theme ring around the finger
        if (holding) {
            holdT += dt;
            if (holdT >= HOLD_S) { holding = false; if (holdListener != null) holdListener.onHold(holdX, holdY); }
            else if (holdT > HOLD_SHOW_S) {
                float k = (holdT - HOLD_SHOW_S) / (HOLD_S - HOLD_SHOW_S), rr = 58f;
                p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(6f);
                p.setColor(Skin.alpha(ink, 0.22f)); cv.drawCircle(holdX, holdY, rr, p);
                p.setColor(ink); dst.set(holdX - rr, holdY - rr, holdX + rr, holdY + rr);
                cv.drawArc(dst, -90f, 360f * k, false, p);
                p.setStyle(Paint.Style.FILL);
            }
        }

        // touch ripples
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.5f);
        for (int i = 0; i < NR; i++) {
            if (rt[i] > 0.5f) continue;
            rt[i] += dt;
            float k = rt[i] / 0.5f, e2 = 1f - (1f - k) * (1f - k);
            p.setColor(((int) ((1f - k) * 150) << 24) | inkRGB);
            cv.drawCircle(rx[i], ry[i], 10f + 54f * e2, p);
        }
        p.setStyle(Paint.Style.FILL);

        if (flash) cv.drawColor(0x59FFFFFF);
        if (running) Pace.next(this);
    }

    /**
     * 12-hour bar: an opaque pill, one cell per hour, filled (with a step rising above it) where rain
     * is forecast. Hour and temperature are written inside every third cell, so nothing sits outside
     * the pill for the rain to fall through.
     */
    /** Stars in three twinkling batches, three bright stars with slowly turning halos, and now and then a shooting star. */
    private void drawNightSky(Canvas cv, int w, int h, float dt, float ease, int inkRGB) {
        boolean full = skin.mood == Skin.STARRY;
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
        for (int g = 0; g < (full ? SG : 1); g++) {
            float a = (0.50f + 0.42f * (float) Math.sin(t * (0.9f + 0.5f * g) + g * 2.1f)) * ease * (full ? 1f : 0.55f);
            p.setColor(((int) (Math.max(0f, Math.min(1f, a)) * 255) << 24) | inkRGB);
            p.setStrokeWidth(g == 0 ? 2.2f : g == 1 ? 3.0f : 3.8f);
            cv.drawPoints(stars[g], p);                             // keep anti-aliasing: turning it off was slower AND blocky (measured)
        }
        if (full) {
            if (maskInk != skin.ink) { maskPaint.setColorFilter(new PorterDuffColorFilter(skin.ink, PorterDuff.Mode.SRC_IN)); maskInk = skin.ink; }
            // the swirl: a great slow spiral of brush strokes turning in the sky
            if (swirlBmp != null) {
                float cxs = w * 0.775f, cys = h * 0.57f;
                maskPaint.setAlpha(Math.round(255 * ease));
                cv.save();
                cv.rotate(-t * 2.6f, cxs, cys);
                dst.set(cxs - SWIRL_R, cys - SWIRL_R, cxs + SWIRL_R, cys + SWIRL_R);
                cv.drawBitmap(swirlBmp, null, dst, maskPaint);
                cv.restore();
            }
            // the bright stars: a pulsing bead inside three rings of strokes, each ring turning its own way
            for (int i = 0; i < NH; i++) {
                float pulse = 0.5f + 0.5f * (float) Math.sin(t * 0.8f + i * 2.3f), k = hk[i];
                p.setStyle(Paint.Style.FILL); p.setColor(((int) (255 * ease) << 24) | inkRGB);
                cv.drawCircle(hx[i], hy[i], (4.4f + 1.4f * pulse) * k * ease, p);
                float hr = RING_HALF * k * (0.93f + 0.07f * pulse);
                dst.set(hx[i] - hr, hy[i] - hr, hx[i] + hr, hy[i] + hr);
                for (int j = 0; j < 3; j++) {
                    if (ringBmp[j] == null) continue;
                    maskPaint.setAlpha(Math.round(255 * RING_A[j] * (0.72f + 0.28f * pulse) * ease));
                    cv.save();
                    cv.rotate(t * RING_W[j] * (i % 2 == 0 ? 1f : -1f) + i * 40f + j * 17f, hx[i], hy[i]);
                    cv.drawBitmap(ringBmp[j], null, dst, maskPaint);
                    cv.restore();
                }
            }
            // shooting star
            shootT -= dt;
            if (shootT <= 0f && shootLife <= 0f) { shootLife = 1f; shootX = w * (0.30f + 0.5f * rnd.nextFloat()); shootY = h * (0.04f + 0.18f * rnd.nextFloat()); shootT = 7f + rnd.nextFloat() * 9f; }
            if (shootLife > 0f) {
                shootLife -= dt / 0.75f;
                float k = 1f - Math.max(0f, shootLife), hxp = shootX + 250f * k, hyp = shootY + 105f * k, tail = 78f * (float) Math.sin(Math.PI * Math.min(1f, k));
                p.setStrokeWidth(2.6f); p.setColor(((int) (230 * Math.sin(Math.PI * k)) << 24) | inkRGB);
                cv.drawLine(hxp, hyp, hxp - tail, hyp - tail * 0.42f, p);
            }
        }
        p.setStyle(Paint.Style.FILL);
    }

    /** One ring of a bright star's halo: short brush strokes round a circle, a little uneven, as a white mask. */
    private Bitmap dashRing(float r, int n, float frac, float width, Random q) {
        int px = Math.round(2f * RING_HALF * ss);
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b); c.scale(ss, ss);
        Paint q2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        q2.setStyle(Paint.Style.STROKE); q2.setStrokeCap(Paint.Cap.ROUND); q2.setColor(0xFFFFFFFF);
        RectF o = new RectF();
        float step = 360f / n;
        for (int k = 0; k < n; k++) {
            float a0 = step * k + (q.nextFloat() - 0.5f) * step * 0.22f;
            float len = step * frac * (0.78f + 0.44f * q.nextFloat()), rad = r + (q.nextFloat() - 0.5f) * 2.4f;
            q2.setStrokeWidth(width * (0.85f + 0.3f * q.nextFloat()));
            o.set(RING_HALF - rad, RING_HALF - rad, RING_HALF + rad, RING_HALF + rad);
            c.drawArc(o, a0, len, false, q2);
        }
        return b;
    }

    /**
     * The night sky's swirl: two interlocking arms of brush strokes spiralling out from a centre, as a white mask
     * that is strongest in the middle and fades toward the rim. Turned slowly, the strokes appear to flow.
     */
    private Bitmap swirl(float rad, Random q) {
        int px = Math.round(2f * rad * ss);
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b); c.scale(ss, ss);
        Paint q2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        q2.setStyle(Paint.Style.STROKE); q2.setStrokeCap(Paint.Cap.ROUND); q2.setStrokeJoin(Paint.Join.ROUND);
        android.graphics.Path path = new android.graphics.Path();
        float rMax = rad - 5f, thMax = 1.55f * 6.2832f;
        for (int arm = 0; arm < 2; arm++) {
            for (int lane = 0; lane < 4; lane++) {
                float th = 0.6f + lane * 0.23f + q.nextFloat() * 0.3f, off = (lane - 1.5f) * 6.4f;
                while (th < thMax) {
                    float r = rMax * (float) Math.pow(th / thMax, 0.9) + off;
                    if (r < 8f || r > rMax) { th += 0.12f; continue; }
                    float len = (14f + 10f * q.nextFloat()) / r;             // 14 to 24 px of arc
                    path.rewind();
                    for (int k = 0; k <= 5; k++) {
                        float a = th + len * k / 5f, rr = rMax * (float) Math.pow(a / thMax, 0.9) + off;
                        float x = rad + rr * (float) Math.cos(a + arm * Math.PI), y = rad + rr * (float) Math.sin(a + arm * Math.PI);
                        if (k == 0) path.moveTo(x, y); else path.lineTo(x, y);
                    }
                    float f = r / rMax;
                    q2.setStrokeWidth((3.6f - 1.5f * f) * (0.85f + 0.3f * q.nextFloat()));
                    q2.setColor((Math.round(255 * (0.40f - 0.26f * f) * (0.7f + 0.3f * q.nextFloat())) << 24) | 0xFFFFFF);
                    c.drawPath(path, q2);
                    th += len * 1.55f + 0.03f;
                }
            }
        }
        return b;
    }

    private void renderBar(int w, int h) {
        float bx0 = w * 0.42f, bx1 = w - 44f, btop = h - 44f - 14f;
        int bw = Math.max(2, Math.round((bx1 - bx0) * ss)), bhh = Math.max(2, Math.round(40f * ss));
        if (barBmp == null || barBmp.getWidth() != bw || barBmp.getHeight() != bhh) barBmp = Bitmap.createBitmap(bw, bhh, Bitmap.Config.ARGB_8888);
        barBmp.eraseColor(0);
        Canvas bc = new Canvas(barBmp);
        bc.scale(ss, ss); bc.translate(-bx0, -btop);
        drawOutlook(bc, w, h, 1f);
    }

    /** Text lines as a white mask (tinted with the ink when drawn); baseline of line k is at 14 + 17k. */
    private Bitmap labelMask(String[] lines) {
        if (lines.length == 0) return null;
        tp.setTextSize(13f); tp.setTextAlign(Paint.Align.LEFT); tp.setColor(0xFFFFFFFF);
        float mw = 0; for (String s : lines) mw = Math.max(mw, tp.measureText(s));
        Bitmap b = Bitmap.createBitmap(Math.round((mw + 4f) * ss), Math.round((lines.length * 17f + 6f) * ss), Bitmap.Config.ARGB_8888);
        Canvas bc = new Canvas(b); bc.scale(ss, ss);
        for (int k = 0; k < lines.length; k++) bc.drawText(lines[k], 0f, 14f + k * 17f, tp);
        return b;
    }

    /** Draw a label mask so that its first baseline sits at (x, y). */
    private void drawMask(Canvas cv, Bitmap b, float x, float y) {
        if (b == null) return;
        dst.set(x, y - 14f, x + b.getWidth() / ss, y - 14f + b.getHeight() / ss);
        cv.drawBitmap(b, null, dst, maskPaint);
    }

    private void drawOutlook(Canvas cv, int w, int h, float ease) {
        int n = fcHour.length;
        if (n == 0) return;
        int ink = skin.ink, track = Skin.lerp(skin.field, ink, 0.20f) | 0xFF000000;
        float x0 = w * 0.42f, x1 = w - 44f, bh = 26f, top = h - 44f, bot = top + bh, cell = (x1 - x0) / n, mid = top + bh / 2f;
        float xr = x0 + (x1 - x0) * ease;                       // grows left to right on wake
        cv.save();
        cv.clipRect(x0, top - 14f, xr, bot);
        p.setStyle(Paint.Style.FILL);
        p.setColor(track);
        cv.drawRoundRect(x0, top, x1, bot, bh / 2f, bh / 2f, p);
        p.setColor(ink);
        for (int i = 0; i < n; i++) {
            if (fcRain[i] <= 0.05f) continue;
            float a = x0 + i * cell, b = a + cell + 0.5f;
            cv.save();
            cv.clipRect(a, top, b, bot);
            cv.drawRoundRect(x0, top, x1, bot, bh / 2f, bh / 2f, p);
            cv.restore();
            float step = Math.min(11f, 3f + fcRain[i] * 3.2f);
            cv.drawRect(a + (i == 0 ? bh / 2f : 0f), top - step, b - (i == n - 1 ? bh / 2f : 0f), top + 1f, p);
        }
        float by = mid + 12f * Fonts.CAP / 2f;
        tp.setTextSize(12f); tp.setTextAlign(Paint.Align.LEFT);
        tb.setTextSize(12f); tb.setTextAlign(Paint.Align.LEFT);
        for (int i = 0; i < n; i += 3) {
            boolean wetCell = fcRain[i] > 0.05f;
            float x = x0 + i * cell + (i == 0 ? 14f : 6f);
            String hr = i == 0 ? "NOW" : hourLabel(fcHour[i], false);
            tp.setColor(wetCell ? Skin.alpha(skin.field, 0.75f) : Skin.alpha(ink, 0.66f));
            cv.drawText(hr, x, by, tp);
            tb.setColor(wetCell ? skin.field : ink);
            cv.drawText(fcTemp[i] + "\u00B0", x + tp.measureText(hr) + 7f, by, tb);
        }
        cv.restore();
        tb.setTextAlign(Paint.Align.CENTER);
    }
}
