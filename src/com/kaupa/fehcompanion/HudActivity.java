package com.kaupa.fehcompanion;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Dedicated Full-Screen Landscape Pure-Black OLED Windshield / Dash HUD.
 * Launched from Main Menu -> HUD (or automatically on car start when Auto-Launch HUD is ON).
 */
public final class HudActivity extends Activity implements CarHubService.UiListener, SensorEventListener {
    private static final long CONTROLS_HIDE_MS = 6000L;
    private static final long IDLE_BLACKOUT_MS = 14000L;

    private HudPrefs prefs;
    private FehHudView hudView;
    private LinearLayout controlContainer;
    private TextView netInfoText;
    private TextView brightnessBadge;

    private Button btnMirror, btnWindow, btnColor, btnBrt, btnMode, btnAutoSleep;
    private SensorManager sensorManager;
    private Sensor lightSensor;
    private float emaLux = -1f;

    private volatile TelemetryState lastState = new TelemetryState();
    private long lastUserTouchMs = 0L;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideControlsTask = () -> {
        if (controlContainer != null) controlContainer.setVisibility(View.GONE);
        applyScreenPowerPolicy();
    };
    private final Runnable hideBrightTask = () -> {
        if (brightnessBadge != null) brightnessBadge.setVisibility(View.GONE);
    };
    private final Runnable blackoutCheckTask = this::applyScreenPowerPolicy;

