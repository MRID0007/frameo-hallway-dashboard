package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import java.io.InputStream;

/**
 * Small weather icons for the dark panel, put together from the same clay sprites as the poster (a sun with its
 * rays, clouds, the moon, a bolt) plus flat rain, snow, fog and wind marks. One instance draws icons of one size;
 * its sprites are scaled once to exactly that size on this screen.
 */
final class WxIcon {
    private static final int CLOUD = 0xFFE6E8EE, CLOUD_BACK = 0xFFA4A8B4, SUN = 0xFFFFC533, RAIN = 0xFF63B4FF, SNOW = 0xFFF2F4F8;

    private final float s;                    // icon height in layout pixels
    private final Bitmap cloud, cloudBack, sun, ray, sunS, rayS, moon, bolt;
    private final Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ColorFilter cloudF, cloudBackF, sunF, boltF;
    private final RectF dst = new RectF();

    /** @param size icon height in layout pixels; @param ss panel pixels per layout pixel */
    WxIcon(Context c, float size, float ss) {
        s = size;
        Bitmap rc = asset(c, "ic_cloud.png"), rs = asset(c, "ic_sun.png"), rr = asset(c, "ic_ray.png"), rm = asset(c, "ic_moon.png"), rb = asset(c, "ic_bolt.png");
        cloud = fit(rc, 1.20f * s * ss);
        cloudBack = fit(rc, 0.84f * s * ss);
        sun = fit(rs, 2f * 0.33f * s * ss);                    // sprite half-width = 1.06 x the ball's radius
        ray = fit(rr, 2f * 0.33f * 1.755f * s * ss);
        sunS = fit(rs, 2f * 0.25f * s * ss);
        rayS = fit(rr, 2f * 0.25f * 1.755f * s * ss);
        moon = fit(rm, 2f * 0.36f * s * ss);
        bolt = fit(rb, 0.30f * s * ss);
        cloudF = Skin.ramp(CLOUD, Skin.shade(CLOUD, Skin.PANEL, 0.42f), 0.60f, 0.98f);
        cloudBackF = Skin.ramp(CLOUD_BACK, Skin.shade(CLOUD_BACK, Skin.PANEL, 0.42f), 0.60f, 0.98f);
        sunF = Skin.ramp(SUN, Skin.shade(SUN, Skin.PANEL, 0.30f), 0.50f, 0.95f);
        boltF = new LightingColorFilter(0xFFFFFFFF, 0x00503408);
        p.setStrokeCap(Paint.Cap.ROUND);
    }

    private static Bitmap asset(Context c, String name) {
        try { InputStream is = c.getAssets().open(name); Bitmap b = BitmapFactory.decodeStream(is); is.close(); return b; }
        catch (Exception e) { return null; }
    }

    /** Scale to a width in panel pixels. */
    private static Bitmap fit(Bitmap b, float width) {
        if (b == null) return null;
        int w = Math.max(2, Math.round(width));
        return Sys.scaled(b, w, Math.max(1, Math.round(b.getHeight() * w / (float) b.getWidth())));
    }

    private void sprite(Canvas cv, Bitmap b, ColorFilter f, float cx, float cy, float w, int alpha) {
        if (b == null) return;
        float h = w * b.getHeight() / b.getWidth();
        bp.setColorFilter(f); bp.setAlpha(alpha);
        dst.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
        cv.drawBitmap(b, null, dst, bp);
    }

    private void sunAt(Canvas cv, float cx, float cy, boolean small, int alpha) {
        float r = (small ? 0.25f : 0.33f) * s;
        sprite(cv, small ? rayS : ray, sunF, cx, cy, 2f * r * 1.755f, alpha);
        sprite(cv, small ? sunS : sun, sunF, cx, cy, 2f * r, alpha);
    }

