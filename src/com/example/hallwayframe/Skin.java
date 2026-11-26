package com.example.hallwayframe;

/**
 * One poster skin per kind of weather: a flat saturated field and a single ink colour that the
 * numerals, labels and precipitation all share, plus tints for the Blender sprites (which are
 * rendered white so they can be multiplied into any skin).
 *
 * The deck below the poster is always the same dark panel; only its accent follows the skin.
 */
final class Skin {
    // dark instrument panel (constant)
    static final int PANEL = 0xFF121215, PANEL_INK = 0xFFF2F2F4, PANEL_SUB = 0xFF8D8D97, PANEL_TRACK = 0xFF27272C;

    final int field;      // poster background
    final int ink;        // poster text, numerals, rain
    final int disc;       // sun tint (0 = no sun)
    final int cloud;      // multiply tint for the white clay clouds
    final int accent;     // deck fills / highlights
    final boolean night;
    /** Extra atmosphere on top of the weather: SUNSET = striped setting sun, DUSK = first stars, STARRY = the full night sky. */
    static final int PLAIN = 0, SUNSET = 1, DUSK = 2, STARRY = 3;
    int mood = PLAIN;

    private Skin mood(int m) { mood = m; return this; }

    private Skin(int field, int ink, int disc, int cloud, int accent, boolean night) {
        this.field = field; this.ink = ink; this.disc = disc; this.cloud = cloud; this.accent = accent; this.night = night;
    }

    /** @param sunElev sun elevation in degrees (NaN if unknown) — low sun gives the golden-hour skin. */
    static Skin of(String c, boolean night, double sunElev) {
        if (c == null) c = "";
        boolean storm = c.contains("lightning") || c.contains("thunder");
        boolean pour = c.contains("pour");
        boolean rain = c.contains("rain") || pour;
        boolean snow = c.contains("snow");
        boolean hail = c.contains("hail");
        boolean fog = c.contains("fog") || c.contains("mist") || c.contains("haz");
        boolean wind = c.contains("wind");
        boolean cloudy = c.equals("cloudy");
        boolean partly = c.contains("partly");

        if (night) {
            if (storm) return new Skin(0xFF160C2B, 0xFFFFE94A, 0, 0xFF5B4E86, 0xFF8257FF, true);
            if (snow)  return new Skin(0xFF121A2E, 0xFFDCE8F7, 0, 0xFF5E6A86, 0xFF7FA6F5, true);
            if (rain || hail) return new Skin(0xFF0B0F2E, 0xFF9FD8FF, 0, 0xFF3F4870, 0xFF4F78FF, true);
            if (cloudy || fog) return new Skin(0xFF15161A, 0xFFD3D5DB, 0, 0xFF54555E, 0xFFD3D5DB, true);
            // twilight: the sun is only just down
            if (!Double.isNaN(sunElev) && sunElev > -8.0) return new Skin(0xFF2C2166, 0xFFFFD2B3, 0, 0xFF8274B8, 0xFFB974F2, true).mood(DUSK);
            return new Skin(0xFF0B1238, 0xFFF3E9C6, 0, 0xFF46507E, 0xFFF2D36B, true).mood(STARRY);   // clear / partly: moon and stars
        }
        if (storm) return new Skin(0xFF2A1750, 0xFFFFE94A, 0, 0xFF9485C4, 0xFF8257FF, false);
        if (snow)  return new Skin(0xFFDCE8F7, 0xFF2947A0, 0, 0xFFFFFFFF, 0xFF6F9BF2, false);
        if (hail)  return new Skin(0xFF3A4A70, 0xFFD6E6FF, 0, 0xFFC3CEE6, 0xFF7C97D6, false);
        if (pour)  return new Skin(0xFF152A72, 0xFFA8E6FF, 0, 0xFFB7C6EC, 0xFF3F6BFF, false);
        if (rain)  return new Skin(0xFF1F3F9E, 0xFFA8E6FF, 0, 0xFFCBD8F5, 0xFF3F6BFF, false);
        if (fog)   return new Skin(0xFFB9BDB4, 0xFF39403B, 0, 0xFFE9EBE5, 0xFFA9B2A6, false);
        if (cloudy) return new Skin(0xFF7C89A6, 0xFFFFFFFF, 0xFFFFE7A6, 0xFFF4F6FA, 0xFF9AA8C8, false);
        boolean golden = !Double.isNaN(sunElev) && sunElev < 7.0;
        if (golden) return new Skin(0xFFFF7442, 0xFF46155A, 0xFFFFD23F, 0xFFFFE4D4, 0xFFFF7442, false).mood(SUNSET);
        if (wind && !partly) return new Skin(0xFF12A38A, 0xFFF1FFE0, 0xFFFFE94A, 0xFFFFFFFF, 0xFF19C2A5, false);
        if (partly || wind) return new Skin(0xFF2F7BF6, 0xFFFFFFFF, 0xFFFFD43B, 0xFFFFFFFF, 0xFF2F7BF6, false);
        return new Skin(0xFFF2567C, 0xFFFFE94A, 0xFFFFE94A, 0xFFFFFFFF, 0xFFF2567C, false);   // clear, sunny
    }

