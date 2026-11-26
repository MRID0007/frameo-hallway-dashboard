package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import java.io.InputStream;

/**
 * The temperature, composed from Blender-rendered chiselled 3D numerals (assets n0..n9, ndeg,
 * nminus — rendered white, multiplied by the skin's ink). Each glyph is its own little physical
 * object on a spring: they drop in one after another on wake, hop when the value changes, and
 * jump away from your finger when tapped.
 */
public class DigitView extends View {

    private static Bitmap[] raw;             // the cropped renders at full size, shared; dropped by trim()
    private static final java.util.HashMap<Integer, Bitmap[]> sets = new java.util.HashMap<Integer, Bitmap[]>();
    private final Bitmap[] glyphs;           // this view's glyphs, scaled to exactly its height on the panel
    private static final String[] FILES =
        {"n0","n1","n2","n3","n4","n5","n6","n7","n8","n9","nminus","ndeg"};
    private static final int MAXG = 5;
    private static final float K = 190f, C = 15f;     // spring stiffness / damping (a little bouncy)

    private final int heightPx;
    private final int pad;                              // headroom so a hop is not clipped
    private String text = "";
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF dst = new RectF();

    private final float[] oy = new float[MAXG], vy = new float[MAXG], delay = new float[MAXG], fade = new float[MAXG];
    private long last = 0;
    private boolean animating = false;
    private Runnable onTap;

    public void setOnTap(Runnable r) { onTap = r; }

    public DigitView(Context c, int heightPx) {
        super(c);
        this.heightPx = heightPx;
        this.pad = Math.round(heightPx * 0.16f / 4f) * 4;     // a multiple of 4 layout px: a whole number of panel pixels
        for (int i = 0; i < MAXG; i++) fade[i] = 1f;
        glyphs = set(c, Math.round(heightPx * Sys.ss));
    }

    /** The twelve glyphs scaled (well, once) to a height in panel pixels. */
    static synchronized Bitmap[] set(Context c, int px) {
        Bitmap[] s = sets.get(px);
        if (s != null) return s;
        if (raw == null) raw = load(c);
        s = new Bitmap[raw.length];
        for (int i = 0; i < raw.length; i++)
            if (raw[i] != null) s[i] = Sys.scaled(raw[i], Math.max(1, Math.round(raw[i].getWidth() * px / (float) raw[i].getHeight())), px);
        sets.put(px, s);
        return s;
    }

    /** Forget the full-size renders once every size in use has been made (they hold about 8 MB). */
    static synchronized void trim() { raw = null; }

    /** The numerals' colour, and the colour of the field they stand on (it tints their shadowed sides). */
    public void setInk(int ink, int field) { paint.setColorFilter(inkFilter(ink, field)); invalidate(); }

    /**
     * The tint for a numeral colour. In the renders the faces sit at a shading of about 0.86 and the extruded
     * sides at about 0.56: faces take the ink itself, sides its shadow colour, so the chiselled facets read as
     * solid coloured objects. Very dark inks have their faces lifted a little, or the facets would vanish.
     */
    static ColorFilter inkFilter(int ink, int field) {
        float dk = 1f - Skin.luma(ink) / 255f;
        int lit = Skin.lerp(ink | 0xFF000000, 0xFFFFFFFF, 0.22f * dk * dk);
        return Skin.ramp(lit, Skin.shade(lit, field, 0.38f), 0.56f, 0.86f);
    }

    /** The sprite for one character at a height in panel pixels, for other views that set numbers in the same chiselled type (null if there is none). */
    static Bitmap glyph(Context c, char ch, int px) {
        int i = idx(ch);
        return i < 0 ? null : set(c, px)[i];
    }

    public void setText(String t) {
        if (t == null) t = "";
        if (!t.equals(text)) {
            boolean first = text.length() == 0;
            text = t; requestLayout();
            if (!first) for (int i = 0; i < MAXG; i++) { vy[i] -= 330f; delay[i] = i * 0.06f; }
            kick();
        }
    }

    /** Wake choreography: every glyph falls in from above, one after another. */
    public void enter() {
        for (int i = 0; i < MAXG; i++) { oy[i] = -heightPx * 0.9f; vy[i] = 0; fade[i] = 0f; delay[i] = 0.05f + i * 0.09f; }
        kick();
    }

    private void kick() { if (!animating) { animating = true; last = 0; } invalidate(); }     // start now; the frames after are paced

    private static int idx(char ch) {
        if (ch >= '0' && ch <= '9') return ch - '0';
        if (ch == '-') return 10;
        if (ch == '°') return 11;
        return -1;
    }