    private void drops(Canvas cv, float cx, float y, int n, float gap, int col, int alpha) {
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(0.075f * s); p.setColor(Skin.alpha(col, alpha / 255f));
        for (int i = 0; i < n; i++) {
            float x = cx + (i - (n - 1) / 2f) * gap, yy = y + (i % 2) * 0.07f * s;
            cv.drawLine(x + 0.035f * s, yy, x - 0.035f * s, yy + 0.15f * s, p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    private void dots(Canvas cv, float cx, float y, int n, float gap, float r, int col, int alpha) {
        p.setStyle(Paint.Style.FILL); p.setColor(Skin.alpha(col, alpha / 255f));
        for (int i = 0; i < n; i++) cv.drawCircle(cx + (i - (n - 1) / 2f) * gap, y + (i % 2) * 0.09f * s, r, p);
    }

    /**
     * Draw the icon for a Home Assistant weather condition ("partlycloudy", "lightning-rainy", ...) centred on (cx, cy).
     * @param alpha 0..1
     */
    void draw(Canvas cv, String cond, float cx, float cy, float alpha) {
        String c = cond == null ? "" : cond;
        int a = Math.round(255 * (alpha < 0 ? 0 : alpha > 1 ? 1 : alpha));
        if (a == 0) return;
        boolean storm = c.contains("lightning") || c.contains("thunder");
        boolean sleet = c.contains("snowy-rainy") || c.contains("sleet");
        boolean rain = c.contains("rain") || c.contains("pour");
        if (c.equals("sunny") || c.equals("clear")) { sunAt(cv, cx, cy, false, a); return; }
        if (c.contains("night")) { sprite(cv, moon, null, cx, cy, 0.72f * s, a); return; }
        if (c.contains("partly")) {
            sunAt(cv, cx - 0.26f * s, cy - 0.14f * s, true, a);
            sprite(cv, cloud, cloudF, cx + 0.12f * s, cy + 0.13f * s, 1.02f * s, a);
            return;
        }
        boolean under = storm || sleet || rain || c.contains("snow") || c.contains("hail") || c.contains("fog") || c.contains("wind");
        float up = under ? 0.15f * s : 0f, low = cy + 0.31f * s;
        sprite(cv, cloudBack, cloudBackF, cx - 0.20f * s, cy - 0.12f * s - up, 0.84f * s, a);
        sprite(cv, cloud, cloudF, cx + 0.06f * s, cy + 0.07f * s - up, 1.20f * s, a);
        if (storm) {
            if (rain) drops(cv, cx - 0.06f * s, low - 0.05f * s, 2, 0.62f * s, RAIN, a);
            sprite(cv, bolt, boltF, cx + 0.03f * s, low + 0.03f * s, 0.30f * s, a);
        } else if (sleet) {
            drops(cv, cx - 0.16f * s, low - 0.05f * s, 2, 0.56f * s, RAIN, a);
            dots(cv, cx + 0.12f * s, low + 0.02f * s, 2, 0.56f * s, 0.055f * s, SNOW, a);
        } else if (c.contains("pour")) drops(cv, cx + 0.04f * s, low - 0.07f * s, 5, 0.21f * s, RAIN, a);
        else if (rain) drops(cv, cx + 0.04f * s, low - 0.05f * s, 3, 0.30f * s, RAIN, a);
        else if (c.contains("snow")) dots(cv, cx + 0.04f * s, low, 3, 0.30f * s, 0.058f * s, SNOW, a);
        else if (c.contains("hail")) dots(cv, cx + 0.04f * s, low - 0.02f * s, 4, 0.22f * s, 0.045f * s, SNOW, a);
        else if (c.contains("fog") || c.contains("mist") || c.contains("haz")) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(0.075f * s); p.setColor(Skin.alpha(Skin.PANEL_SUB, a / 255f));
            cv.drawLine(cx - 0.46f * s, low - 0.02f * s, cx + 0.50f * s, low - 0.02f * s, p);
            cv.drawLine(cx - 0.22f * s, low + 0.13f * s, cx + 0.34f * s, low + 0.13f * s, p);
            p.setStyle(Paint.Style.FILL);
        } else if (c.contains("wind")) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(0.07f * s); p.setColor(Skin.alpha(Skin.PANEL_INK, a / 255f * 0.8f));
            cv.drawLine(cx - 0.62f * s, low - 0.03f * s, cx + 0.10f * s, low - 0.03f * s, p);
            cv.drawLine(cx - 0.34f * s, low + 0.12f * s, cx + 0.38f * s, low + 0.12f * s, p);
            p.setStyle(Paint.Style.FILL);
        }
    }
}
