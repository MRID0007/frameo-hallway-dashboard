package com.example.hallwayframe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * Base for the detail sheets that slide up over the deck (opaque, so nothing animates beneath):
 * shared type helpers, the DONE key, and the row cascade used when a sheet opens.
 */
abstract class Sheet extends View {

    interface Host { void sheetDone(); }

    static final int BG = Skin.PANEL, INK = Skin.PANEL_INK, SUB = Skin.PANEL_SUB, TRACK = Skin.PANEL_TRACK, HOT = 0xFFFF4F3D;
    static final float X0 = 44f;

    protected final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    protected final Typeface monoR, monoB;
    protected final Host host;
    protected float enterT = 9f, am = 1f;
    private float donePress = 0f, doneV = 0f;
    private boolean doneDown = false, swiping = false;
    private float swipeX, swipeY;
    private long last = 0;

    Sheet(Context c, Host h) {
        super(c);
        host = h;
        monoR = Fonts.regular(c); monoB = Fonts.bold(c);
        tx.setLetterSpacing(0.04f); tx.setHinting(Paint.HINTING_OFF);
    }

    /** Restart the opening cascade. */
    protected void begin() { enterT = 0f; last = 0; doneDown = false; donePress = 0f; invalidate(); }

    protected static float base(float cy, float size) { return cy + size * Fonts.CAP / 2f; }
    protected int c(int color) { return am >= 1f ? color : Skin.alpha(color, am); }

    protected void text(Canvas cv, String s, float x, float y, float size, boolean bold, int col, Paint.Align al) {
        tx.setTextAlign(al); tx.setTypeface(bold ? monoB : monoR); tx.setTextSize(size); tx.setColor(c(col));
        float trail = size * 0.04f;
        cv.drawText(s, x + (al == Paint.Align.RIGHT ? trail : al == Paint.Align.CENTER ? trail / 2f : 0f), y, tx);
    }

    protected float width(String s, float size, boolean bold) {
        tx.setTypeface(bold ? monoB : monoR); tx.setTextSize(size);
        return tx.measureText(s) - size * 0.04f;
    }

    /** Shorten s with an ellipsis so it fits maxW at the given size. */
    protected String clip(String s, float maxW, float size, boolean bold) {
        if (s == null) return "";
        if (width(s, size, bold) <= maxW) return s;
        int n = s.length();
        while (n > 1 && width(s.substring(0, n) + "\u2026", size, bold) > maxW) n--;
        return s.substring(0, n).trim() + "\u2026";
    }

    /** Begin a cascading row: sets the alpha and returns the y offset it should be drawn at. */
    protected float stage(int order) {
        float e = (enterT - 0.10f - order * 0.04f) / 0.30f;
        e = e < 0 ? 0 : e > 1 ? 1 : e;
        e = 1f - (1f - e) * (1f - e) * (1f - e);
        am = e;
        return (1f - e) * 16f;
    }

    /** 0..1 progress of the opening, eased — for things that grow rather than cascade. */
    protected float grow() {
        float e = (enterT - 0.12f) / 0.55f;
        e = e < 0 ? 0 : e > 1 ? 1 : e;
        return 1f - (1f - e) * (1f - e) * (1f - e);
    }

    private float doneL() { return getWidth() - X0 - 104f; }

    /** Draw the sheet's content. Return true while something is still animating. */
    protected abstract boolean drawBody(Canvas cv, float dt);

    protected boolean touchBody(MotionEvent e) { return true; }

    @Override
    protected final void onDraw(Canvas cv) {
        float w = getWidth();
        long nowNs = System.nanoTime();
        float dt = last == 0 ? 0.016f : Math.min(0.05f, (nowNs - last) / 1e9f);
        last = nowNs;
        boolean busy = false;
        if (enterT < 2f) { enterT += dt; busy = true; }
        cv.drawColor(BG);
        p.setStyle(Paint.Style.FILL);

        doneV += (420f * ((doneDown ? 1f : 0f) - donePress) - 24f * doneV) * dt; donePress += doneV * dt;
        if (Math.abs((doneDown ? 1f : 0f) - donePress) > 0.003f || Math.abs(doneV) > 0.02f) busy = true;
        float dl = doneL(), dr = w - X0, dtp = 28f, dbt = 66f, dcx = (dl + dr) / 2f, dcy = (dtp + dbt) / 2f;
        cv.save();
        float s = 1f - 0.08f * donePress; cv.scale(s, s, dcx, dcy);
        am = 1f;
        p.setColor(INK); cv.drawRoundRect(dl, dtp, dr, dbt, 19f, 19f, p);
        text(cv, "DONE", dcx, base(dcy, 14f), 14f, true, BG, Paint.Align.CENTER);
        cv.restore();

        busy |= drawBody(cv, dt);
        am = 1f;
        if (busy) Pace.next(this); else last = 0;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (x > doneL() - 12f && y < 78f) { doneDown = true; invalidate(); return true; }
                swiping = y < 80f; swipeX = x; swipeY = y;              // a downward drag from the title band closes the sheet
                break;
            case MotionEvent.ACTION_MOVE:
                if (swiping && y - swipeY > 64f && Math.abs(x - swipeX) < 80f) { swiping = false; host.sheetDone(); return true; }
                break;
            case MotionEvent.ACTION_UP:
                if (doneDown) { doneDown = false; invalidate(); if (x > doneL() - 24f && y < 96f) host.sheetDone(); return true; }
                break;
            case MotionEvent.ACTION_CANCEL:
                doneDown = false; invalidate();
                break;
        }
        return touchBody(e);
    }
}
