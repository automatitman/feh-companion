package com.kaupa.fehcompanion;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Always-on background FEH Companion Service:
 *  - Universal Bluetooth + Wi-Fi OBD2 poller (Gen 1 2005-2007 & Gen 2 2008-2012)
 *  - On-device self-hosted Web Dashboard (:8088) + Multi-module DTC Scanner + :35000 FORScan Bridge/Sniffer
 *  - Optionally auto-wakes HudActivity on car ignition (configurable in Options)
 */
public final class CarHubService extends Service {
    public interface UiListener {
        void onTelemetry(TelemetryState state);
        default void onConfigChanged() {}
    }

    public static final String ACTION_START = "com.kaupa.fehcompanion.START";
    public static final String ACTION_RESTART_OBD = "com.kaupa.fehcompanion.RESTART_OBD";
    public static final String ACTION_RESET_TRIP = "com.kaupa.fehcompanion.RESET_TRIP";
    public static final String ACTION_NUDGE = "com.kaupa.fehcompanion.NUDGE";
    public static final String ACTION_APPLY_BRIDGE = "com.kaupa.fehcompanion.APPLY_BRIDGE";

    private static final String CHANNEL_ID = "feh_companion_hub";
    private static final int NOTIF_ID = 2012;

    private static volatile CarHubService instance;
    private static final CopyOnWriteArrayList<UiListener> uiListeners = new CopyOnWriteArrayList<>();

    private HudPrefs prefs;
    private TripLogger logger;
    private PerformanceTracker perfTracker;
    private HealthMonitor healthMonitor;
    private ObdEngine obd;
    private CarNetBridge netBridge;
    private BroadcastReceiver powerReceiver;
    private PowerManager.WakeLock carAwakeWakeLock;

    public static CarHubService getInstance() { return instance; }
    public ObdEngine getObdEngine() { return obd; }
    public TripLogger getTripLogger() { return logger; }
    public PerformanceTracker getPerfTracker() { return perfTracker; }
    public HealthMonitor getHealthMonitor() { return healthMonitor; }
    public boolean isNetServerRunning() { return netBridge != null && netBridge.isRunning(); }

    public static void addListener(UiListener l) {
        uiListeners.addIfAbsent(l);
        CarHubService svc = instance;
        if (svc != null && svc.obd != null) l.onTelemetry(svc.obd.getLatestState());
    }

    public static void removeListener(UiListener l) { uiListeners.remove(l); }

    public static void notifyConfigChanged() {
        for (UiListener l : uiListeners) l.onConfigChanged();
    }

    public static void sendAction(Context ctx, String action) {
        Intent i = new Intent(ctx, CarHubService.class);
        i.setAction(action);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = new HudPrefs(this);
        logger = new TripLogger(this);
        perfTracker = new PerformanceTracker(this, prefs);
        healthMonitor = new HealthMonitor(this, prefs);

        createNotifChannel();
        startForeground(NOTIF_ID, buildNotification("Standby — Web UI live on :" + HudPrefs.HTTP_PORT));

        obd = new ObdEngine(prefs, logger, perfTracker, healthMonitor, new ObdEngine.Listener() {
            @Override
            public void onUpdate(TelemetryState state) {
                for (UiListener l : uiListeners) l.onTelemetry(state);
            }

            @Override
            public void onCarAwakeChanged(boolean awake) {
                updateNotification(awake
                        ? "LIVE — FEH Telemetry & Trip Logger Active"
                        : "Standby — Web UI http://" + CarNetBridge.getLanIp() + ":" + HudPrefs.HTTP_PORT);
                if (awake) {
                    if (prefs.isAutoLaunchHud()) {
                        acquireCarScreenWakeLock();
                        launchHudActivity();
                    }
                } else {
                    releaseCarScreenWakeLock();
                }
            }
        });
        obd.start();

        netBridge = new CarNetBridge(this, obd, logger, perfTracker, healthMonitor, prefs, CarHubService::notifyConfigChanged);
        if (prefs.isBridgeEnabled()) netBridge.start();

        powerReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (obd != null) obd.nudgeConnectNow();
            }
        };
        registerReceiver(powerReceiver, new IntentFilter(Intent.ACTION_POWER_CONNECTED));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_RESTART_OBD.equals(act)) { if (obd != null) obd.start(); }
        else if (ACTION_RESET_TRIP.equals(act)) { if (obd != null) obd.resetTrip(); }
        else if (ACTION_NUDGE.equals(act)) { if (obd != null) obd.nudgeConnectNow(); }
        else if (ACTION_APPLY_BRIDGE.equals(act) && netBridge != null) {
            if (prefs.isBridgeEnabled()) netBridge.start();
            else netBridge.stop();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        instance = null;
        releaseCarScreenWakeLock();
        if (powerReceiver != null) { try { unregisterReceiver(powerReceiver); } catch (Exception ignored) {} }
        if (netBridge != null) netBridge.stop();
        if (obd != null) obd.stop();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @SuppressWarnings("deprecation")
    private synchronized void acquireCarScreenWakeLock() {
        try {
            if (carAwakeWakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    carAwakeWakeLock = pm.newWakeLock(
                            PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                            "FEHCompanion:CarAwakeHUD");
                    carAwakeWakeLock.setReferenceCounted(false);
                }
            }
            if (carAwakeWakeLock != null && !carAwakeWakeLock.isHeld()) carAwakeWakeLock.acquire();
        } catch (Exception ignored) {}
    }

    private synchronized void releaseCarScreenWakeLock() {
        try {
            if (carAwakeWakeLock != null && carAwakeWakeLock.isHeld()) carAwakeWakeLock.release();
        } catch (Exception ignored) {}
    }

    private void launchHudActivity() {
        try {
            Intent i = new Intent(this, HudActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(i);
        } catch (Exception ignored) {}
    }

    private void createNotifChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "FEH Companion Telemetry & Web UI", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return b.setContentTitle("FEH Companion")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification(text));
    }
}
