package com.example.hallwayframe;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * The frame's speaker, for alerts: a tone, then the warning read out by Home Assistant's own voice (Piper, the same
 * one the desk phone uses; the frame asks for the sentence as an MP3 and plays it). One announcement at a time, in
 * order, on a thread of its own.
 *
 * The tones are made here, not recordings: Watch and Act is a soft two-note chime, an Emergency Warning three rising
 * pips, three times. (Deliberately not the Standard Emergency Warning Signal, which is reserved for broadcasters.)
 * The volume is the frame's own media volume; the app never changes it.
 */
final class AlertVoice {
    static final int STREAM = AudioManager.STREAM_MUSIC;
    private static final int RATE = 22050;

    private final Context ctx;
    private final LinkedBlockingQueue<Object[]> queue = new LinkedBlockingQueue<Object[]>();
    private volatile HaWs ha;

    AlertVoice(Context c) {
        ctx = c.getApplicationContext();
        Thread t = new Thread(new Runnable() { public void run() { loop(); } }, "AlertVoice");
        t.setDaemon(true);
        t.start();
    }

    void setHa(HaWs h) { ha = h; }

    /** Tone, then the sentence spoken (and for an emergency, the tone again after it). */
    void announce(int level, String sentence) { queue.offer(new Object[]{level, sentence}); }

    private void loop() {
        while (true) {
            try {
                Object[] job = queue.take();
                int level = (Integer) job[0]; String say = (String) job[1];
                byte[] speech = say == null || say.length() == 0 ? null : speech(say);      // fetch first, so the voice follows the tone at once
                tone(level);
                if (speech != null) play(speech); else if (say != null && say.length() > 0) Log.w("FRAME", "alert voice: no speech, tone only");
                if (level >= 3) { Thread.sleep(600); tone(level); }
            } catch (InterruptedException e) { return; }
            catch (Throwable e) { Log.w("FRAME", "alert voice: " + e); }
        }
    }

    // ---------------------------------------------------------------- the tones

    private void tone(int level) throws InterruptedException {
        short[] pcm = level >= 3 ? pips() : chime();
        AudioTrack t = new AudioTrack(STREAM, RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, pcm.length * 2, AudioTrack.MODE_STATIC);
        try {
            t.write(pcm, 0, pcm.length);
            t.play();
            Thread.sleep(pcm.length * 1000L / RATE + 120);
        } finally { t.release(); }
    }

    /** Two bell-like notes, high then lower, twice. */
    private static short[] chime() {
        float[] notes = {1318.5f, 1046.5f, 1318.5f, 1046.5f};
        float[] at = {0f, 0.42f, 1.15f, 1.57f};
        return render(notes, at, 0.95f, 3.2f, 2.5f);
    }

    /** Three rising pips, three times. */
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

    // ---------------------------------------------------------------- the voice

    /** Ask Home Assistant to speak the sentence; the MP3, or null if it could not. */
    private byte[] speech(String say) {
        HaWs h = ha;
        if (h == null) return null;
        try {
            JSONObject body = new JSONObject().put("engine_id", "tts.piper").put("message", say)
                    .put("options", new JSONObject().put("preferred_format", "mp3"));
            String r = h.httpPost("/api/tts_get_url", body);
            if (r == null) return null;
            String path = new JSONObject(r).optString("path");
            return path.startsWith("/api/") ? h.httpBytes(path) : null;
        } catch (Exception e) { return null; }
    }

    private void play(byte[] mp3) throws Exception {
        File f = new File(ctx.getCacheDir(), "alert-voice.mp3");
        FileOutputStream o = new FileOutputStream(f); o.write(mp3); o.close();
        final Object done = new Object();
        MediaPlayer mp = new MediaPlayer();
        try {
            mp.setAudioStreamType(STREAM);
            mp.setDataSource(f.getAbsolutePath());
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() { public void onCompletion(MediaPlayer m) { synchronized (done) { done.notifyAll(); } } });
            mp.prepare();
            mp.start();
            synchronized (done) { done.wait(Math.max(2000, mp.getDuration() + 1500)); }
        } finally { mp.release(); }
    }
}
