package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Typeface;

/**
 * The app's one typeface: JetBrains Mono (OFL), bundled with real Regular and Bold weights. The
 * system monospace has no bold, and its fake-bold M/W glyphs render chopped at this pixel size.
 */
final class Fonts {
    /** Cap height as a fraction of the text size — used to centre capitals vertically. */
    static final float CAP = 0.73f;

    private static Typeface regular, bold;

    static synchronized Typeface regular(Context c) {
        if (regular == null) regular = load(c, "fonts/mono-regular.ttf", Typeface.MONOSPACE);
        return regular;
    }

    static synchronized Typeface bold(Context c) {
        if (bold == null) bold = load(c, "fonts/mono-bold.ttf", Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        return bold;
    }

    private static Typeface load(Context c, String path, Typeface fallback) {
        try { return Typeface.createFromAsset(c.getAssets(), path); } catch (Exception e) { return fallback; }
    }

    private Fonts() {}
}
