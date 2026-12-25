package com.kaupa.fehcompanion;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.Locale;

/**
 * Pure-black OLED Windshield / Dash HUD view for 1st & 2nd Gen Ford Escape Hybrid (2005-2012).
 * Supports arbitrary custom RGB HUD colors chosen from the HUD or Web Dashboard!
 */
public final class FehHudView extends View {
    private static final float GRAPH_MAX_MPG = 50.0f;

    private TelemetryState state = new TelemetryState();
    private int mirrorMode = HudPrefs.MIRROR_NONE;
    private int primaryColor = Color.rgb(52, 255, 118);
    private boolean blackout = false;

    private final Paint pBigNum = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pMedNum = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLabel = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pSmall = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pDash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public FehHudView(Context ctx) {
        super(ctx);
        setBackgroundColor(Color.BLACK);

        Typeface boldMono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
        Typeface boldSans = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);

        pBigNum.setTypeface(boldMono);
        pBigNum.setTextAlign(Paint.Align.CENTER);
        pMedNum.setTypeface(boldMono);
        pMedNum.setTextAlign(Paint.Align.LEFT);
        pLabel.setTypeface(boldSans);
        pLabel.setTextAlign(Paint.Align.LEFT);
        pLabel.setLetterSpacing(0.08f);
        pSmall.setTypeface(boldMono);
        pSmall.setTextAlign(Paint.Align.LEFT);

