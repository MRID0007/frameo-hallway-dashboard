package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;

/**
 * Theme picker, opened by holding the weather poster for two seconds. Each theme is a disc in its
 * field colour carrying a dot of its ink; AUTO follows the weather. Tapping one applies it at once —
 * the new colour wipes up the poster from directly above the swatch.
 */
public class ThemeSheet extends Sheet {

    public interface Picker { void themePicked(int index, float swatchX); }

    private static final float R = 31f, CY = 158f;

    private final Picker picker;
    private int[] fields = new int[0], inks = new int[0];
    private int sel = 0;
    private float[] pop = new float[0], popV = new float[0], delay = new float[0];

    public ThemeSheet(Context c, Host h, Picker p) { super(c, h); picker = p; }

    /** fields/inks: one pair per entry of Skin.THEMES (index 0 = what AUTO looks like right now). */
    public void open(int[] fieldColors, int[] inkColors, int selected) {
        fields = fieldColors; inks = inkColors; sel = selected;
        int n = fields.length;
        pop = new float[n]; popV = new float[n]; delay = new float[n];
        for (int i = 0; i < n; i++) delay[i] = 0.10f + 0.035f * i;
        begin();
    }

    private float gap() { return fields.length > 1 ? (getWidth() - 2 * X0 - 2 * R) / (fields.length - 1) : 0; }
    private float sx(int i) { return X0 + R + i * gap(); }

    @Override
    protected boolean drawBody(Canvas cv, float dt) {
        boolean busy = false;
        float off = stage(0);
        text(cv, "THEME", X0, 56f + off, 22f, true, INK, Paint.Align.LEFT);
        text(cv, "AUTO FOLLOWS THE WEATHER · HOLD THE WEATHER 2 SECONDS TO COME BACK HERE", X0 + width("THEME", 22f, true) + 18f, 56f + off, 12f, false, SUB, Paint.Align.LEFT);
        am = 1f;
        for (int i = 0; i < fields.length; i++) {
            if (delay[i] > 0) { delay[i] -= dt; busy = true; continue; }
            popV[i] += (300f * (1f - pop[i]) - 17f * popV[i]) * dt; pop[i] += popV[i] * dt;
            if (Math.abs(1f - pop[i]) > 0.004f || Math.abs(popV[i]) > 0.03f) busy = true; else { pop[i] = 1f; popV[i] = 0f; }
            float s = Math.max(0f, pop[i]), x = sx(i), r = R * s;
            p.setStyle(Paint.Style.FILL);
            p.setColor(fields[i]); cv.drawCircle(x, CY, r, p);
            if (((fields[i] >> 16) & 0xFF) + ((fields[i] >> 8) & 0xFF) + (fields[i] & 0xFF) < 110) {     // near-black field: outline it
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.4f); p.setColor(SUB); cv.drawCircle(x, CY, r - 0.7f, p); p.setStyle(Paint.Style.FILL);
            }
            p.setColor(inks[i]); cv.drawCircle(x + r * 0.30f, CY - r * 0.30f, r * 0.30f, p);
            if (i == sel) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.6f); p.setColor(INK);
                cv.drawCircle(x, CY, r + 7f, p); p.setStyle(Paint.Style.FILL);
            }
            am = Math.min(1f, s);
            text(cv, Skin.THEMES[i], x, CY + R + 30f, 11f, i == sel, i == sel ? INK : SUB, Paint.Align.CENTER);
            am = 1f;
        }
        return busy;
    }

    @Override
    protected boolean touchBody(MotionEvent e) {
        if (e.getActionMasked() != MotionEvent.ACTION_DOWN) return true;
        float x = e.getX(), y = e.getY();
        for (int i = 0; i < fields.length; i++) {
            float dx = x - sx(i), dy = y - CY;
            if (dx * dx + dy * dy > (R + 12f) * (R + 12f)) continue;
            sel = i; popV[i] += 5.5f;
            picker.themePicked(i, sx(i));
            invalidate();
            break;
        }
        return true;
    }
}
