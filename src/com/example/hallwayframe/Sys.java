package com.example.hallwayframe;

import java.lang.reflect.Method;

/** Small platform helpers. */
final class Sys {
    private static Method get;

    /** Panel pixels per layout pixel (the whole interface is laid out 1024 wide and scaled to the panel). */
    static float ss = 1.25f;

    /**
     * A system property ("" if unset), read in-process. Used for the preview hooks
     * (`adb shell setprop debug.frame.* ...`); spawning `getprop` instead would cost a fork on the UI thread.
     */
    static String prop(String key) {
        try {
            if (get == null) get = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
            String s = (String) get.invoke(null, key);
            return s == null ? "" : s.trim();
        } catch (Throwable t) { return ""; }
    }

    /**
     * Scale a bitmap down to w x h well: by halves (each a true 2x2 average) until the last step. One big bilinear
     * jump skips most of the source pixels, which turns the fine grain of the clay renders into noise.
     */
    static android.graphics.Bitmap scaled(android.graphics.Bitmap b, int w, int h) {
        if (b == null) return null;
        w = Math.max(1, w); h = Math.max(1, h);
        while (b.getWidth() >= 2 * w && b.getHeight() >= 2 * h)
            b = android.graphics.Bitmap.createScaledBitmap(b, b.getWidth() / 2, b.getHeight() / 2, true);
        return b.getWidth() == w && b.getHeight() == h ? b : android.graphics.Bitmap.createScaledBitmap(b, w, h, true);
    }

    /** The nearest whole panel pixel to a layout coordinate, back in layout units. */
    static float snap(float v) { return Math.round(v * ss) / ss; }

    private Sys() {}
}
