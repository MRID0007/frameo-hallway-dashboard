package com.example.hallwayframe;

import android.animation.TimeInterpolator;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import java.util.ArrayList;

/**
 * Redraw pacing for everything that animates.
 *
 * This panel refreshes at 56.6 Hz, but its GPU (Mali-400 MP2 at 297 MHz, its only speed) cannot fill a frame in
 * one refresh: besides the app's own drawing, SurfaceFlinger re-composites the whole screen on it every frame,
 * because the panel is physically portrait and every frame has to be rotated (measured: ~20 ms of GPU work per
 * frame against a 17.65 ms refresh). Asking for every refresh therefore gives ~45 uneven frames a second, with a
 * dropped frame every fifth or so and the buffer queue permanently backed up (60 ms of extra lag).
 *
 * So nothing here redraws on every refresh. Views ask for their next frame through {@link #next}, and all of them
 * are redrawn together on every SECOND refresh: an even 28 frames a second, each shown for exactly two refreshes,
 * with the queue empty. The physics everywhere is time-based, so it is unaffected.
 */
final class Pace implements Choreographer.FrameCallback {

    private static final Pace I = new Pace();

    private final ArrayList<View> views = new ArrayList<View>();
    private final ArrayList<Runnable> runs = new ArrayList<Runnable>(), due = new ArrayList<Runnable>();
    private boolean posted = false;
    private int beat = 0, quiet = 0;

    private Pace() {}

    /** Redraw this view on the next paced frame (the paced equivalent of postInvalidateOnAnimation). UI thread only. */
    static void next(View v) {
        if (!I.views.contains(v)) I.views.add(v);
        I.arm();
    }

    /** Run this on the next paced frame, just before the views are redrawn. UI thread only. */
    static void post(Runnable r) {
        I.runs.add(r);
        I.arm();
    }

    static void cancel(Runnable r) { I.runs.remove(r); }

    private void arm() {
        quiet = 0;
        if (!posted) { posted = true; Choreographer.getInstance().postFrameCallback(this); }
    }

    @Override public void doFrame(long frameTimeNanos) {
        beat ^= 1;
        if (beat == 0) {
            if (!runs.isEmpty()) {                               // they may post themselves again: run a snapshot
                due.clear(); due.addAll(runs); runs.clear();
                for (int i = 0; i < due.size(); i++) due.get(i).run();
                due.clear();
            }
            for (int i = 0; i < views.size(); i++) views.get(i).invalidate();
            views.clear();
        }
        // keep the beat going for a moment after the last request, so a view that asks again a frame later stays in step
        if (views.isEmpty() && runs.isEmpty() && ++quiet > 4) { posted = false; return; }
        Choreographer.getInstance().postFrameCallback(this);
    }

    // ------------------------------------------------------------------ paced property animations

    /** Something to move: called with the eased progress 0..1 on every paced frame. */
    interface Step { void at(float k); }

    /**
     * A running animation; {@link #stop} it to cancel (its end action then does not run).
     * It keeps its own clock, which starts at its first frame and never advances more than a frame and a half at a
     * time: opening something heavy (the first frame of the transit board takes a while) then delays the movement
     * instead of swallowing it.
     */
    static final class Anim implements Runnable {
        private static final long MAX_STEP_MS = 55;
        private final Step step; private final long ms; private final TimeInterpolator ease; private final Runnable end;
        private long last = 0, elapsed;
        private boolean live = true;
        private Anim(Step s, long delay, long dur, TimeInterpolator e, Runnable endAction) {
            step = s; elapsed = -delay; ms = Math.max(1, dur); ease = e; end = endAction;
        }
        void stop() { live = false; cancel(this); }
        boolean running() { return live; }
        @Override public void run() {
            if (!live) return;
            long now = SystemClock.uptimeMillis();
            if (last != 0) elapsed += Math.min(MAX_STEP_MS, now - last);
            last = now;
            if (elapsed < 0) { post(this); return; }
            float t = elapsed / (float) ms;
            if (t >= 1f) { live = false; step.at(1f); if (end != null) end.run(); return; }
            step.at(ease == null ? t : ease.getInterpolation(t));
            post(this);
        }
    }

    /** Animate on the paced beat (a ViewPropertyAnimator would redraw on every refresh). */
    static Anim animate(Step step, long delayMs, long durationMs, TimeInterpolator ease, Runnable endAction) {
        Anim a = new Anim(step, delayMs, durationMs, ease, endAction);
        if (delayMs <= 0) step.at(ease == null ? 0f : ease.getInterpolation(0f));
        post(a);
        return a;
    }
}