    private static Bitmap[] load(Context c) {
        Bitmap[] raw = new Bitmap[FILES.length];
        int[][] lr = new int[FILES.length][2];
        int top = Integer.MAX_VALUE, bottom = -1;
        for (int i = 0; i < FILES.length; i++) {
            try {
                InputStream is = c.getAssets().open(FILES[i] + ".png");
                raw[i] = BitmapFactory.decodeStream(is);
                is.close();
            } catch (Exception e) { raw[i] = null; }
            if (raw[i] == null) continue;
            int w = raw[i].getWidth(), h = raw[i].getHeight();
            int[] px = new int[w * h];
            raw[i].getPixels(px, 0, w, 0, 0, w, h);
            int l = w, r = -1, t = h, b = -1;
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                if ((px[y * w + x] >>> 24) > 24) {
                    if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y;
                }
            }
            lr[i][0] = l; lr[i][1] = r;
            if (t < top) top = t; if (b > bottom) bottom = b;
        }
        Bitmap[] out = new Bitmap[FILES.length];
        for (int i = 0; i < FILES.length; i++) {
            if (raw[i] == null || lr[i][1] < lr[i][0] || bottom < top) continue;
            out[i] = Bitmap.createBitmap(raw[i], lr[i][0], top, lr[i][1] - lr[i][0] + 1, bottom - top + 1);
        }
        return out;
    }

    private float gap() { return Sys.snap(-heightPx * 0.02f); }      // the extruded sides overlap slightly, like the render

    private float glyphW(int i) {
        Bitmap g = glyphs[i];
        return g == null ? 0 : g.getWidth() * (heightPx / (float) g.getHeight());
    }

    @Override
    protected void onMeasure(int ws, int hs) {
        float w = 0; int n = 0;
        for (int k = 0; k < text.length(); k++) {
            int i = idx(text.charAt(k));
            if (i < 0 || glyphs == null || glyphs[i] == null) continue;
            w += glyphW(i); n++;
        }
        if (n > 1) w += gap() * (n - 1);
        setMeasuredDimension((int) Math.ceil(w) + 8, heightPx + pad + 8);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            float x = 0; int n = 0;
            for (int k = 0; k < text.length() && n < MAXG; k++) {
                int i = idx(text.charAt(k));
                if (i < 0 || glyphs == null || glyphs[i] == null) continue;
                float gw = glyphW(i), d = Math.abs(e.getX() - (x + gw / 2f));
                vy[n] -= 620f; delay[n] = Math.min(0.30f, d / 900f);       // the touched glyph goes first
                x += gw + gap(); n++;
            }
            kick();
            if (onTap != null) onTap.run();
            return true;
        }
        return true;
    }

    @Override
    protected void onDraw(Canvas cv) {
        if (glyphs == null) return;
        float dt = 0f;
        if (animating) {
            long now = System.nanoTime();
            dt = last == 0 ? 0.016f : Math.min(0.04f, (now - last) / 1e9f);
            last = now;
        }
        boolean moving = false;
        float x = 0; int n = 0;
        for (int k = 0; k < text.length() && n < MAXG; k++) {
            int i = idx(text.charAt(k));
            if (i < 0 || glyphs[i] == null) continue;
            if (animating) {
                if (delay[n] > 0) { delay[n] -= dt; moving = true; }
                else {
                    vy[n] += (-K * oy[n] - C * vy[n]) * dt;
                    oy[n] += vy[n] * dt;
                    if (oy[n] > 0 && vy[n] > 0) { oy[n] = 0; vy[n] = -vy[n] * 0.32f; }   // lands on the baseline
                    fade[n] = Math.min(1f, fade[n] + dt * 5f);
                    if (Math.abs(oy[n]) > 0.4f || Math.abs(vy[n]) > 6f || fade[n] < 1f) moving = true;
                    else { oy[n] = 0; vy[n] = 0; }
                }
            }
            float gw = glyphW(i);
            float squash = oy[n] == 0 && animating ? 1f : 1f + Math.max(-0.05f, Math.min(0.05f, -vy[n] / 9000f));
            float gh = heightPx * squash;
            float top = pad + oy[n] + (heightPx - gh);
            if (oy[n] == 0f && squash == 1f) top = Sys.snap(top);                // at rest: exactly on the panel's pixels
            dst.set(x, top, x + gw, top + gh);
            paint.setAlpha(Math.round(255 * fade[n]));
            cv.drawBitmap(glyphs[i], null, dst, paint);
            x += gw + gap(); n++;
        }
        if (animating) {
            if (moving) Pace.next(this); else animating = false;
        }
    }
}