    int sub() { return (ink & 0x00FFFFFF) | 0xA6000000; }

    /** Hold the poster for two seconds to pick one of these; AUTO follows the weather. */
    // New themes go on the END of this list: the chosen theme is remembered by its position.
    static final String[] THEMES = {"AUTO", "SUNSET", "ROSE", "SKY", "TEAL", "INDIGO", "GRAPE", "ICE", "PAPER", "MIDNIGHT", "STARRY", "AURORA"};

    /** A fixed palette (index into THEMES, 1..). The weather object still follows the real weather. */
    static Skin theme(int i, boolean night) {
        return palette(i, night).mood(night ? STARRY : i == 1 ? SUNSET : PLAIN);
    }

    private static Skin palette(int i, boolean night) {
        switch (i) {
            case 1: return new Skin(0xFFFF7442, 0xFF46155A, 0xFFFFD23F, 0xFFFFE4D4, 0xFFFF7442, night);
            case 2: return new Skin(0xFFF2567C, 0xFFFFE94A, 0xFFFFE94A, 0xFFFFFFFF, 0xFFF2567C, night);
            case 3: return new Skin(0xFF2F7BF6, 0xFFFFFFFF, 0xFFFFD43B, 0xFFFFFFFF, 0xFF2F7BF6, night);
            case 4: return new Skin(0xFF12A38A, 0xFFF1FFE0, 0xFFFFE94A, 0xFFFFFFFF, 0xFF19C2A5, night);
            case 5: return new Skin(0xFF1F3F9E, 0xFFA8E6FF, 0xFFFFD43B, 0xFFCBD8F5, 0xFF3F6BFF, night);
            case 6: return new Skin(0xFF2A1750, 0xFFFFE94A, 0xFFFFE94A, 0xFF9485C4, 0xFF8257FF, night);
            case 7: return new Skin(0xFFDCE8F7, 0xFF2947A0, 0xFFFFC53D, 0xFFFFFFFF, 0xFF6F9BF2, night);
            case 8: return new Skin(0xFFE9E9EC, 0xFF1A1A1E, 0xFFFF4F3D, 0xFF5A5A63, 0xFFFF4F3D, night);
            case 10: return new Skin(0xFF0B1238, 0xFFF3E9C6, 0xFFFFD23F, 0xFF46507E, 0xFFF2D36B, night);
            case 11: return new Skin(0xFF3B1E8E, 0xFF3FE8CF, 0xFF3FE8CF, 0xFFA899E6, 0xFF2DD4BF, night);   // purple field, teal ink: sun, stars and deck fills all teal
            default: return new Skin(0xFF101013, 0xFFE6E6EA, 0xFFFFB627, 0xFF4B4B54, 0xFFE9E3C8, night);
        }
    }

    /** Colour-wise blend of two skins (for transitions); structure (night, has-a-sun) comes from b. */
    static Skin mix(Skin a, Skin b, float t) {
        if (t >= 1f) return b;
        int disc = b.disc == 0 ? 0 : lerp(a.disc == 0 ? b.disc : a.disc, b.disc, t);
        return new Skin(lerp(a.field, b.field, t), lerp(a.ink, b.ink, t), disc, lerp(a.cloud, b.cloud, t), lerp(a.accent, b.accent, t), b.night).mood(b.mood);
    }

