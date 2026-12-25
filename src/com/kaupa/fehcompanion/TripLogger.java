package com.kaupa.fehcompanion;

import android.content.Context;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/** Automatic per-trip 1 Hz CSV telemetry logger + optional :35000 FORScan bridge sniffer log storage. */
public final class TripLogger {
    private static final String HEADER =
            "timestamp,epoch_ms,speed_mph,rpm,maf_gs,ev_mode," +
            "soc_raw,soc_usable,hv_volts,hv_amps,hv_kw,delta_mod_v,batt_temp_f,mxd_a,mxc_a," +
            "ect_f,ltft_pct,batt_12v," +
            "inst_mpg,rolling_mpg,trip_mpg,trip_miles,trip_gal\n";

    private final File logDir;
    private BufferedWriter writer;
    private File currentFile;
    private int rowCount = 0;
    private long lastWriteMs = 0L;

    public TripLogger(Context ctx) {
        File base = ctx.getExternalFilesDir("logs");
        if (base == null) base = new File(ctx.getFilesDir(), "logs");
        if (!base.exists()) base.mkdirs();
        this.logDir = base;
    }

    public File getLogDir() { return logDir; }
    public synchronized boolean isOpen() { return writer != null; }
    public synchronized String getCurrentFileName() { return currentFile != null ? currentFile.getName() : ""; }
    public synchronized int getRowCount() { return rowCount; }

    public synchronized void startTripIfNeeded() {
        if (writer != null) return;
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US);
        String name = "feh_" + fmt.format(new Date()) + ".csv";
        File f = new File(logDir, name);
        try {
            writer = new BufferedWriter(new FileWriter(f, true), 4096);
            writer.write(HEADER);
            writer.flush();
            currentFile = f;
            rowCount = 0;
            lastWriteMs = 0L;
        } catch (IOException ignored) {
            writer = null;
            currentFile = null;
        }
    }

    public synchronized void logSample(TelemetryState st) {
        if (writer == null) return;
        long now = System.currentTimeMillis();
        if (now - lastWriteMs < 950L) return;
        lastWriteMs = now;

        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
        String line = iso.format(new Date(now)) + "," + now + ","
                + fmtF(st.speedMph, 2) + ","
                + fmtF(st.engineRpm, 1) + ","
                + fmtF(st.mafGs, 2) + ","
                + (st.isEvMode() ? "1" : "0") + ","
                + fmtF(st.rawSoc, 2) + ","
                + fmtF(st.usableSoc, 2) + ","
                + fmtF(st.packVolts, 2) + ","
                + fmtF(st.packAmps, 2) + ","
                + fmtF(st.packKw, 2) + ","
                + fmtF(st.deltaModV, 3) + ","
                + fmtF(st.battTempF, 1) + ","
                + fmtF(st.mxdAmps, 1) + ","
                + fmtF(st.mxcAmps, 1) + ","
                + fmtF(st.ectF, 1) + ","
                + fmtF(st.ltftPct, 1) + ","
                + fmtF(st.batt12V, 2) + ","
                + fmtMpg(st.instMpg) + ","
                + fmtMpg(st.rollingMpg) + ","
                + fmtMpg(st.tripMpg) + ","
                + String.format(Locale.US, "%.4f", st.tripMiles) + ","
                + String.format(Locale.US, "%.5f", st.tripGallons)
                + "\n";
        try {
            writer.write(line);
            rowCount++;
            if (rowCount % 5 == 0) writer.flush();
        } catch (IOException ignored) {}
    }

    public synchronized void endTrip() {
        if (writer == null) return;
        try { writer.flush(); writer.close(); } catch (IOException ignored) {}
        if (currentFile != null && rowCount == 0) currentFile.delete();
        writer = null;
        currentFile = null;
        rowCount = 0;
    }

    public File createSniffLogFile() {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US);
        return new File(logDir, "sniff_" + fmt.format(new Date()) + ".log");
    }

    public File[] listTripCsvFiles() {
        File[] files = logDir.listFiles((dir, name) -> name.endsWith(".csv"));
        if (files == null) return new File[0];
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return files;
    }

    public File[] listSniffLogFiles() {
        File[] files = logDir.listFiles((dir, name) -> name.endsWith(".log"));
        if (files == null) return new File[0];
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return files;
    }

    private static String fmtF(float v, int dec) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return "";
        return String.format(Locale.US, "%." + dec + "f", v);
    }

    private static String fmtMpg(float v) {
        if (Float.isNaN(v)) return "";
        if (Float.isInfinite(v)) return "99.9";
        return String.format(Locale.US, "%.2f", Math.min(99.9f, v));
    }
}
