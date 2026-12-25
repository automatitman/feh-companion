package com.kaupa.fehcompanion;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * FEH-Specific Diagnostics & Watchdog Engine:
 *  - MECS Pump & eCVT Cooling Health (7E1 224983 MECS_T, 224970 MG2, 224972 MG1)
 *  - Rear HV Battery Blend Door & Cooling Health Log (logs/hv_blend_door_health.log)
 *  - 12V Battery Health Status (Dashboard + optional push notification to separate device; NEVER on HUD)
 *  - 1-Tap Plain-Text FEH Health & Specs Report (logs/feh_health_report.txt)
 */
public final class HealthMonitor {
    public static final String BLEND_LOG_FILE = "hv_blend_door_health.log";
    public static final String HEALTH_REPORT_FILE = "feh_health_report.txt";

    private static final long PUSH_COOLDOWN_MS = 6L * 3600_000L; // Max 1 low-12V push per 6 hours
    private static final long BLEND_LOG_COOLDOWN_MS = 120_000L;  // Log blend door events at most every 2 min

    private final HudPrefs prefs;
    private final File blendLogFile;
    private final File reportFile;

    private float peakMecsF = Float.NaN;
    private float min12V = Float.NaN;
    private float peakPackSpreadF = 0.0f;
    private float peakPackTempF = Float.NaN;
    private long low12vSinceMs = 0L;
    private long lastBlendLogMs = 0L;

