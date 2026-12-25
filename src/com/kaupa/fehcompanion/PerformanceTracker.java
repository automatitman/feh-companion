package com.kaupa.fehcompanion;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Automatic 0-60 mph performance timer that keeps the Top 5 all-time best runs in a clean
 * plain-text file (logs/top5_0to60.txt) for the Vehicle Specs Sheet and Health Report.
 */
public final class PerformanceTracker {
    public static final String FILE_NAME = "top5_0to60.txt";
    private static final int MAX_TOP = 5;

    public static final class RunEntry {
        public double seconds;
        public String date;
        public double peakKw;
        public double startSoc;
        public double peakDeltaV;
        public String vehicleTag;
    }

    private final File file;
    private final HudPrefs prefs;
    private final List<RunEntry> topRuns = new ArrayList<>();

    private static final int ST_WAIT_STOP = 0;
    private static final int ST_ARMED = 1;
    private static final int ST_RUNNING = 2;

    private int state = ST_WAIT_STOP;
    private long launchMs = 0L;
    private long prevMs = 0L;
    private float prevSpd = 0.0f;
    private float runPeakKw = 0.0f;
    private float runStartSoc = 50.0f;
    private float runPeakDv = 0.0f;
    private float lastRunSec = Float.NaN;

    public PerformanceTracker(Context ctx, HudPrefs prefs) {
        this.prefs = prefs;
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "logs");
        if (!dir.exists()) dir.mkdirs();
        this.file = new File(dir, FILE_NAME);
        loadFromDisk();
    }

    public File getFile() { return file; }

    public synchronized List<RunEntry> getTopRuns() {
        return new ArrayList<>(topRuns);
    }

    public synchronized float getLastRunSec() { return lastRunSec; }

    public synchronized String getStatusLabel() {
        if (state == ST_RUNNING) {
            double sec = Math.max(0.0, (System.currentTimeMillis() - launchMs) / 1000.0);
            return String.format(Locale.US, "TIMING %.1fs", sec);
        }
        if (state == ST_ARMED) return "ARMED (Launch from stop)";
        if (!Float.isNaN(lastRunSec)) return String.format(Locale.US, "Last %.2fs (Stop to re-arm)", lastRunSec);
        return "Stop to arm";
    }

    public synchronized boolean onSample(long nowMs, float speedMph, float packKw, float usableSoc, float deltaModV, boolean demoMode) {
        boolean recordedNewTop = false;
        if (state == ST_WAIT_STOP) {
            if (speedMph <= 1.2f) {
                state = ST_ARMED;
            }
        } else if (state == ST_ARMED) {
            if (speedMph >= 2.0f) {
                // Linearly interpolate exact 1.5 mph launch crossing
                long dt = Math.max(1L, nowMs - prevMs);
                float frac = (speedMph > prevSpd) ? Math.max(0f, Math.min(1f, (speedMph - 1.5f) / (speedMph - prevSpd))) : 0f;
                launchMs = nowMs - Math.round(dt * frac);
                runPeakKw = Math.max(0f, -packKw); // Discharge assist is negative packKw
                runStartSoc = usableSoc;
                runPeakDv = Float.isNaN(deltaModV) ? 0f : deltaModV;
                state = ST_RUNNING;
            }
        } else if (state == ST_RUNNING) {
            double elapsed = (nowMs - launchMs) / 1000.0;
            if (-packKw > runPeakKw) runPeakKw = -packKw;
            if (!Float.isNaN(deltaModV) && deltaModV > runPeakDv) runPeakDv = deltaModV;

            if (speedMph <= 1.0f || elapsed > 35.0) {
                // Aborted / slow city creep
                state = (speedMph <= 1.2f) ? ST_ARMED : ST_WAIT_STOP;
            } else if (speedMph >= 60.0f) {
                long dt = Math.max(1L, nowMs - prevMs);
                float frac = (speedMph > prevSpd) ? Math.max(0f, Math.min(1f, (60.0f - prevSpd) / (speedMph - prevSpd))) : 1f;
                long finishMs = prevMs + Math.round(dt * frac);
                double exactSec = (finishMs - launchMs) / 1000.0;
                if (exactSec >= 4.0 && exactSec <= 35.0) {
                    lastRunSec = (float) exactSec;
                    if (!demoMode) {
                        recordedNewTop = recordRun(exactSec, runPeakKw, runStartSoc, runPeakDv);
                    }
                }
                state = ST_WAIT_STOP;
            }
        }
        prevMs = nowMs;
        prevSpd = speedMph;
        return recordedNewTop;
    }

    public synchronized boolean recordRun(double seconds, double peakKw, double startSoc, double peakDv) {
        RunEntry e = new RunEntry();
        e.seconds = seconds;
        e.date = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        e.peakKw = peakKw;
        e.startSoc = startSoc;
        e.peakDeltaV = peakDv;
        e.vehicleTag = prefs.getVehicleName();

        topRuns.add(e);
        Collections.sort(topRuns, Comparator.comparingDouble(a -> a.seconds));
        boolean kept = topRuns.indexOf(e) < MAX_TOP;
        while (topRuns.size() > MAX_TOP) topRuns.remove(topRuns.size() - 1);
        saveToDisk();
        return kept;
    }

    public synchronized void clearTopRuns() {
        topRuns.clear();
        lastRunSec = Float.NaN;
        saveToDisk();
    }

    public synchronized String getPlainText() {
        StringBuilder sb = new StringBuilder();
        sb.append("# FEH Companion - Top 5 All-Time 0-60 mph Runs\n");
        sb.append("# Vehicle: ").append(prefs.getVehicleName())
          .append(" (").append(HudPrefs.GEN_2.equals(prefs.getGeneration()) ? "Gen 2" : "Gen 1")
          .append(" ").append(prefs.getDrivetrain()).append(")\n");
        sb.append("# Rank | 0-60 Time | Date & Time      | Peak EV Assist | Start SoC | Peak DeltaV\n");
        if (topRuns.isEmpty()) {
            sb.append("(No 0-60 mph runs logged yet — come to a stop to auto-arm)\n");
        } else {
            for (int i = 0; i < topRuns.size(); i++) {
                RunEntry r = topRuns.get(i);
                sb.append(String.format(Locale.US,
                        "%-6d | %6.2f s  | %-16s | %6.1f kW      | %5.0f%%    | %.2f V\n",
                        (i + 1), r.seconds, r.date, r.peakKw, r.startSoc, r.peakDeltaV));
            }
        }
        return sb.toString();
    }

    private void saveToDisk() {
        try (FileWriter fw = new FileWriter(file, false)) {
            fw.write(getPlainText());
        } catch (Exception ignored) {}
    }

    private void loadFromDisk() {
        topRuns.clear();
        if (!file.exists()) return;
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#") || t.startsWith("(")) continue;
                String[] parts = t.split("\\|");
                if (parts.length < 3) continue;
                RunEntry e = new RunEntry();
                e.seconds = Double.parseDouble(parts[1].replace("s", "").trim());
                e.date = parts[2].trim();
                e.peakKw = parts.length > 3 ? parseNum(parts[3]) : 0.0;
                e.startSoc = parts.length > 4 ? parseNum(parts[4]) : 50.0;
                e.peakDeltaV = parts.length > 5 ? parseNum(parts[5]) : 0.0;
                e.vehicleTag = prefs.getVehicleName();
                topRuns.add(e);
            }
            Collections.sort(topRuns, Comparator.comparingDouble(a -> a.seconds));
            while (topRuns.size() > MAX_TOP) topRuns.remove(topRuns.size() - 1);
        } catch (Exception ignored) {}
    }

    private static double parseNum(String s) {
        String clean = s.replaceAll("[^0-9.\\-]", "");
        if (clean.isEmpty()) return 0.0;
        try { return Double.parseDouble(clean); } catch (Exception e) { return 0.0; }
    }
}
