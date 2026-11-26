package com.example.hallwayframe;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.util.Log;

import java.util.concurrent.LinkedBlockingQueue;

/**
 * The frame's speaker, for alerts: an alarm made here (no recordings, no speech), one at a time on a thread of its own.
 * Watch and Act is a soft two-note chime, twice; an Emergency Warning three rising pips, three times, then all of it
 * again. Deliberately not the Standard Emergency Warning Signal, which is reserved for broadcasters.
 * Emergency Warnings play on the alarm channel (loud enough to wake someone), the rest on the media channel; the app
 * never changes either volume.
 */
final class AlertVoice {
    static int stream(int level) { return level >= 3 ? AudioManager.STREAM_ALARM : AudioManager.STREAM_MUSIC; }
    private static final int RATE = 22050;

    private final LinkedBlockingQueue<Object[]> queue = new LinkedBlockingQueue<Object[]>();

    AlertVoice() {
        Thread t = new Thread(new Runnable() { public void run() { loop(); } }, "AlertVoice");
        t.setDaemon(true);
        t.start();
    }

    /** Sound the alarm for a new alert of this level. */
    void announce(int level) { queue.offer(new Object[]{level}); }

    private void loop() {
        while (true) {
            try {
                Object[] job = queue.take();
                int level = (Integer) job[0];
                tone(level);
                if (level >= 3) { Thread.sleep(900); tone(level); }
            } catch (InterruptedException e) { return; }
            catch (Throwable e) { Log.w("FRAME", "alert voice: " + e); }
        }
    }

    // ---------------------------------------------------------------- the tones

    private void tone(int level) throws InterruptedException {
        short[] pcm = level >= 3 ? pips() : chime();
        AudioTrack t = new AudioTrack(stream(level), RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, pcm.length * 2, AudioTrack.MODE_STATIC);
        try {
            t.write(pcm, 0, pcm.length);
            t.play();
            Thread.sleep(pcm.length * 1000L / RATE + 120);
        } finally { t.release(); }
    }

    /** Watch and Act: two bell-like notes, high then lower, twice. */
    private static short[] chime() {
        float[] notes = {1318.5f, 1046.5f, 1318.5f, 1046.5f};
        float[] at = {0f, 0.42f, 1.15f, 1.57f};
        return render(notes, at, 0.95f, 3.2f, 2.5f);
    }

    /** Emergency: three rising pips, three times. */
    private static short[] pips() {
        float[] base = {784f, 987.8f, 1174.7f};
        float[] notes = new float[9], at = new float[9];
        for (int r = 0; r < 3; r++) for (int i = 0; i < 3; i++) { notes[r * 3 + i] = base[i]; at[r * 3 + i] = r * 0.95f + i * 0.2f; }
        return render(notes, at, 0.30f, 9f, 2.9f);
    }

    /** Sine notes with a couple of soft harmonics and an exponential decay, mixed at the given start times. */
    private static short[] render(float[] f, float[] at, float len, float decay, float total) {
        int n = (int) (total * RATE);
        float[] mix = new float[n];
        for (int k = 0; k < f.length; k++) {
            int s0 = (int) (at[k] * RATE), m = (int) (len * RATE);
            for (int i = 0; i < m && s0 + i < n; i++) {
                double t = i / (double) RATE;
                double env = Math.min(1.0, t / 0.006) * Math.exp(-decay * t);
                double w = 2 * Math.PI * f[k] * t;
                mix[s0 + i] += (float) (env * (Math.sin(w) + 0.28 * Math.sin(2 * w) + 0.08 * Math.sin(3 * w)));
            }
        }
        float peak = 0f;
        for (float v : mix) peak = Math.max(peak, Math.abs(v));
        short[] out = new short[n];
        float g = peak > 0f ? 0.7f * 32767f / peak : 0f;
        for (int i = 0; i < n; i++) out[i] = (short) (mix[i] * g);
        return out;
    }
}