    public HealthMonitor(Context ctx, HudPrefs prefs) {
        this.prefs = prefs;
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "logs");
        if (!dir.exists()) dir.mkdirs();
        this.blendLogFile = new File(dir, BLEND_LOG_FILE);
        this.reportFile = new File(dir, HEALTH_REPORT_FILE);
    }

    public File getBlendLogFile() { return blendLogFile; }
    public File getReportFile() { return reportFile; }

    public synchronized void evaluate(TelemetryState st, long nowMs) {
        // 1. MECS Pump Monitor (Ford spec: <= 150F normal; >= 155F check MECS pump!)
        if (!Float.isNaN(st.mecsTempF)) {
            if (Float.isNaN(peakMecsF) || st.mecsTempF > peakMecsF) peakMecsF = st.mecsTempF;
            st.peakMecsTempF = peakMecsF;
            if (st.mecsTempF >= 155.0f) {
                st.mecsStatus = "CHECK MECS PUMP";
            } else if (st.mecsTempF >= 138.0f) {
                st.mecsStatus = "WARM";
            } else {
                st.mecsStatus = "HEALTHY";
            }
        } else {
            st.peakMecsTempF = peakMecsF;
            st.mecsStatus = st.ecuAwake ? "READING..." : "STANDBY";
        }

        // 2. HV Battery Blend Door & Cooling Health (from 224911 Max/Min/Avg temps)
        if (!Float.isNaN(st.battTempMaxF) && !Float.isNaN(st.battTempMinF)) {
            float spread = Math.max(0.0f, st.battTempMaxF - st.battTempMinF);
            st.battTempSpreadF = spread;
            if (spread > peakPackSpreadF) peakPackSpreadF = spread;
            if (Float.isNaN(peakPackTempF) || st.battTempMaxF > peakPackTempF) peakPackTempF = st.battTempMaxF;

            if (spread >= 14.0f || st.battTempMaxF >= 112.0f) {
                st.blendDoorStatus = "CHECK BLEND DOOR / FANS";
                maybeAppendBlendLog(nowMs, "ALERT", st);
            } else if (spread >= 9.0f || st.battTempMaxF >= 100.0f) {
                st.blendDoorStatus = "WARM / WATCH";
                maybeAppendBlendLog(nowMs, "WATCH", st);
            } else {
                st.blendDoorStatus = "HEALTHY";
            }
        } else if (!Float.isNaN(st.battTempF)) {
            if (Float.isNaN(peakPackTempF) || st.battTempF > peakPackTempF) peakPackTempF = st.battTempF;
            st.blendDoorStatus = st.battTempF >= 108.0f ? "WARM / CHECK COOLING" : "HEALTHY";
        } else {
            st.blendDoorStatus = st.ecuAwake ? "READING..." : "STANDBY";
        }

        // 3. 12V Battery Health (Dashboard + optional separate-device push ONLY — never shown on HUD!)
        if (!Float.isNaN(st.batt12V) && st.batt12V > 5.0f) {
            if (Float.isNaN(min12V) || st.batt12V < min12V) min12V = st.batt12V;
            st.minBatt12V = min12V;

            boolean isLow = false;
            String reason = "";
            if (st.batt12V < 11.8f) {
                st.batt12VStatus = "WEAK 12V (<11.8V)";
                isLow = true;
                reason = String.format(Locale.US, "12V battery dropped to %.2fV — charge or load-test 12V battery", st.batt12V);
            } else if (st.ecuAwake && st.batt12V < 12.8f) {
                st.batt12VStatus = "LOW DC-DC (<12.8V)";
                isLow = true;
                reason = String.format(Locale.US, "12V bus low at %.2fV while READY — check 12V battery / DC-DC converter", st.batt12V);
            } else if (!st.ecuAwake && st.batt12V < 12.2f) {
                st.batt12VStatus = "WATCH (<12.2V)";
                isLow = true;
                reason = String.format(Locale.US, "Resting 12V battery low at %.2fV", st.batt12V);
            } else if (st.batt12V > 14.9f) {
                st.batt12VStatus = "HIGH (>14.9V)";
            } else {
                st.batt12VStatus = "HEALTHY";
            }

            if (isLow && !st.demoMode) {
                if (low12vSinceMs == 0L) low12vSinceMs = nowMs;
                if ((nowMs - low12vSinceMs) >= 15_000L) {
                    maybeSend12vPush(nowMs, reason);
                }
            } else {
                low12vSinceMs = 0L;
            }
        } else {
            st.minBatt12V = min12V;
            st.batt12VStatus = "STANDBY";
        }
    }

    private void maybeAppendBlendLog(long nowMs, String level, TelemetryState st) {
        if (st.demoMode) return;
        if ((nowMs - lastBlendLogMs) < BLEND_LOG_COOLDOWN_MS) return;
        lastBlendLogMs = nowMs;
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(nowMs));
        String line = String.format(Locale.US,
                "%s | %-5s | Max=%.1fF Min=%.1fF Avg=%.1fF Spread=%.1fF | Pack=%.0f%% %.2fV dV\n",
                ts, level, st.battTempMaxF, st.battTempMinF, st.battTempF, st.battTempSpreadF,
                st.usableSoc, Float.isNaN(st.deltaModV) ? 0f : st.deltaModV);
        try (FileWriter fw = new FileWriter(blendLogFile, true)) {
            if (blendLogFile.length() == 0) {
                fw.write("# FEH Companion - Rear HV Battery Blend Door & Cooling Health Log\n");
            }
            fw.write(line);
        } catch (Exception ignored) {}
    }

    public List<String> getRecentBlendLogLines(int maxLines) {
        List<String> lines = new ArrayList<>();
        if (!blendLogFile.exists()) return lines;
        try (BufferedReader br = new BufferedReader(new FileReader(blendLogFile))) {
            String l;
            while ((l = br.readLine()) != null) {
                if (!l.trim().isEmpty() && !l.startsWith("#")) lines.add(l.trim());
            }
        } catch (Exception ignored) {}
        if (lines.size() > maxLines) {
            return lines.subList(lines.size() - maxLines, lines.size());
        }
        return lines;
    }

    private void maybeSend12vPush(long nowMs, String message) {
        String url = prefs.getAlertPushUrl();
        if (url == null || url.isEmpty()) return;
        if ((nowMs - prefs.getLast12vPushEpochMs()) < PUSH_COOLDOWN_MS) return;
        prefs.setLast12vPushEpochMs(nowMs);
        String title = prefs.getVehicleName() + " - 12V Battery Alert";
        new Thread(() -> sendPushNotification(url, title, message), "FEH-12V-Push").start();
    }

    /** Sends a quiet HTTP POST push notification (compatible with ntfy.sh or any webhook receiver). */
    public static String sendPushNotification(String urlStr, String title, String message) {
        if (urlStr == null || urlStr.trim().isEmpty()) return "No push URL configured";
        try {
            URL u = new URL(urlStr.trim());
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(6000);
            c.setReadTimeout(6000);
            c.setDoOutput(true);
            c.setRequestProperty("Title", title);
            c.setRequestProperty("Priority", "default");
            c.setRequestProperty("Tags", "car,battery");
            c.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            byte[] payload = (title + ": " + message).getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = c.getOutputStream()) {
                os.write(payload);
            }
            int code = c.getResponseCode();
            c.disconnect();
            return (code >= 200 && code < 300) ? ("Push sent (HTTP " + code + ")") : ("Push HTTP " + code);
        } catch (Exception e) {
            return "Push failed: " + e.getMessage();
        }
    }

    /** Generates & saves the complete 1-tap plain-text FEH Health & Specs Report. */
    public synchronized String generateHealthReport(TelemetryState st,
                                                    PerformanceTracker perf,
                                                    ObdEngine.DtcScanReport dtcReport) {
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        boolean isG2 = HudPrefs.GEN_2.equals(prefs.getGeneration());
        VinDecoder.VinInfo vi = VinDecoder.decodeVin(prefs.getVin());

        StringBuilder sb = new StringBuilder(2048);
        sb.append("========================================================\n");
        sb.append("  FORD ESCAPE HYBRID — COMPLETE HEALTH & SPECS REPORT\n");
        sb.append("========================================================\n");
        sb.append("Generated : ").append(ts).append("\n");
        sb.append("Vehicle   : ").append(prefs.getVehicleName()).append("\n");
        sb.append("Generation: ").append(isG2 ? "Gen 2 (2008-2012) 2.5L Atkinson Hybrid" : "Gen 1 (2005-2007) 2.3L Atkinson Hybrid").append("\n");
        sb.append("Drivetrain: ").append(prefs.getDrivetrain()).append("\n");
        if (vi.valid) sb.append("VIN       : ").append(vi.vin).append(" (").append(vi.summary).append(")\n");
        if (!prefs.getExtPaintCode().isEmpty()) sb.append("EXT PNT   : ").append(prefs.getExtPaintCode()).append("\n");
        if (prefs.getOdoBaseMiles() > 0) sb.append(String.format(Locale.US, "Odometer  : %.0f mi\n", prefs.getOdoBaseMiles()));
        sb.append("\n");

        // 1. HV Traction Battery & 25-Stick Health
        sb.append("--- 1. HV TRACTION BATTERY (330V NiMH / 25 STICKS) ---\n");
        String dvGrade = Float.isNaN(st.deltaModV) ? "UNKNOWN"
                : (st.deltaModV <= 0.20f ? "EXCELLENT" : (st.deltaModV <= 0.35f ? "GOOD" : (st.deltaModV <= 0.55f ? "WATCH (Consider Rmode)" : "WEAK STICK(S) DETECTED")));
        sb.append(String.format(Locale.US, "Pack Voltage : %.1f V (Avg %.2f V/stick)\n", st.packVolts, st.packVolts / 25.0f));
        sb.append(String.format(Locale.US, "State Charge : %.1f%% Usable (%.1f%% Raw)\n", st.usableSoc, st.rawSoc));
        sb.append(String.format(Locale.US, "Module Delta : %s [%s]\n",
                Float.isNaN(st.deltaModV) ? "--" : String.format(Locale.US, "%.3f V", st.deltaModV), dvGrade));
        sb.append(String.format(Locale.US, "Power Limits : MXD %s A | MXC %s A\n",
                Float.isNaN(st.mxdAmps) ? "--" : String.format(Locale.US, "%.1f", st.mxdAmps),
                Float.isNaN(st.mxcAmps) ? "--" : String.format(Locale.US, "%.1f", st.mxcAmps)));
        if (st.stickScanValid) {
            float minV = 999f, maxV = -999f, sumV = 0f;
            int minIdx = 1, maxIdx = 1;
            for (int i = 0; i < TelemetryState.STICK_COUNT; i++) {
                float v = st.stickVolts[i];
                if (Float.isNaN(v)) continue;
                sumV += v;
                if (v < minV) { minV = v; minIdx = i + 1; }
                if (v > maxV) { maxV = v; maxIdx = i + 1; }
            }
            sb.append(String.format(Locale.US, "25-Stick Scan: %s | Weakest: Stick #%02d (%.2fV) | Strongest: Stick #%02d (%.2fV) | Spread: %.2fV\n",
                    st.stickScanSimulated ? "DEMO SIM" : "LIVE BECM", minIdx, minV, maxIdx, maxV, (maxV - minV)));
            for (int i = 0; i < TelemetryState.STICK_COUNT; i++) {
                if (i % 5 == 0) sb.append("  ");
                sb.append(String.format(Locale.US, "S%02d:%5.2fV  ", (i + 1), st.stickVolts[i]));
                if (i % 5 == 4) sb.append("\n");
            }
        } else {
            sb.append("25-Stick Scan: ").append(st.stickScanNote).append("\n");
        }
        sb.append("\n");

        // 2. MECS Pump & eCVT Cooling
        sb.append("--- 2. MECS PUMP & INVERTER COOLING (TCM 7E1) ---\n");
        sb.append(String.format(Locale.US, "MECS Coolant : %s (Peak %s) [%s]\n",
                fmtTemp(st.mecsTempF), fmtTemp(st.peakMecsTempF), st.mecsStatus));
        sb.append(String.format(Locale.US, "MG2 / MG1    : Traction %s | Generator %s\n",
                fmtTemp(st.mg2TempF), fmtTemp(st.mg1TempF)));
        sb.append("Spec Limit   : <= 150 F normal; > 155 F inspect MECS electric pump\n\n");

        // 3. Rear HV Battery Blend Door & Cooling Health
        sb.append("--- 3. HV BATTERY BLEND DOOR & COOLING HEALTH ---\n");
        sb.append(String.format(Locale.US, "Status       : %s\n", st.blendDoorStatus));
        sb.append(String.format(Locale.US, "Pack Temps   : Max %s | Min %s | Avg %s | Spread %s\n",
                fmtTemp(st.battTempMaxF), fmtTemp(st.battTempMinF), fmtTemp(st.battTempF),
                Float.isNaN(st.battTempSpreadF) ? "--" : String.format(Locale.US, "%.1f F", st.battTempSpreadF)));
        List<String> recentBlend = getRecentBlendLogLines(5);
        if (recentBlend.isEmpty()) {
            sb.append("Cooling Log  : Clean (0 thermal spread / blend-door warnings logged)\n\n");
        } else {
            sb.append("Recent Cooling/Blend-Door Log Entries:\n");
            for (String l : recentBlend) sb.append("  ").append(l).append("\n");
            sb.append("\n");
        }

        // 4. 12V System Health
        sb.append("--- 4. 12V BATTERY & DC-DC CONVERTER ---\n");
        sb.append(String.format(Locale.US, "12V Bus      : %s (Session Min %s) [%s]\n",
                Float.isNaN(st.batt12V) ? "--" : String.format(Locale.US, "%.2f V", st.batt12V),
                Float.isNaN(st.minBatt12V) ? "--" : String.format(Locale.US, "%.2f V", st.minBatt12V),
                st.batt12VStatus));
        sb.append("Push Alert   : ").append(prefs.getAlertPushUrl().isEmpty() ? "Disabled" : "Configured").append("\n\n");

        // 5. Trouble Codes
        sb.append("--- 5. 7-MODULE TROUBLE CODES (DTCs) ---\n");
        if (dtcReport == null || dtcReport.modules.isEmpty()) {
            sb.append("Not scanned yet — run Scan All Modules in Diagnostic Info.\n\n");
        } else {
            sb.append(dtcReport.message).append("\n");
            for (ObdEngine.ModuleDtcResult m : dtcReport.modules) {
                if (!m.codes.isEmpty()) {
                    for (ObdEngine.DtcEntry e : m.codes) {
                        sb.append("  [").append(m.moduleId).append("] ").append(e.code)
                          .append(" (").append(e.kind).append(") - ").append(e.description).append("\n");
                    }
                }
            }
            sb.append("\n");
        }

        // 6. Top 5 0-60 mph Leaderboard
        sb.append("--- 6. TOP 5 ALL-TIME 0-60 MPH ---\n");
        sb.append(perf.getPlainText());

        String full = sb.toString();
        try (FileWriter fw = new FileWriter(reportFile, false)) {
            fw.write(full);
        } catch (Exception ignored) {}
        return full;
    }

    private static String fmtTemp(float f) {
        return Float.isNaN(f) ? "--" : String.format(Locale.US, "%.1f F", f);
    }
}