    boolean same(Skin o) {
        return o != null && field == o.field && ink == o.ink && disc == o.disc && cloud == o.cloud && accent == o.accent && night == o.night && mood == o.mood;
    }

    static int alpha(int color, float a) {
        int al = Math.round(((color >>> 24) & 0xFF) * (a < 0 ? 0 : a > 1 ? 1 : a));
        return (al << 24) | (color & 0x00FFFFFF);
    }

    static int lerp(int a, int b, float t) {
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF, aa = (a >>> 24) & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF, ba = (b >>> 24) & 0xFF;
        return (Math.round(aa + (ba - aa) * t) << 24) | (Math.round(ar + (br - ar) * t) << 16)
             | (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
    }

    // ---------- shading for the clay sprites ----------
    //
    // The sprites are rendered white. Multiplying white-and-grey by a colour gives dull, dirty shadows (yellow
    // goes olive); real objects do better: a shadow keeps its colour, shifts in hue, and picks up the surroundings.

    /** Perceived brightness of a colour, 0..255. */
    static float luma(int c) { return 0.299f * ((c >> 16) & 0xFF) + 0.587f * ((c >> 8) & 0xFF) + 0.114f * (c & 0xFF); }

    /**
     * The colour a lit surface falls to in shadow on a poster of the given field: darker, with its hue pulled toward
     * orange (warm colours) or blue (cool ones). Near-neutral surfaces (white clouds, white numerals) instead take on
     * the field behind them, without ever becoming lighter than their plain darkening.
     *
     * @param depth how much darker the shadow is, 0..1
     */
    static int shade(int c, int field, float depth) {
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(c | 0xFF000000, hsv);
        float h = hsv[0], s = hsv[1];
        boolean warm = h < 90f || h >= 300f;
        float d = ((warm ? 18f : 236f) - h + 540f) % 360f - 180f;                 // shortest way round to the target hue
        hsv[0] = (h + Math.max(-20f, Math.min(20f, d)) + 360f) % 360f;
        hsv[1] = Math.min(1f, s * 1.08f + 0.06f);
        hsv[2] *= 1f - depth;
        int coloured = android.graphics.Color.HSVToColor(hsv);
        int dark = lerp(c | 0xFF000000, 0xFF000000, depth), neutral = lerp(dark, field | 0xFF000000, 0.45f);
        float ln = luma(neutral), ld = luma(dark);
        if (ln > ld && ln > 0f) neutral = lerp(0xFF000000, neutral, ld / ln);
        float k = (s - 0.12f) / 0.25f;
        return lerp(neutral, coloured, k);
    }

    /**
     * A tint for a white sprite: wherever the render's shading is `ls` the result is `shade`, wherever it is `lh`
     * the result is `lit`, and it runs straight through and beyond those two points.
     */
    static android.graphics.ColorMatrixColorFilter ramp(int lit, int shade, float ls, float lh) {
        float[] m = new float[20];
        for (int ch = 0; ch < 3; ch++) {
            int sh = 16 - 8 * ch;
            float a = (lit >> sh) & 0xFF, b = (shade >> sh) & 0xFF;
            float gain = (a - b) / ((lh - ls) * 255f);
            m[ch * 5] = gain;                              // read the sprite's red channel: it is grey, R = G = B
            m[ch * 5 + 4] = b - ls * 255f * gain;
        }
        m[18] = 1f;
        return new android.graphics.ColorMatrixColorFilter(m);
    }

    /** Approximate display colour of a white light at the given colour temperature. */
    static int kelvin(int k) {
        double t = Math.max(1000, Math.min(12000, k)) / 100.0, r, g, b;
        if (t <= 66) { r = 255; g = 99.4708025861 * Math.log(t) - 161.1195681661; }
        else { r = 329.698727446 * Math.pow(t - 60, -0.1332047592); g = 288.1221695283 * Math.pow(t - 60, -0.0755148492); }
        if (t >= 66) b = 255; else if (t <= 19) b = 0; else b = 138.5177312231 * Math.log(t - 10) - 305.0447927307;
        return 0xFF000000 | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    private static int clamp(double v) { return (int) Math.max(0, Math.min(255, Math.round(v))); }
}
