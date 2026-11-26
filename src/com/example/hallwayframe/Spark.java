package com.example.hallwayframe;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/**
 * A numeric history (e.g. 24 hours of a temperature sensor) prepared for drawing as a smooth line.
 * The readings are resampled onto an even time grid, low-pass filtered so sensor jitter and
 * stair-steps don't show, and drawn as one curve through the points. LOW/HIGH come from the raw data.
 */
final class Spark {
    private static final int SAMPLES = 64;

    final float[] v;             // SAMPLES evenly spaced values, oldest .. now
    final float t0;              // where the data starts within the window, 0..1 (history may be shorter than the window)
    final float min, max, last;
    boolean endDot = true;       // mark the newest point ("now"); off for forecasts
    private final Path path = new Path();
    private float pw = -1, ph = -1, plo, phi;

    private Spark(float[] v, float t0, float min, float max, float last) {
        this.v = v; this.t0 = t0; this.min = min; this.max = max; this.last = last;
    }

    /** Build from recorder history (state strings; non-numeric states are skipped). Null if there is nothing to draw. */
    static Spark from(long[] times, String[] states, long start, long end) {
        if (times == null || times.length == 0 || end <= start) return null;
        int n = times.length, m = 0;
        float[] tt = new float[n], vv = new float[n];
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            float x;
            try { x = Float.parseFloat(states[i]); } catch (Exception e) { continue; }
            if (Float.isNaN(x)) continue;
            if (x < lo) lo = x; if (x > hi) hi = x;
            tt[m] = Math.max(0f, Math.min(1f, (times[i] - start) / (float) (end - start))); vv[m] = x; m++;
        }
        if (m == 0) return null;
        float first = tt[0], lastV = vv[m - 1];
        // resample evenly from the first reading to "now" (the latest value holds until now)
        float[] s = new float[SAMPLES];
        int k = 0;
        for (int i = 0; i < SAMPLES; i++) {
            float t = first + (1f - first) * i / (SAMPLES - 1);
            while (k < m - 1 && tt[k + 1] <= t) k++;
            if (k >= m - 1) s[i] = vv[m - 1];
            else {
                float span = tt[k + 1] - tt[k];
                s[i] = span <= 0f ? vv[k] : vv[k] + (vv[k + 1] - vv[k]) * Math.max(0f, (t - tt[k]) / span);
            }
        }
        // smooth: three passes of a 1-2-1 kernel (roughly a 45-minute Gaussian over 24 hours), ends held
        float[] b = new float[SAMPLES];
        for (int pass = 0; pass < 3; pass++) {
            b[0] = s[0]; b[SAMPLES - 1] = s[SAMPLES - 1];
            for (int i = 1; i < SAMPLES - 1; i++) b[i] = (s[i - 1] + 2f * s[i] + s[i + 1]) / 4f;
            float[] tmp = s; s = b; b = tmp;
        }
        return new Spark(s, first, lo, hi, lastV);
    }

    /** Draw into the box (x, y, w, h) with the value range lo..hi mapped bottom..top; ends in a dot at "now". */
    void draw(Canvas cv, Paint p, float x, float y, float w, float h, float lo, float hi, int color) {
        if (w != pw || h != ph || lo != plo || hi != phi) {            // rebuild the curve only when its geometry changes
            pw = w; ph = h; plo = lo; phi = hi;
            float span = Math.max(0.5f, hi - lo);
            path.rewind();
            float px = 0, py = 0;
            for (int i = 0; i < SAMPLES; i++) {
                float cx = (t0 + (1f - t0) * i / (SAMPLES - 1)) * w, cy = h - (v[i] - lo) / span * h;
                if (i == 0) path.moveTo(cx, cy);
                else path.quadTo(px, py, (px + cx) / 2f, (py + cy) / 2f);    // curve through the midpoints
                px = cx; py = cy;
            }
            path.lineTo(px, py);
        }
        float span = Math.max(0.5f, hi - lo), ey = h - (v[SAMPLES - 1] - lo) / span * h;
        cv.save();
        cv.translate(x, y);
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(2.6f); p.setColor(color);
        cv.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
        if (endDot) cv.drawCircle(w, ey, 4.4f, p);
        cv.restore();
    }
}