        pFill.setStyle(Paint.Style.FILL);
        pStroke.setStyle(Paint.Style.STROKE);
        pDash.setStyle(Paint.Style.STROKE);
        pDash.setPathEffect(new DashPathEffect(new float[]{10f, 8f}, 0f));
    }

    public void setTelemetry(TelemetryState s) {
        this.state = s != null ? s : new TelemetryState();
        postInvalidate();
    }

    public void setMirrorMode(int mode) { this.mirrorMode = mode; invalidate(); }
    public void setPrimaryColor(int color) { this.primaryColor = color; invalidate(); }

    public void setBlackout(boolean black) {
        if (this.blackout != black) { this.blackout = black; invalidate(); }
    }

    private int dimColor() {
        return Color.argb(155, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor));
    }

    private int faintColor() {
        return Color.argb(65, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.BLACK);
        if (blackout) return;

        final float w = getWidth();
        final float h = getHeight();
        if (w <= 10 || h <= 10) return;

        canvas.save();
        if (mirrorMode == HudPrefs.MIRROR_HUD) {
            canvas.scale(1.0f, -1.0f, w * 0.5f, h * 0.5f);
        } else if (mirrorMode == HudPrefs.MIRROR_HORIZ) {
            canvas.scale(-1.0f, 1.0f, w * 0.5f, h * 0.5f);
        }

        final float padX = w * 0.032f;
        final float padY = h * 0.075f;
        final float innerW = w - padX * 2f;
        final float innerH = h - padY * 2f;

        final float col1X = padX;
        final float col1W = innerW * 0.27f;
        final float gap = innerW * 0.025f;
        final float col2X = col1X + col1W + gap;
        final float col2W = innerW * 0.41f;
        final float col3X = col2X + col2W + gap;
        final float col3W = innerW - col1W - col2W - (gap * 2f);

        pStroke.setColor(faintColor());
        pStroke.setStrokeWidth(Math.max(1.5f, h * 0.004f));
        float div1 = col1X + col1W + gap * 0.5f;
        float div2 = col2X + col2W + gap * 0.5f;
        canvas.drawLine(div1, padY + innerH * 0.06f, div1, padY + innerH * 0.94f, pStroke);
        canvas.drawLine(div2, padY + innerH * 0.06f, div2, padY + innerH * 0.94f, pStroke);

        drawSpeedColumn(canvas, col1X, padY, col1W, innerH);
        drawMpgColumn(canvas, col2X, padY, col2W, innerH);
        drawBatteryColumn(canvas, col3X, padY, col3W, innerH);
        drawStatusCorner(canvas, padX, h * 0.048f, h);

        canvas.restore();
    }

    private void drawStatusCorner(Canvas canvas, float x, float y, float h) {
        int dotCol;
        if (state.dtcScanActive || state.bridgeClientActive) dotCol = Color.rgb(0, 220, 255);
        else if (state.demoMode) dotCol = Color.rgb(185, 103, 255);
        else if (state.connected && state.ecuAwake) dotCol = Color.rgb(52, 255, 118);
        else dotCol = Color.rgb(255, 178, 24);

        float r = Math.max(4f, h * 0.011f);
        pFill.setColor(dotCol);
        canvas.drawCircle(x + r, y - r * 0.6f, r, pFill);

        pSmall.setTextSize(h * 0.032f);
        pSmall.setTextAlign(Paint.Align.LEFT);
        pSmall.setColor(state.connected ? dimColor() : dotCol);
        String mirrorTag = mirrorMode == HudPrefs.MIRROR_HUD ? "HUD"
                : (mirrorMode == HudPrefs.MIRROR_HORIZ ? "FLIP" : "NORM");
        StringBuilder sb = new StringBuilder("FEH · ").append(state.statusText).append(" · ").append(mirrorTag);
        if (state.loggingActive) sb.append(" · REC");
        canvas.drawText(sb.toString(), x + r * 3.0f, y, pSmall);
    }

    private void drawSpeedColumn(Canvas canvas, float x, float y, float w, float h) {
        final float cx = x + w * 0.5f;
        int mphInt = Math.max(0, Math.round(state.speedMph));
        float digitSize = Math.min(h * 0.47f, w * 0.66f);
        pBigNum.setTextSize(digitSize);
        pBigNum.setColor(primaryColor);
        float baselineY = y + h * 0.56f;
        canvas.drawText(String.valueOf(mphInt), cx, baselineY, pBigNum);

        pLabel.setTextAlign(Paint.Align.CENTER);
        pLabel.setTextSize(h * 0.068f);
        pLabel.setColor(dimColor());
        canvas.drawText("MPH", cx, baselineY + h * 0.11f, pLabel);

        String modeLabel;
        int pillColor;
        if (state.dtcScanActive) { modeLabel = "DTC SCAN"; pillColor = Color.rgb(0, 238, 255); }
        else if (state.bridgeClientActive) { modeLabel = "BRIDGE"; pillColor = Color.rgb(0, 238, 255); }
        else if (!state.connected) { modeLabel = "STANDBY"; pillColor = Color.rgb(255, 178, 24); }
        else if (state.packAmps > 4.0f && state.isEvMode()) { modeLabel = "REGEN"; pillColor = Color.rgb(0, 238, 255); }
        else if (state.isEvMode()) { modeLabel = "EV MODE"; pillColor = Color.rgb(46, 255, 130); }
        else if (state.packAmps > 3.0f) { modeLabel = "CHG+GAS"; pillColor = Color.rgb(0, 220, 255); }
        else { modeLabel = "HYBRID"; pillColor = Color.rgb(255, 185, 36); }

        float pillW = w * 0.78f;
        float pillH = h * 0.145f;
        float pillTop = y + h * 0.77f;
        rect.set(cx - pillW * 0.5f, pillTop, cx + pillW * 0.5f, pillTop + pillH);
        pStroke.setColor(pillColor);
        pStroke.setStrokeWidth(Math.max(2.5f, h * 0.007f));
        canvas.drawRoundRect(rect, pillH * 0.35f, pillH * 0.35f, pStroke);

        pLabel.setTextAlign(Paint.Align.CENTER);
        pLabel.setTextSize(h * 0.060f);
        pLabel.setColor(pillColor);
        canvas.drawText(modeLabel, cx, pillTop + pillH * 0.69f, pLabel);
    }

    private void drawMpgColumn(Canvas canvas, float x, float y, float w, float h) {
        pLabel.setTextAlign(Paint.Align.LEFT);
        pLabel.setTextSize(h * 0.052f);
        pLabel.setColor(dimColor());
        canvas.drawText(state.rollingMinutes + "M ROLLING MPG", x, y + h * 0.06f, pLabel);

        String rollStr;
        int rollColor = primaryColor;
        if (Float.isInfinite(state.rollingMpg)) { rollStr = "EV ∞"; rollColor = Color.rgb(0, 240, 255); }
        else if (Float.isNaN(state.rollingMpg)) { rollStr = "--.-"; rollColor = dimColor(); }
        else {
            rollStr = String.format(Locale.US, "%.1f", state.rollingMpg);
            if (state.rollingMpg >= 28.0f) rollColor = Color.rgb(46, 255, 130);
            else if (state.rollingMpg < 18.0f) rollColor = Color.rgb(255, 178, 24);
        }

        pMedNum.setTextAlign(Paint.Align.LEFT);
        pMedNum.setTextSize(Math.min(h * 0.24f, w * 0.25f));
        pMedNum.setColor(rollColor);
        canvas.drawText(rollStr, x, y + h * 0.30f, pMedNum);

        float rightX = x + w;
        pSmall.setTextAlign(Paint.Align.RIGHT);
        pSmall.setTextSize(h * 0.048f);

        String instStr = Float.isInfinite(state.instMpg) ? "INST  EV ∞"
                : (Float.isNaN(state.instMpg) ? "INST  --.-" : String.format(Locale.US, "INST  %.1f", state.instMpg));
        pSmall.setColor(Float.isInfinite(state.instMpg) ? Color.rgb(0, 240, 255) : primaryColor);
        canvas.drawText(instStr, rightX, y + h * 0.14f, pSmall);

        String tripStr = Float.isNaN(state.tripMpg) ? "TRIP  --.-"
                : (Float.isInfinite(state.tripMpg) ? "TRIP  EV ∞" : String.format(Locale.US, "TRIP  %.1f", state.tripMpg));
        pSmall.setColor(dimColor());
        canvas.drawText(tripStr, rightX, y + h * 0.22f, pSmall);
        canvas.drawText(String.format(Locale.US, "%.1f MI", state.tripMiles), rightX, y + h * 0.30f, pSmall);

        float gx = x, gy = y + h * 0.38f, gw = w, gh = h * 0.53f;
        pStroke.setColor(faintColor());
        pStroke.setStrokeWidth(Math.max(1.5f, h * 0.004f));
        rect.set(gx, gy, gx + gw, gy + gh);
        canvas.drawRoundRect(rect, 10f, 10f, pStroke);

        float y25 = gy + gh * (1.0f - (25.0f / GRAPH_MAX_MPG));
        pDash.setColor(Color.argb(115, 52, 255, 118));
        pDash.setStrokeWidth(Math.max(1.5f, h * 0.004f));
        canvas.drawLine(gx + 6f, y25, gx + gw - 6f, y25, pDash);

        pSmall.setTextAlign(Paint.Align.RIGHT);
        pSmall.setTextSize(h * 0.032f);
        pSmall.setColor(Color.argb(145, 52, 255, 118));
        canvas.drawText("25", gx + gw - 8f, y25 - 5f, pSmall);

        int n = TelemetryState.GRAPH_BARS;
        float padG = 8f;
        float slotW = (gw - padG * 2f) / n;
        float barW = slotW * 0.72f;
        for (int i = 0; i < n; i++) {
            float v = state.mpgGraph[i];
            float bx = gx + padG + i * slotW + (slotW - barW) * 0.5f;
            if (Float.isNaN(v)) {
                pFill.setColor(Color.argb(40, 255, 255, 255));
                canvas.drawRect(bx, gy + gh - 6f, bx + barW, gy + gh - 3f, pFill);
            } else {
                float norm = Math.max(0.04f, Math.min(1.0f, v / GRAPH_MAX_MPG));
                float bh = (gh - 12f) * norm;
                float top = gy + gh - 5f - bh;
                if (v >= 49.0f) pFill.setColor(Color.rgb(0, 238, 255));
                else if (v >= 28.0f) pFill.setColor(Color.rgb(46, 255, 130));
                else if (v >= 20.0f) pFill.setColor(primaryColor);
                else pFill.setColor(Color.rgb(255, 178, 24));
                rect.set(bx, top, bx + barW, gy + gh - 5f);
                canvas.drawRoundRect(rect, 4f, 4f, pFill);
            }
        }

        pSmall.setTextAlign(Paint.Align.LEFT);
        pSmall.setTextSize(h * 0.034f);
        pSmall.setColor(dimColor());
        canvas.drawText("-" + state.rollingMinutes + "m", gx + 4f, y + h * 0.98f, pSmall);
        pSmall.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("NOW", gx + gw - 4f, y + h * 0.98f, pSmall);
    }

    private void drawBatteryColumn(Canvas canvas, float x, float y, float w, float h) {
        pLabel.setTextAlign(Paint.Align.LEFT);
        pLabel.setTextSize(h * 0.052f);
        pLabel.setColor(dimColor());
        canvas.drawText("HV BATTERY", x, y + h * 0.06f, pLabel);

        int socInt = Math.max(0, Math.min(100, Math.round(state.usableSoc)));
        int socCol = socInt <= 25 ? Color.rgb(255, 68, 68)
                : (socInt <= 50 ? Color.rgb(255, 184, 32) : Color.rgb(46, 255, 130));
        pMedNum.setTextAlign(Paint.Align.LEFT);
        pMedNum.setTextSize(Math.min(h * 0.23f, w * 0.34f));
        pMedNum.setColor(socCol);
        canvas.drawText(socInt + "%", x, y + h * 0.29f, pMedNum);

        pSmall.setTextAlign(Paint.Align.RIGHT);
        pSmall.setTextSize(h * 0.044f);
        pSmall.setColor(dimColor());
        canvas.drawText(String.format(Locale.US, "RAW %.0f%%", state.rawSoc), x + w, y + h * 0.19f, pSmall);
        canvas.drawText(String.format(Locale.US, "%.0fV", state.packVolts), x + w, y + h * 0.28f, pSmall);

        // Usable EV SoC bar
        float barTop = y + h * 0.35f;
        float barH = h * 0.12f;
        pStroke.setColor(faintColor());
        pStroke.setStrokeWidth(Math.max(2f, h * 0.005f));
        rect.set(x, barTop, x + w, barTop + barH);
        canvas.drawRoundRect(rect, 8f, 8f, pStroke);

        float fillW = (w - 8f) * (socInt / 100.0f);
        if (fillW > 2f) {
            pFill.setColor(socCol);
            rect.set(x + 4f, barTop + 4f, x + 4f + fillW, barTop + barH - 4f);
            canvas.drawRoundRect(rect, 5f, 5f, pFill);
        }

        // Bipolar kW power bar (-35 kW assist <-> +25 kW regen)
        float pwrLabelY = y + h * 0.56f;
        pLabel.setTextAlign(Paint.Align.LEFT);
        pLabel.setTextSize(h * 0.044f);
        pLabel.setColor(dimColor());
        canvas.drawText(state.packKw >= 0.3f ? "REGEN" : (state.packKw <= -0.3f ? "ASSIST" : "IDLE"), x, pwrLabelY, pLabel);

        pSmall.setTextAlign(Paint.Align.RIGHT);
        pSmall.setTextSize(h * 0.062f);
        int kwCol = state.packKw >= 0.5f ? Color.rgb(0, 238, 255)
                : (state.packKw <= -0.5f ? Color.rgb(255, 180, 32) : dimColor());
        pSmall.setColor(kwCol);
        canvas.drawText(String.format(Locale.US, "%+.1f kW", state.packKw), x + w, pwrLabelY + 2f, pSmall);

        float kwBarY = pwrLabelY + h * 0.032f;
        float kwBarH = Math.max(8f, h * 0.032f);
        pFill.setColor(Color.argb(46, 255, 255, 255));
        rect.set(x, kwBarY, x + w, kwBarY + kwBarH);
        canvas.drawRoundRect(rect, kwBarH * 0.5f, kwBarH * 0.5f, pFill);

        float midX = x + w * 0.5f;
        float normKw = Math.max(-1f, Math.min(1f, state.packKw / 30.0f));
        pFill.setColor(kwCol);
        if (normKw >= 0f) rect.set(midX, kwBarY, midX + (w * 0.5f) * normKw, kwBarY + kwBarH);
        else rect.set(midX + (w * 0.5f) * normKw, kwBarY, midX, kwBarY + kwBarH);
        canvas.drawRoundRect(rect, kwBarH * 0.5f, kwBarH * 0.5f, pFill);

        // Bottom HV Health + Vitals (2x2: Pack °F, ΔV, ECT °F, 12V)
        float row1Y = y + h * 0.80f;
        float row2Y = y + h * 0.96f;
        float c2X = x + w * 0.52f;

        String tStr = Float.isNaN(state.battTempF) ? "--°F" : String.format(Locale.US, "%.0f°F", state.battTempF);
        int tCol = (!Float.isNaN(state.battTempF) && state.battTempF >= 98f) ? Color.rgb(255, 70, 70) : primaryColor;
        drawStat(canvas, x, row1Y, h, "PACK", tStr, tCol);

        String dvStr = Float.isNaN(state.deltaModV) ? "--V" : String.format(Locale.US, "%.2fV", state.deltaModV);
        int dvCol = (!Float.isNaN(state.deltaModV) && state.deltaModV >= 0.45f)
                ? Color.rgb(255, 178, 24) : Color.rgb(46, 255, 130);
        drawStat(canvas, c2X, row1Y, h, "ΔMOD", dvStr, dvCol);

        String ectStr = Float.isNaN(state.ectF) ? "--°F" : String.format(Locale.US, "%.0f°F", state.ectF);
        drawStat(canvas, x, row2Y, h, "ECT", ectStr, dimColor());

        String v12Str = Float.isNaN(state.batt12V) ? "--V" : String.format(Locale.US, "%.1fV", state.batt12V);
        drawStat(canvas, c2X, row2Y, h, "12V", v12Str, dimColor());
    }

    private void drawStat(Canvas canvas, float x, float baseY, float h, String k, String v, int col) {
        pLabel.setTextAlign(Paint.Align.LEFT);
        pLabel.setTextSize(h * 0.034f);
        pLabel.setColor(dimColor());
        canvas.drawText(k, x, baseY - h * 0.064f, pLabel);

        pSmall.setTextAlign(Paint.Align.LEFT);
        pSmall.setTextSize(h * 0.058f);
        pSmall.setColor(col);
        canvas.drawText(v, x, baseY, pSmall);
    }
}
