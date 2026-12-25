package com.kaupa.fehcompanion;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import java.util.Locale;

/**
 * Compact 25-bar NiMH HV Battery Stick voltage chart for Diagnostic Info.
 * Highlights healthy sticks (green/cyan), slight lag (amber), and weak sticks (red).
 */
public final class StickChartView extends View {
    private TelemetryState state;
    private int cBg = Color.parseColor("#110822");
    private int cText = Color.parseColor("#f5ecff");
    private int cMuted = Color.parseColor("#a68ec9");
    private int cGreen = Color.parseColor("#2ef9b8");
    private int cAmber = Color.parseColor("#ff9e64");
    private int cRed = Color.parseColor("#ff3b6b");
    private int cCyan = Color.parseColor("#05f2ff");

    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTxt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();

    public StickChartView(Context ctx) {
        super(ctx);
        pLine.setStyle(Paint.Style.STROKE);
        pLine.setStrokeWidth(2f);
        pLine.setPathEffect(new DashPathEffect(new float[]{8f, 6f}, 0f));
    }

    public void setThemeColors(int bg, int text, int muted, int green, int amber, int red, int cyan) {
        this.cBg = bg; this.cText = text; this.cMuted = muted;
        this.cGreen = green; this.cAmber = amber; this.cRed = red; this.cCyan = cyan;
        invalidate();
    }

    public void setState(TelemetryState st) {
        this.state = st;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float dp = getResources().getDisplayMetrics().density;

        pFill.setColor(cBg);
        canvas.drawRoundRect(new RectF(0, 0, w, h), 10 * dp, 10 * dp, pFill);

        if (state == null || !state.stickScanValid) {
            pTxt.setColor(cCyan);
            pTxt.setTextAlign(Paint.Align.CENTER);
            pTxt.setTextSize(12.5f * dp);
            String headline = (state != null && state.packVolts > 100f)
                    ? String.format(Locale.US, "Pack %.1f V  ·  Avg %.2f V/stick  ·  ΔV %s",
                            state.packVolts, state.packVolts / 25f,
                            Float.isNaN(state.deltaModV) ? "--" : String.format(Locale.US, "%.3f V", state.deltaModV))
                    : "25-Stick NiMH HV Pack Monitor";
            canvas.drawText(headline, w * 0.5f, h * 0.44f, pTxt);

            pTxt.setColor(cMuted);
            pTxt.setTextSize(10.5f * dp);
            String note = (state != null && state.stickScanNote != null)
                    ? state.stickScanNote : "Tap Scan 25 Sticks with ignition ON";
            if (note.length() > 62) note = note.substring(0, 61) + "…";
            canvas.drawText(note, w * 0.5f, h * 0.64f, pTxt);
            return;
        }

        float minV = 999f, maxV = -999f, sum = 0f;
        int cnt = 0, minIdx = 0;
        for (int i = 0; i < TelemetryState.STICK_COUNT; i++) {
            float v = state.stickVolts[i];
            if (Float.isNaN(v)) continue;
            if (v < minV) { minV = v; minIdx = i; }
            if (v > maxV) maxV = v;
            sum += v; cnt++;
        }
        if (cnt == 0) return;
        float mean = sum / cnt;
        float lo = Math.min(minV - 0.15f, mean - 0.35f);
        float hi = Math.max(maxV + 0.15f, mean + 0.25f);
        float span = Math.max(0.4f, hi - lo);

        float padL = 10 * dp, padR = 10 * dp, padT = 22 * dp, padB = 20 * dp;
        float chartW = w - padL - padR;
        float chartH = h - padT - padB;
        float step = chartW / TelemetryState.STICK_COUNT;
        float barW = Math.max(3 * dp, step * 0.68f);

        // Header summary line
        pTxt.setTextAlign(Paint.Align.LEFT);
        pTxt.setTextSize(10.5f * dp);
        pTxt.setColor(cText);
        String topTxt = String.format(Locale.US, "Mean %.2fV  ·  Weakest: S%02d (%.2fV)  ·  Spread %.2fV%s",
                mean, minIdx + 1, minV, (maxV - minV), state.stickScanSimulated ? "  [DEMO]" : "");
        canvas.drawText(topTxt, padL, 14 * dp, pTxt);

        // Dashed mean line
        float meanY = padT + chartH * (1f - (mean - lo) / span);
        pLine.setColor(cCyan);
        pLine.setAlpha(130);
        canvas.drawLine(padL, meanY, w - padR, meanY, pLine);

        // 25 vertical bars
        pTxt.setTextAlign(Paint.Align.CENTER);
        pTxt.setTextSize(8.5f * dp);
        for (int i = 0; i < TelemetryState.STICK_COUNT; i++) {
            float v = state.stickVolts[i];
            if (Float.isNaN(v)) continue;
            float frac = Math.max(0.05f, Math.min(1f, (v - lo) / span));
            float top = padT + chartH * (1f - frac);
            float cx = padL + i * step + step * 0.5f;
            float dev = mean - v;
            int col = (dev >= 0.22f) ? cRed : (dev >= 0.12f ? cAmber : cGreen);
            pFill.setColor(col);
            barRect.set(cx - barW * 0.5f, top, cx + barW * 0.5f, padT + chartH);
            canvas.drawRoundRect(barRect, 2.5f * dp, 2.5f * dp, pFill);

            if (i == 0 || i == 4 || i == 9 || i == 14 || i == 19 || i == 24 || i == minIdx) {
                pTxt.setColor(i == minIdx && dev >= 0.12f ? cRed : cMuted);
                canvas.drawText(String.valueOf(i + 1), cx, h - 5 * dp, pTxt);
            }
        }
    }
}