    private float touchDownY = 0f;
    private float touchStartBrightness = 1.0f;
    private boolean didVerticalDrag = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new HudPrefs(this);

        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorManager != null) lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        hudView = new FehHudView(this);
        hudView.setMirrorMode(prefs.getMirrorMode());
        hudView.setPrimaryColor(prefs.getHudColorInt());
        root.addView(hudView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        brightnessBadge = new TextView(this);
        brightnessBadge.setTextColor(Color.WHITE);
        brightnessBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        brightnessBadge.setPadding(24, 10, 24, 10);
        brightnessBadge.setBackground(pillBg(Color.argb(220, 20, 12, 34), Color.rgb(185, 103, 255)));
        brightnessBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        bLp.topMargin = 20;
        root.addView(brightnessBadge, bLp);

        controlContainer = buildControlDock();
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        cLp.bottomMargin = 14;
        root.addView(controlContainer, cLp);

        hudView.setOnTouchListener((v, ev) -> handleHudTouch(ev));
        setContentView(root);
        enterImmersiveMode();
        refreshControlLabels();

        lastUserTouchMs = System.currentTimeMillis();
        showControlsTemporarily();
    }

    @Override
    protected void onResume() {
        super.onResume();
        enterImmersiveMode();
        hudView.setMirrorMode(prefs.getMirrorMode());
        hudView.setPrimaryColor(prefs.getHudColorInt());
        refreshControlLabels();
        if (sensorManager != null && lightSensor != null) {
            sensorManager.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_UI);
        }
        CarHubService.addListener(this);
        applyScreenPowerPolicy();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sensorManager != null) sensorManager.unregisterListener(this);
        CarHubService.removeListener(this);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        uiHandler.removeCallbacksAndMessages(null);
        if (sensorManager != null) sensorManager.unregisterListener(this);
        CarHubService.removeListener(this);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) enterImmersiveMode();
    }

    @Override
    public void onTelemetry(TelemetryState state) {
        this.lastState = state;
        hudView.setTelemetry(state);
        uiHandler.post(this::applyScreenPowerPolicy);
    }

    @Override
    public void onConfigChanged() {
        uiHandler.post(() -> {
            hudView.setMirrorMode(prefs.getMirrorMode());
            hudView.setPrimaryColor(prefs.getHudColorInt());
            refreshControlLabels();
            applyScreenPowerPolicy();
        });
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_LIGHT || event.values == null || event.values.length == 0) return;
        float lux = Math.max(0f, event.values[0]);
        emaLux = (emaLux < 0f) ? lux : (emaLux * 0.78f + lux * 0.22f);
        if (prefs.isAutoBrightness()) applyScreenPowerPolicy();
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private float computeActiveBrightness() {
        if (!prefs.isAutoBrightness()) return prefs.getBrightness();
        if (emaLux < 0f || emaLux >= 1500f) {
            return isSystemAdaptiveBrightnessOn() ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : 1.0f;
        }
        if (emaLux >= 200f) return 0.88f + 0.12f * ((emaLux - 200f) / 1300f);
        if (emaLux >= 20f) return 0.58f + 0.30f * ((emaLux - 20f) / 180f);
        return 0.30f + 0.28f * Math.max(0f, Math.min(1f, emaLux / 20f));
    }

    private boolean isSystemAdaptiveBrightnessOn() {
        try {
            return Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
                    == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        } catch (Exception e) { return false; }
    }

    private void applyScreenPowerPolicy() {
        boolean carActive = lastState != null && (lastState.shouldScreenStayAwake()
                || (lastState.btLinkUp && lastState.statusText != null && !lastState.statusText.startsWith("Car Off")));
        boolean autoSleep = prefs.isAutoSleep();
        boolean recentTouch = (System.currentTimeMillis() - lastUserTouchMs) < IDLE_BLACKOUT_MS
                || (controlContainer != null && controlContainer.getVisibility() == View.VISIBLE);

        if (carActive || !autoSleep) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            hudView.setBlackout(false);
            applyBrightness(computeActiveBrightness());
            uiHandler.removeCallbacks(blackoutCheckTask);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (recentTouch) {
                hudView.setBlackout(false);
                applyBrightness(computeActiveBrightness());
                uiHandler.removeCallbacks(blackoutCheckTask);
                uiHandler.postDelayed(blackoutCheckTask, IDLE_BLACKOUT_MS);
            } else {
                hudView.setBlackout(true);
                applyBrightness(0.01f);
            }
        }
    }

    private void enterImmersiveMode() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN);
    }

    private boolean handleHudTouch(MotionEvent ev) {
        lastUserTouchMs = System.currentTimeMillis();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchDownY = ev.getY();
                touchStartBrightness = prefs.getBrightness();
                didVerticalDrag = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                float dy = touchDownY - ev.getY();
                if (Math.abs(dy) > 28f) {
                    didVerticalDrag = true;
                    float h = Math.max(200f, hudView.getHeight());
                    prefs.setAutoBrightness(false);
                    prefs.setBrightness(touchStartBrightness + (dy / (h * 0.75f)));
                    hudView.setBlackout(false);
                    applyBrightness(prefs.getBrightness());
                    refreshControlLabels();
                    showBadge("BRIGHTNESS  " + Math.round(prefs.getBrightness() * 100f) + "%");
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!didVerticalDrag) {
                    if (lastState == null || !lastState.connected) {
                        CarHubService.sendAction(this, CarHubService.ACTION_NUDGE);
                    }
                    if (controlContainer.getVisibility() == View.VISIBLE) {
                        controlContainer.setVisibility(View.GONE);
                        uiHandler.removeCallbacks(hideControlsTask);
                    } else {
                        showControlsTemporarily();
                    }
                    applyScreenPowerPolicy();
                }
                return true;
            default:
                return false;
        }
    }

    private void applyBrightness(float level) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = level < 0f
                ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                : Math.max(0.01f, Math.min(1.0f, level));
        getWindow().setAttributes(lp);
    }

    private void showBadge(String text) {
        brightnessBadge.setText(text);
        brightnessBadge.setVisibility(View.VISIBLE);
        uiHandler.removeCallbacks(hideBrightTask);
        uiHandler.postDelayed(hideBrightTask, 1600L);
    }

    private void showControlsTemporarily() {
        lastUserTouchMs = System.currentTimeMillis();
        if (netInfoText != null) {
            String ip = CarNetBridge.getLanIp();
            String url = "no-wifi".equals(ip) ? "http://127.0.0.1:8088" : ("http://" + ip + ":8088");
            netInfoText.setText("Tap screen to hide  |  Swipe up/down for brightness  |  Web UI: " + url);
        }
        controlContainer.setVisibility(View.VISIBLE);
        applyScreenPowerPolicy();
        uiHandler.removeCallbacks(hideControlsTask);
        uiHandler.postDelayed(hideControlsTask, CONTROLS_HIDE_MS);
    }

    private LinearLayout buildControlDock() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.CENTER_HORIZONTAL);
        outer.setPadding(12, 9, 12, 9);
        outer.setBackground(pillBg(Color.argb(236, 16, 10, 28), Color.argb(190, 185, 103, 255)));

        netInfoText = new TextView(this);
        netInfoText.setTextColor(Color.rgb(212, 196, 245));
        netInfoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        netInfoText.setGravity(Gravity.CENTER);
        netInfoText.setPadding(4, 0, 4, 7);
        outer.addView(netInfoText);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        Button btnMenu = makeBtn("MENU", v -> finish());
        btnMenu.setBackground(pillBg(Color.rgb(74, 34, 124), Color.rgb(185, 103, 255)));

        Button btnDash = makeBtn("WEB UI", v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:" + HudPrefs.HTTP_PORT + "/"))); }
            catch (Exception ignored) {}
        });
        btnDash.setBackground(pillBg(Color.rgb(24, 76, 112), Color.rgb(5, 242, 255)));

        btnMirror = makeBtn("NORM", v -> {
            int next = (prefs.getMirrorMode() + 1) % 3;
            prefs.setMirrorMode(next);
            hudView.setMirrorMode(next);
            refreshControlLabels();
            showControlsTemporarily();
        });

        btnWindow = makeBtn("5m", v -> {
            int cur = prefs.getRollingMinutes();
            prefs.setRollingMinutes(cur == 5 ? 15 : (cur == 15 ? 30 : 5));
            refreshControlLabels();
            showControlsTemporarily();
        });

        btnColor = makeBtn("CLR", v -> {
            prefs.cycleHudColorPreset();
            hudView.setPrimaryColor(prefs.getHudColorInt());
            refreshControlLabels();
            showBadge("HUD COLOR  " + prefs.getHudColorHex().toUpperCase(Locale.US));
            showControlsTemporarily();
        });

        btnBrt = makeBtn("AUTO", v -> {
            boolean nextAuto = !prefs.isAutoBrightness();
            prefs.setAutoBrightness(nextAuto);
            if (!nextAuto) prefs.setBrightness(1.0f);
            refreshControlLabels();
            applyScreenPowerPolicy();
            showBadge(nextAuto ? "BRIGHTNESS: AUTO" : "BRIGHTNESS: 100%");
            showControlsTemporarily();
        });

        btnAutoSleep = makeBtn("SLP", v -> {
            prefs.setAutoSleep(!prefs.isAutoSleep());
            refreshControlLabels();
            showControlsTemporarily();
        });

        btnMode = makeBtn("LIVE", v -> {
            String next = HudPrefs.MODE_DEMO.equals(prefs.getMode()) ? HudPrefs.MODE_BT : HudPrefs.MODE_DEMO;
            prefs.setMode(next);
            refreshControlLabels();
            showControlsTemporarily();
            CarHubService.sendAction(this, CarHubService.ACTION_RESTART_OBD);
        });

        bar.addView(btnMenu);
        bar.addView(btnDash);
        bar.addView(btnMirror);
        bar.addView(btnWindow);
        bar.addView(btnColor);
        bar.addView(btnBrt);
        bar.addView(btnAutoSleep);
        bar.addView(btnMode);
        outer.addView(bar);
        return outer;
    }

    private Button makeBtn(String text, View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(true);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        b.setPadding(11, 7, 11, 7);
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setMinWidth(0);  b.setMinimumWidth(0);
        b.setBackground(pillBg(Color.rgb(32, 22, 52), Color.argb(150, 175, 130, 235)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(3, 0, 3, 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(onClick);
        return b;
    }

    private void refreshControlLabels() {
        int m = prefs.getMirrorMode();
        btnMirror.setText(m == HudPrefs.MIRROR_HUD ? "HUD ↕" : (m == HudPrefs.MIRROR_HORIZ ? "FLIP ↔" : "NORM"));
        btnWindow.setText(prefs.getRollingMinutes() + "m");
        int hudCol = prefs.getHudColorInt();
        btnColor.setBackground(pillBg(Color.argb(90, Color.red(hudCol), Color.green(hudCol), Color.blue(hudCol)), hudCol));
        btnBrt.setText(prefs.isAutoBrightness() ? "AUTO" : (Math.round(prefs.getBrightness() * 100f) + "%"));
        btnAutoSleep.setText(prefs.isAutoSleep() ? "SLP" : "STAY");

        String mode = prefs.getMode();
        if (HudPrefs.MODE_DEMO.equals(mode)) {
            btnMode.setText("DEMO");
            btnMode.setBackground(pillBg(Color.rgb(92, 24, 128), Color.rgb(255, 64, 200)));
        } else if (HudPrefs.MODE_TCP.equals(mode)) {
            btnMode.setText("WIFI");
            btnMode.setBackground(pillBg(Color.rgb(18, 76, 102), Color.rgb(5, 242, 255)));
        } else {
            btnMode.setText("LIVE");
            btnMode.setBackground(pillBg(Color.rgb(18, 86, 52), Color.rgb(46, 255, 136)));
        }
    }

    private static GradientDrawable pillBg(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(13f);
        d.setStroke(2, stroke);
        return d;
    }
}
