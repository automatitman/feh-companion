package com.kaupa.fehcompanion;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Universal 1st & 2nd Gen Ford Escape Hybrid (2005-2012) OBD2 Engine:
 *  - Bluetooth SPP/RFCOMM + Wi-Fi TCP ELM327 support
 *  - Auto-probes Gen 1 (745) & Gen 2 (7E4) BECM headers
 *  - Multi-module DTC Scanner & Clearer (PCM, TCM, BECM, ABS, IC, GEM/SJB, RCM)
 *  - Transparent :35000 Wi-Fi OBD2 Bridge with optional raw CAN/UDS Sniffer (for BeltMinder / Rmode capture)
 */
public final class ObdEngine implements Runnable {
    public interface Listener {
        void onUpdate(TelemetryState state);
        void onCarAwakeChanged(boolean awake);
    }

    public static final class ModuleDtcResult {
        public final String moduleId;
        public final String header;
        public final String moduleName;
        public boolean responded = false;
        public final List<DtcEntry> codes = new ArrayList<>();

        public ModuleDtcResult(String id, String hdr, String name) {
            this.moduleId = id; this.header = hdr; this.moduleName = name;
        }
    }

    public static final class DtcEntry {
        public final String code;
        public final String kind; // CONFIRMED, PENDING, MODULE
        public final String description;

        public DtcEntry(String code, String kind) {
            this.code = code;
            this.kind = kind;
            this.description = DtcDecoder.describe(code);
        }
    }

    public static final class DtcScanReport {
        public long timestampMs = System.currentTimeMillis();
        public boolean ok = false;
        public String message = "";
        public final List<ModuleDtcResult> modules = new ArrayList<>();

        public int totalCodes() {
            int n = 0;
            for (ModuleDtcResult m : modules) n += m.codes.size();
            return n;
        }
    }

    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final double AIR_GRAMS_PER_GALLON = 40498.5;
    private static final float KMH_TO_MPH = 0.621371f;
    private static final int HISTORY_SECONDS = 1800;
    private static final long ECU_SLEEP_TIMEOUT_MS = 20000L;

    private final HudPrefs prefs;
    private final TripLogger logger;
    private final PerformanceTracker perfTracker;
    private final HealthMonitor healthMonitor;
    private final Listener listener;

    private volatile boolean running = false;
    private Thread worker;
    private final Object wakeSignal = new Object();

    // External :35000 TCP bridge
    private final Object bridgeLock = new Object();
    private volatile Socket pendingBridgeClient = null;
    private volatile boolean bridgeBusy = false;

    // On-demand DTC Scan / Clear task marshalled onto OBD worker thread
    private final Object dtcLock = new Object();
    private volatile int pendingDtcOp = 0; // 0=none, 1=scan, 2=clear, 3=sticks
    private volatile CountDownLatch pendingDtcLatch = null;
    private volatile DtcScanReport lastDtcReport = new DtcScanReport();
    private volatile boolean lastStickValid = false;
    private volatile boolean lastStickSim = false;
    private volatile long lastStickMs = 0L;
    private volatile String lastStickNote = "Tap Scan 25 Sticks with ignition ON";
    private final float[] lastStickVolts = new float[TelemetryState.STICK_COUNT];

    // Rolling MPG ring buffer
    private final Object statsLock = new Object();
    private final long[] slotEpochSec = new long[HISTORY_SECONDS];
    private final double[] slotMiles = new double[HISTORY_SECONDS];
    private final double[] slotGallons = new double[HISTORY_SECONDS];
    private final double[] slotSeconds = new double[HISTORY_SECONDS];
    private double tripMiles = 0.0;
    private double tripGallons = 0.0;

    private volatile boolean lastNotifiedAwake = false;
    private volatile TelemetryState latestState = new TelemetryState();
    private volatile int idleRetryCount = 0;

    public ObdEngine(HudPrefs prefs, TripLogger logger, PerformanceTracker perfTracker,
                     HealthMonitor healthMonitor, Listener listener) {
        this.prefs = prefs;
        this.logger = logger;
        this.perfTracker = perfTracker;
        this.healthMonitor = healthMonitor;
        this.listener = listener;
        for (int i = 0; i < TelemetryState.STICK_COUNT; i++) lastStickVolts[i] = Float.NaN;
    }

    public TelemetryState getLatestState() { return latestState.copy(); }
    public DtcScanReport getLastDtcReport() { return lastDtcReport; }

    public synchronized void start() {
        stop();
        running = true;
        worker = new Thread(this, "FEH-Companion-OBD");
        worker.start();
    }

    public synchronized void stop() {
        running = false;
        nudgeConnectNow();
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        logger.endTrip();
        notifyAwakeIfChanged(false);
    }

    public void nudgeConnectNow() {
        idleRetryCount = 0;
        synchronized (wakeSignal) {
            wakeSignal.notifyAll();
        }
    }

    public boolean requestExternalBridge(Socket clientSock) {
        synchronized (bridgeLock) {
            if (bridgeBusy || pendingBridgeClient != null) return false;
            pendingBridgeClient = clientSock;
        }
        nudgeConnectNow();
        return true;
    }

    /** Synchronously scans all FEH modules for DTCs (safe to call from HTTP thread or background UI thread). */
    public DtcScanReport scanAllDtcs() {
        if (HudPrefs.MODE_DEMO.equals(prefs.getMode())) {
            DtcScanReport demo = buildDemoDtcReport(false);
            lastDtcReport = demo;
            return demo;
        }
        return runDtcOp(1);
    }

    /** Synchronously clears DTCs across responding FEH modules and rescans. */
    public DtcScanReport clearAllDtcs() {
        if (HudPrefs.MODE_DEMO.equals(prefs.getMode())) {
            DtcScanReport demo = buildDemoDtcReport(true);
            lastDtcReport = demo;
            return demo;
        }
        return runDtcOp(2);
    }

    /** Synchronously scans all 25 NiMH HV battery sticks (Demo simulates realistic 25-stick pack; Live probes BECM). */
    public TelemetryState scan25Sticks() {
        if (HudPrefs.MODE_DEMO.equals(prefs.getMode())) {
            TelemetryState cur = latestState.copy();
            float mean = cur.packVolts / 25.0f;
            for (int i = 0; i < TelemetryState.STICK_COUNT; i++) {
                float jitter = (float) (Math.sin(i * 1.37) * 0.045);
                if (i == 13) jitter -= 0.28f; // Demo: Stick #14 subtly weak to illustrate diagnostics
                lastStickVolts[i] = Math.round((mean + jitter) * 100f) / 100f;
            }
            lastStickValid = true;
            lastStickSim = true;
            lastStickMs = System.currentTimeMillis();
            lastStickNote = "Demo 25-stick scan (Stick #14 simulated weak for preview)";
            applyStickCache(cur);
            latestState = cur;
            listener.onUpdate(cur.copy());
            return cur;
        }
        runDtcOp(3);
        return latestState.copy();
    }

    private void applyStickCache(TelemetryState st) {
        st.stickScanValid = lastStickValid;
        st.stickScanSimulated = lastStickSim;
        st.stickScanTimeMs = lastStickMs;
        st.stickScanNote = lastStickNote;
        System.arraycopy(lastStickVolts, 0, st.stickVolts, 0, TelemetryState.STICK_COUNT);
    }

    private DtcScanReport runDtcOp(int op) {
        CountDownLatch latch = new CountDownLatch(1);
        synchronized (dtcLock) {
            pendingDtcOp = op;
            pendingDtcLatch = latch;
        }
        nudgeConnectNow();
        try {
            if (!latch.await(22, TimeUnit.SECONDS)) {
                DtcScanReport err = new DtcScanReport();
                err.ok = false;
                err.message = "Timed out waiting for OBD2 adapter. Ensure car ignition is ON (KOEO or READY) and adapter is connected.";
                return err;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return lastDtcReport;
    }

    public void resetTrip() {
        synchronized (statsLock) {
            for (int i = 0; i < HISTORY_SECONDS; i++) {
                slotEpochSec[i] = 0L;
                slotMiles[i] = 0.0;
                slotGallons[i] = 0.0;
                slotSeconds[i] = 0.0;
            }
            tripMiles = 0.0;
            tripGallons = 0.0;
        }
    }

    @Override
    public void run() {
        if (HudPrefs.MODE_DEMO.equals(prefs.getMode())) {
            runDemoLoop();
            return;
        }
        runLiveLoop();
    }

    private void runLiveLoop() {
        while (running) {
            TelemetryState st = new TelemetryState();
            st.connected = false;
            st.btLinkUp = false;
            st.ecuAwake = false;
            st.statusText = HudPrefs.MODE_TCP.equals(prefs.getMode())
                    ? ("Waiting for Wi-Fi OBD (" + prefs.getTcpHost() + ")...")
                    : "Waiting for Car BT...";
            fillRollingStats(st, System.currentTimeMillis());
            publish(st);
            notifyAwakeIfChanged(false);

            try (Transport tr = openTransport()) {
                st.btLinkUp = true;
                st.statusText = "Adapter Linked (Checking Car)";
                publish(st);

                handlePendingBridgeIfAny(tr, st);
                initElm(tr);

                String currentHeader = "";
                String activeBecmHdr = HudPrefs.GEN_2.equals(prefs.getGeneration()) ? "7E4" : "745";
                boolean probedAltBecm = false;
                boolean vinQueriedThisConn = false;
                st.vin = prefs.getVin();
                int cycle = 0;
                long lastSampleMs = System.currentTimeMillis();
                long lastValidCanMs = 0L;

                while (running) {
                    if (handlePendingBridgeIfAny(tr, st)) {
                        initElm(tr);
                        currentHeader = "";
                        lastSampleMs = System.currentTimeMillis();
                    }

                    if (handlePendingDtcOpIfAny(tr, st, activeBecmHdr)) {
                        initElm(tr);
                        currentHeader = "";
                        lastSampleMs = System.currentTimeMillis();
                    }

                    boolean gotCanReply = false;

                    // --- 1. Fast PCM 7E0 block: Speed, RPM, MAF ---
                    if (!"7E0".equals(currentHeader)) {
                        sendCmd(tr, "ATSH7E0", 600);
                        currentHeader = "7E0";
                    }
                    int[] spdBytes = queryGeneric(tr, "010D", "410D");
                    if (spdBytes != null && spdBytes.length >= 1) {
                        st.speedMph = (spdBytes[0] & 0xFF) * KMH_TO_MPH;
                        gotCanReply = true;
                    }
                    int[] rpmBytes = queryGeneric(tr, "010C", "410C");
                    if (rpmBytes != null && rpmBytes.length >= 2) {
                        st.engineRpm = (((rpmBytes[0] & 0xFF) << 8) | (rpmBytes[1] & 0xFF)) / 4.0f;
                        gotCanReply = true;
                    }
                    int[] mafBytes = queryGeneric(tr, "0110", "4110");
                    if (mafBytes != null && mafBytes.length >= 2) {
                        st.mafGs = (((mafBytes[0] & 0xFF) << 8) | (mafBytes[1] & 0xFF)) / 100.0f;
                        gotCanReply = true;
                    }

                    // Auto-read 17-char VIN via Mode 09 02 once ECU wakes up
                    if (gotCanReply && !vinQueriedThisConn) {
                        vinQueriedThisConn = true;
                        String liveVin = queryVin(tr);
                        if (liveVin != null && liveVin.length() == 17) {
                            st.vin = liveVin;
                            if (prefs.isAutoMatchVin()) {
                                String prevGen = prefs.getGeneration();
                                String prevVin = prefs.getVin();
                                VinDecoder.VinInfo vi = VinDecoder.applyVinToPrefs(prefs, liveVin, false);
                                if (vi.valid) {
                                    activeBecmHdr = HudPrefs.GEN_2.equals(vi.generation) ? "7E4" : "745";
                                    if (!liveVin.equals(prevVin) || !vi.generation.equals(prevGen)) {
                                        CarHubService.notifyConfigChanged();
                                    }
                                }
                            }
                        }
                    }

                    // Slow PCM vitals (ECT, LTFT, 12V) every 10 cycles
                    if (gotCanReply && cycle % 10 == 3) {
                        int[] ectB = queryGeneric(tr, "0105", "4105");
                        if (ectB != null && ectB.length >= 1) st.ectF = ((ectB[0] & 0xFF) - 40) * 1.8f + 32.0f;
                        int[] ltftB = queryGeneric(tr, "0107", "4107");
                        if (ltftB != null && ltftB.length >= 1) st.ltftPct = ((ltftB[0] & 0xFF) - 128) * 100.0f / 128.0f;
                        float v12 = queryElmVoltage(tr);
                        if (!Float.isNaN(v12)) st.batt12V = v12;
                    }

                    // --- 2. Fast BECM block: Raw SoC + HV Amps (auto-detects Gen 1 745 & Gen 2 7E4) ---
                    if (!activeBecmHdr.equals(currentHeader)) {
                        sendCmd(tr, "ATSH" + activeBecmHdr, 600);
                        currentHeader = activeBecmHdr;
                    }
                    int[] socBytes = queryMode22(tr, "224923");
                    if (socBytes == null && !probedAltBecm) {
                        probedAltBecm = true;
                        String alt = "745".equals(activeBecmHdr) ? "7E4" : "745";
                        sendCmd(tr, "ATSH" + alt, 600);
                        int[] altBytes = queryMode22(tr, "224923");
                        if (altBytes != null && altBytes.length >= 2) {
                            activeBecmHdr = alt;
                            currentHeader = alt;
                            socBytes = altBytes;
                        } else {
                            sendCmd(tr, "ATSH" + activeBecmHdr, 600);
                            currentHeader = activeBecmHdr;
                        }
                    }
                    st.activeBecmHdr = activeBecmHdr;

                    if (socBytes != null && socBytes.length >= 2) {
                        int raw16 = ((socBytes[0] & 0xFF) << 8) | (socBytes[1] & 0xFF);
                        st.rawSoc = (raw16 * 125.0f) / 81920.0f;
                        st.usableSoc = prefs.computeUsableSoc(st.rawSoc);
                        gotCanReply = true;
                    }
                    int[] ampBytes = queryMode22(tr, "224915");
                    if (ampBytes != null && ampBytes.length >= 2) {
                        int raw16 = ((ampBytes[0] & 0xFF) << 8) | (ampBytes[1] & 0xFF);
                        if (raw16 >= 32768) raw16 -= 65536;
                        st.packAmps = -raw16 / 32.0f;
                        gotCanReply = true;
                    }

                    long nowMs = System.currentTimeMillis();
                    if (gotCanReply) {
                        idleRetryCount = 0;
                        lastValidCanMs = nowMs;
                        if (!st.ecuAwake) {
                            st.ecuAwake = true;
                            st.connected = true;
                            st.statusText = "LIVE";
                            lastSampleMs = nowMs;
                            if (prefs.isLoggingEnabled()) logger.startTripIfNeeded();
                            notifyAwakeIfChanged(true);
                        }

                        double dtSec = (nowMs - lastSampleMs) / 1000.0;
                        lastSampleMs = nowMs;
                        if (dtSec > 0.02 && dtSec <= 3.5) integrateSample(nowMs, dtSec, st);

                        // --- 3. Slower BECM health/cutoff block every 8 cycles ---
                        if (cycle % 8 == 0) {
                            int[] vBytes = queryMode22(tr, "22490B");
                            if (vBytes != null && vBytes.length >= 2) {
                                int raw16 = ((vBytes[0] & 0xFF) << 8) | (vBytes[1] & 0xFF);
                                st.packVolts = (raw16 * 125.0f) / 4096.0f;
                            }
                            int[] mxdBytes = queryMode22(tr, "22A90F");
                            if (mxdBytes != null && mxdBytes.length >= 1) st.mxdAmps = (mxdBytes[0] & 0xFF) * 0.5f;
                            int[] mxcBytes = queryMode22(tr, "22A912");
                            if (mxcBytes != null && mxcBytes.length >= 1) st.mxcAmps = (mxcBytes[0] & 0xFF) * 0.5f;
                            int[] btBytes = queryMode22(tr, "224911");
                            if (btBytes != null && btBytes.length >= 1) {
                                st.battTempMaxF = ((btBytes[0] & 0xFF) * 1.8f) - 40.0f;
                                if (btBytes.length >= 2) st.battTempMinF = ((btBytes[1] & 0xFF) * 1.8f) - 40.0f;
                                int avgByte = btBytes.length >= 4 ? (btBytes[3] & 0xFF) : (btBytes[0] & 0xFF);
                                st.battTempF = (avgByte * 1.8f) - 40.0f;
                            }
                            int[] dvBytes = queryMode22(tr, "22A911");
                            if (dvBytes != null && dvBytes.length >= 1) {
                                st.deltaModV = ((dvBytes[0] & 0xFF) * 375.0f) / 6400.0f;
                            }
                        }

                        // --- 4. MECS Pump & eCVT Inverter Motor Temps on TCM 7E1 every 16 cycles ---
                        if (cycle % 16 == 4) {
                            sendCmd(tr, "ATSH7E1", 600);
                            currentHeader = "7E1";
                            int[] mecsB = queryMode22(tr, "224983");
                            if (mecsB != null && mecsB.length >= 1) {
                                st.mecsTempF = ((mecsB[0] & 0xFF) * 1.8f) - 40.0f;
                            }
                            int[] mg2B = queryMode22(tr, "224970");
                            if (mg2B != null && mg2B.length >= 2) {
                                int raw16 = ((mg2B[0] & 0xFF) << 8) | (mg2B[1] & 0xFF);
                                if (raw16 >= 32768) raw16 -= 65536;
                                float tf = raw16 * 1.8f + 32.0f;
                                if (tf >= -40f && tf <= 380f) st.mg2TempF = tf;
                            }
                            int[] mg1B = queryMode22(tr, "224972");
                            if (mg1B != null && mg1B.length >= 2) {
                                int raw16 = ((mg1B[0] & 0xFF) << 8) | (mg1B[1] & 0xFF);
                                if (raw16 >= 32768) raw16 -= 65536;
                                float tf = raw16 * 1.8f + 32.0f;
                                if (tf >= -40f && tf <= 380f) st.mg1TempF = tf;
                            }
                        }

                        // Guard cutoff SOC pinning against momentary heavy-launch MXC=0 dips
                        if (!Float.isNaN(st.mxdAmps) && st.mxdAmps <= 2.0f && st.rawSoc < 44.0f) {
                            st.usableSoc = 5.0f;
                        } else if (!Float.isNaN(st.mxcAmps) && st.mxcAmps <= 2.0f && st.rawSoc > 54.0f) {
                            st.usableSoc = 100.0f;
                        }
                        st.packKw = (st.packVolts * st.packAmps) / 1000.0f;

                        // Evaluate 0-60 tracker, MECS watchdog, blend door log, 12V dashboard/push alert & attach cached 25-stick scan
                        if (perfTracker != null) {
                            perfTracker.onSample(nowMs, st.speedMph, st.packKw, st.usableSoc, st.deltaModV, false);
                            st.zeroToSixtyStatus = perfTracker.getStatusLabel();
                            st.lastZeroToSixtySec = perfTracker.getLastRunSec();
                        }
                        if (healthMonitor != null) healthMonitor.evaluate(st, nowMs);
                        applyStickCache(st);

                        fillRollingStats(st, nowMs);
                        if (prefs.isLoggingEnabled()) {
                            logger.startTripIfNeeded();
                            logger.logSample(st);
                        } else {
                            logger.endTrip();
                        }
                        st.loggingActive = logger.isOpen();
                        st.currentLogFile = logger.getCurrentFileName();
                        st.logRowCount = logger.getRowCount();

                        publish(st);
                        cycle++;
                        sleepInterruptible(180);
                    } else {
                        if (lastValidCanMs == 0L || (nowMs - lastValidCanMs) >= ECU_SLEEP_TIMEOUT_MS) {
                            if (st.ecuAwake) logger.endTrip();
                            st.ecuAwake = false;
                            st.connected = false;
                            st.loggingActive = false;
                            st.currentLogFile = "";
                            st.logRowCount = 0;
                            st.speedMph = 0f;
                            st.engineRpm = 0f;
                            st.packAmps = 0f;
                            st.packKw = 0f;
                            st.statusText = "Car Off (Standby)";
                            fillRollingStats(st, nowMs);
                            publish(st);
                            notifyAwakeIfChanged(false);

                            idleRetryCount++;
                            long waitMs = idleRetryCount < 18 ? 10000L
                                    : (idleRetryCount < 60 ? 30000L : 60000L);
                            sleepInterruptible(waitMs);
                        } else {
                            sleepInterruptible(350);
                        }
                    }
                }
            } catch (Exception ex) {
                if (!running) break;
                logger.endTrip();
                // Fail any waiting DTC request cleanly if adapter could not connect
                failPendingDtc("OBD2 adapter unreachable (" + shortErr(ex) + ")");
                st.connected = false;
                st.btLinkUp = false;
                st.ecuAwake = false;
                st.loggingActive = false;
                st.statusText = "Standby: " + shortErr(ex);
                fillRollingStats(st, System.currentTimeMillis());
                publish(st);
                notifyAwakeIfChanged(false);

                idleRetryCount++;
                long backoffMs = idleRetryCount < 12 ? 10000L
                        : (idleRetryCount < 45 ? 30000L : 60000L);
                sleepInterruptible(backoffMs);
            }
        }
    }

    // ==================== MULTI-MODULE FORD DTC SCANNER & CLEARER ====================
    private void failPendingDtc(String msg) {
        CountDownLatch latch;
        synchronized (dtcLock) {
            if (pendingDtcOp == 0) return;
            pendingDtcOp = 0;
            latch = pendingDtcLatch;
            pendingDtcLatch = null;
        }
        DtcScanReport r = new DtcScanReport();
        r.ok = false;
        r.message = msg;
        lastDtcReport = r;
        if (latch != null) latch.countDown();
    }

    private boolean handlePendingDtcOpIfAny(Transport tr, TelemetryState st, String activeBecmHdr) {
        int op;
        CountDownLatch latch;
        synchronized (dtcLock) {
            op = pendingDtcOp;
            if (op == 0) return false;
            pendingDtcOp = 0;
            latch = pendingDtcLatch;
            pendingDtcLatch = null;
        }
        st.dtcScanActive = true;
        st.statusText = (op == 3) ? "Scanning 25 HV Sticks..." : ((op == 2) ? "Clearing DTCs..." : "Scanning FEH Modules...");
        publish(st);
        try {
            if (op == 3) {
                executeScan25Sticks(tr, st, activeBecmHdr);
                applyStickCache(st);
                publish(st);
            } else {
                if (op == 2) {
                    executeClearDtcs(tr, activeBecmHdr);
                }
                lastDtcReport = executeScanDtcs(tr, activeBecmHdr);
                if (op == 2 && lastDtcReport.ok) {
                    lastDtcReport.message = "Clear sent & rescanned (" + lastDtcReport.totalCodes() + " remaining)";
                }
            }
        } catch (Exception e) {
            if (op == 3) {
                lastStickValid = false;
                lastStickNote = "25-stick scan failed: " + shortErr(e);
            } else {
                DtcScanReport err = new DtcScanReport();
                err.ok = false;
                err.message = "DTC scan failed: " + shortErr(e);
                lastDtcReport = err;
            }
        } finally {
            st.dtcScanActive = false;
            if (latch != null) latch.countDown();
        }
        return true;
    }

    /**
     * Probes BECM (745/7E4) for individual 25-stick NiMH module voltages.
     * Validates each stick is in physical NiMH range (8.0V-17.5V) and sum matches Pack V +/- 18V.
     * If firmware uses non-standard proprietary DIDs, falls back honestly to live BECM summary mode.
     */
    private void executeScan25Sticks(Transport tr, TelemetryState st, String becmHdr) throws IOException {
        sendCmd(tr, "ATSH" + becmHdr, 600);
        // Refresh verified pack voltage + delta V first
        int[] vBytes = queryMode22(tr, "22490B");
        if (vBytes != null && vBytes.length >= 2) {
            st.packVolts = ((((vBytes[0] & 0xFF) << 8) | (vBytes[1] & 0xFF)) * 125.0f) / 4096.0f;
        }
        int[] dvBytes = queryMode22(tr, "22A911");
        if (dvBytes != null && dvBytes.length >= 1) {
            st.deltaModV = ((dvBytes[0] & 0xFF) * 375.0f) / 6400.0f;
        }

        // Candidate BECM base DIDs & scales for 25 sequential 16-bit stick voltages
        int[] baseDids = {0x4800, 0x4924};
        float[] scales = {1.0f / 1000.0f, 1.0f / 256.0f, 125.0f / 4096.0f, 1.0f / 100.0f};
        float[] parsed = new float[TelemetryState.STICK_COUNT];

        for (int base : baseDids) {
            // Quick probe stick #1 before querying all 25
            int[] first = queryMode22(tr, String.format(Locale.US, "22%04X", base));
            if (first == null || first.length < 2) continue;

            int raw0 = ((first[0] & 0xFF) << 8) | (first[1] & 0xFF);
            float chosenScale = -1f;
            for (float sc : scales) {
                float v = raw0 * sc;
                if (v >= 8.5f && v <= 17.5f) { chosenScale = sc; break; }
            }
            if (chosenScale < 0f) continue;

            parsed[0] = raw0 * chosenScale;
            boolean ok = true;
            float sum = parsed[0];
            for (int i = 1; i < TelemetryState.STICK_COUNT; i++) {
                int[] b = queryMode22(tr, String.format(Locale.US, "22%04X", base + i));
                if (b == null || b.length < 2) { ok = false; break; }
                float v = ((((b[0] & 0xFF) << 8) | (b[1] & 0xFF)) * chosenScale);
                if (v < 8.0f || v > 17.5f) { ok = false; break; }
                parsed[i] = Math.round(v * 100f) / 100f;
                sum += parsed[i];
            }
            if (ok && Math.abs(sum - st.packVolts) <= 18.0f) {
                System.arraycopy(parsed, 0, lastStickVolts, 0, TelemetryState.STICK_COUNT);
                lastStickValid = true;
                lastStickSim = false;
                lastStickMs = System.currentTimeMillis();
                lastStickNote = String.format(Locale.US, "Live BECM %s (25 sticks sum %.1fV)", becmHdr, sum);
                return;
            }
        }

        // Honest fallback: BECM replied to Pack V + Delta V, but individual 25-stick DIDs need FORScan sniff
        lastStickValid = false;
        lastStickSim = false;
        lastStickMs = System.currentTimeMillis();
        lastStickNote = String.format(Locale.US,
                "BECM %s summary: Pack %.1fV (avg %.2fV/stick), ΔV %.3fV",
                becmHdr, st.packVolts, st.packVolts / 25.0f, Float.isNaN(st.deltaModV) ? 0f : st.deltaModV);
    }

    private DtcScanReport executeScanDtcs(Transport tr, String primaryBecm) throws IOException {
        DtcScanReport rep = new DtcScanReport();
        String[][] mods = {
                {"PCM",  "7E0", "Powertrain Control Module (Engine)"},
                {"TCM",  "7E1", "Transmission / eCVT Hybrid Control"},
                {"BECM", primaryBecm, "HV Battery Energy Control Module"},
                {"ABS",  "760", "Anti-Lock & Regenerative Brakes"},
                {"IC",   "720", "Instrument Cluster"},
                {"GEM",  "726", "Body / GEM / Smart Junction Box"},
                {"RCM",  "737", "Restraints Control Module (Airbags)"},
        };

        int respondingCount = 0;
        for (String[] m : mods) {
            ModuleDtcResult mr = new ModuleDtcResult(m[0], m[1], m[2]);
            sendCmd(tr, "ATSH" + m[1], 500);
            Set<String> seen = new LinkedHashSet<>();

            if ("PCM".equals(m[0])) {
                // Standard OBD-II Mode 03 (Confirmed) & Mode 07 (Pending)
                int[] m03 = queryGeneric(tr, "03", "43");
                if (m03 != null) {
                    mr.responded = true;
                    extractObdModeDtcs(m03, "CONFIRMED", seen, mr);
                }
                int[] m07 = queryGeneric(tr, "07", "47");
                if (m07 != null) {
                    mr.responded = true;
                    extractObdModeDtcs(m07, "PENDING", seen, mr);
                }
            }

            // Ford KWP/ISO-TP Mode 18 (Read DTC by Status: 18 00 FF 00 -> reply 58 <count> <hi lo st>...)
            int[] m18 = queryGeneric(tr, "1800FF00", "58");
            if (m18 != null && m18.length >= 1) {
                mr.responded = true;
                int count = m18[0] & 0xFF;
                for (int i = 0; i < count && (1 + i * 3 + 1) < m18.length; i++) {
                    String code = DtcDecoder.decodeBytes(m18[1 + i * 3], m18[1 + i * 3 + 1]);
                    if (code != null && seen.add(code)) {
                        mr.codes.add(new DtcEntry(code, "MODULE"));
                    }
                }
            } else {
                // Fallback UDS Service 19 02 8F (Gen 2 newer modules: reply 59 02 <mask> <hi lo ft st>...)
                int[] m19 = queryGeneric(tr, "19028F", "5902");
                if (m19 != null && m19.length >= 1) {
                    mr.responded = true;
                    for (int pos = 1; pos + 3 < m19.length; pos += 4) {
                        String code = DtcDecoder.decodeBytes(m19[pos], m19[pos + 1]);
                        if (code != null && seen.add(code)) {
                            mr.codes.add(new DtcEntry(code, "MODULE"));
                        }
                    }
                }
            }

            if (mr.responded) respondingCount++;
            rep.modules.add(mr);
        }

        rep.ok = respondingCount > 0;
        rep.message = respondingCount > 0
                ? ("Scanned " + respondingCount + "/" + mods.length + " modules — " + rep.totalCodes() + " DTC(s) found")
                : "No modules replied. Turn ignition key to ON (KOEO) or READY and retry.";
        return rep;
    }

    private void executeClearDtcs(Transport tr, String primaryBecm) throws IOException {
        sendCmd(tr, "ATSH7E0", 500);
        sendCmd(tr, "04", 1200); // Standard OBD-II clear
        String[] hdrs = {"7E0", "7E1", primaryBecm, "760", "720", "726", "737"};
        for (String h : hdrs) {
            sendCmd(tr, "ATSH" + h, 400);
            sendCmd(tr, "14FF00", 800);   // Ford Mode 14 clear
            sendCmd(tr, "14FFFFFF", 800); // UDS Mode 14 clear
        }
    }

    private static void extractObdModeDtcs(int[] payload, String kind, Set<String> seen, ModuleDtcResult mr) {
        if (payload == null || payload.length < 2) return;
        // On CAN (ISO 15765-4), first byte after 43/47 is DTC count when payload length is odd
        int start = (payload.length % 2 == 1) ? 1 : 0;
        for (int i = start; i + 1 < payload.length; i += 2) {
            String code = DtcDecoder.decodeBytes(payload[i], payload[i + 1]);
            if (code != null && seen.add(code)) {
                mr.codes.add(new DtcEntry(code, kind));
            }
        }
    }

    private static DtcScanReport buildDemoDtcReport(boolean cleared) {
        DtcScanReport r = new DtcScanReport();
        r.ok = true;
        String[][] mods = {
                {"PCM",  "7E0", "Powertrain Control Module (Engine)"},
                {"TCM",  "7E1", "Transmission / eCVT Hybrid Control"},
                {"BECM", "745", "HV Battery Energy Control Module"},
                {"ABS",  "760", "Anti-Lock & Regenerative Brakes"},
                {"IC",   "720", "Instrument Cluster"},
                {"GEM",  "726", "Body / GEM / Smart Junction Box"},
                {"RCM",  "737", "Restraints Control Module (Airbags)"},
        };
        for (String[] m : mods) {
            ModuleDtcResult mr = new ModuleDtcResult(m[0], m[1], m[2]);
            mr.responded = true;
            if (!cleared && "PCM".equals(m[0])) {
                mr.codes.add(new DtcEntry("P0171", "PENDING"));
            }
            r.modules.add(mr);
        }
        r.message = cleared
                ? "Demo DTCs cleared — 0 trouble codes remaining"
                : "Demo scan (7/7 modules) — 1 sample pending DTC";
        return r;
    }

    // ==================== :35000 WI-FI BRIDGE + CAN/UDS SNIFFER ====================
    private boolean handlePendingBridgeIfAny(Transport tr, TelemetryState st) {
        Socket client;
        synchronized (bridgeLock) {
            client = pendingBridgeClient;
            pendingBridgeClient = null;
            if (client == null) return false;
            bridgeBusy = true;
        }
        try {
            st.bridgeClientActive = true;
            st.statusText = prefs.isBridgeSnifferEnabled()
                    ? "Bridge + CAN Sniffer Active"
                    : "Wi-Fi OBD Bridge Active";
            publish(st);
            notifyAwakeIfChanged(true);
            runRawPassthrough(tr, client, prefs.isBridgeSnifferEnabled());
        } finally {
            try { client.close(); } catch (Exception ignored) {}
            synchronized (bridgeLock) { bridgeBusy = false; }
            st.bridgeClientActive = false;
        }
        return true;
    }

    private void runRawPassthrough(Transport tr, Socket client, boolean sniff) {
        BufferedWriter sniffOut = null;
        final Object logLock = new Object();
        try {
            if (sniff) {
                File sf = logger.createSniffLogFile();
                sniffOut = new BufferedWriter(new FileWriter(sf, true), 4096);
                sniffOut.write("# FEH Companion :35000 Bridge CAN/UDS Sniffer Log\n");
                sniffOut.write("# Started: " + new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(new Date()) + "\n");
                sniffOut.flush();
            }
            final BufferedWriter fSniff = sniffOut;
            client.setTcpNoDelay(true);
            client.setSoTimeout(30000);
            InputStream tcpIn = client.getInputStream();
            OutputStream tcpOut = client.getOutputStream();

            Thread btToTcp = new Thread(() -> {
                byte[] buf = new byte[1024];
                try {
                    while (!client.isClosed() && running) {
                        int n = tr.in.read(buf);
                        if (n <= 0) break;
                        tcpOut.write(buf, 0, n);
                        tcpOut.flush();
                        if (fSniff != null) logSniffChunk(fSniff, logLock, "RX", buf, n);
                    }
                } catch (Exception ignored) {}
            }, "FEH-Bridge-RX");
            btToTcp.start();

            byte[] buf = new byte[1024];
            while (!client.isClosed() && running) {
                int n = tcpIn.read(buf);
                if (n <= 0) break;
                tr.out.write(buf, 0, n);
                tr.out.flush();
                if (fSniff != null) logSniffChunk(fSniff, logLock, "TX", buf, n);
            }
            btToTcp.interrupt();
        } catch (Exception ignored) {
        } finally {
            if (sniffOut != null) {
                try { sniffOut.flush(); sniffOut.close(); } catch (Exception ignored) {}
            }
        }
    }

    private static void logSniffChunk(BufferedWriter w, Object lock, String dir, byte[] buf, int len) {
        String text = new String(buf, 0, len, StandardCharsets.US_ASCII)
                .replace("\r", "\\r").replace("\n", "\\n");
        String line = System.currentTimeMillis() + " " + dir + " " + text + "\n";
        synchronized (lock) {
            try { w.write(line); w.flush(); } catch (IOException ignored) {}
        }
    }

    // ==================== TELEMETRY MATH & DEMO ====================
    private void sleepInterruptible(long ms) {
        synchronized (wakeSignal) {
            try { wakeSignal.wait(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    private void notifyAwakeIfChanged(boolean awake) {
        if (awake != lastNotifiedAwake) {
            lastNotifiedAwake = awake;
            listener.onCarAwakeChanged(awake);
        }
    }

    private void publish(TelemetryState st) {
        TelemetryState snap = st.copy();
        latestState = snap;
        listener.onUpdate(snap);
    }

    private void integrateSample(long nowMs, double dtSec, TelemetryState st) {
        double dMiles = (Math.max(0.0, st.speedMph) * dtSec) / 3600.0;
        double dGal = (st.engineRpm > 150.0f && st.mafGs > 0.01f)
                ? (st.mafGs * dtSec) / prefs.getAirGramsPerGallon()
                : 0.0;

        if (st.speedMph < 1.0f) st.instMpg = Float.NaN;
        else if (dGal <= 1e-9) st.instMpg = Float.POSITIVE_INFINITY;
        else st.instMpg = (float) Math.min(99.9, dMiles / dGal);

        long sec = nowMs / 1000L;
        int idx = (int) (sec % HISTORY_SECONDS);
        synchronized (statsLock) {
            if (slotEpochSec[idx] != sec) {
                slotEpochSec[idx] = sec;
                slotMiles[idx] = dMiles;
                slotGallons[idx] = dGal;
                slotSeconds[idx] = dtSec;
            } else {
                slotMiles[idx] += dMiles;
                slotGallons[idx] += dGal;
                slotSeconds[idx] += dtSec;
            }
            tripMiles += dMiles;
            tripGallons += dGal;
        }
    }

    private void fillRollingStats(TelemetryState st, long nowMs) {
        int winMin = prefs.getRollingMinutes();
        if (winMin != 5 && winMin != 15 && winMin != 30) winMin = 5;
        st.rollingMinutes = winMin;

        long nowSec = nowMs / 1000L;
        long winSec = winMin * 60L;
        long startSec = nowSec - winSec + 1L;
        double bucketWidth = (double) winSec / TelemetryState.GRAPH_BARS;

        double[] bMi = new double[TelemetryState.GRAPH_BARS];
        double[] bGal = new double[TelemetryState.GRAPH_BARS];
        double[] bSec = new double[TelemetryState.GRAPH_BARS];
        double sumMi = 0.0, sumGal = 0.0;

        synchronized (statsLock) {
            for (int i = 0; i < HISTORY_SECONDS; i++) {
                long s = slotEpochSec[i];
                if (s >= startSec && s <= nowSec) {
                    double m = slotMiles[i], g = slotGallons[i], dt = slotSeconds[i];
                    sumMi += m; sumGal += g;
                    int b = (int) ((s - startSec) / bucketWidth);
                    if (b < 0) b = 0;
                    if (b >= TelemetryState.GRAPH_BARS) b = TelemetryState.GRAPH_BARS - 1;
                    bMi[b] += m; bGal[b] += g; bSec[b] += dt;
                }
            }
            st.tripMiles = tripMiles;
            st.tripGallons = tripGallons;
            if (tripMiles < 0.02) st.tripMpg = Float.NaN;
            else if (tripGallons <= 1e-6) st.tripMpg = Float.POSITIVE_INFINITY;
            else st.tripMpg = (float) Math.min(99.9, tripMiles / tripGallons);
        }

        if (sumMi < 0.01) st.rollingMpg = Float.NaN;
        else if (sumGal <= 1e-6) st.rollingMpg = Float.POSITIVE_INFINITY;
        else st.rollingMpg = (float) Math.min(99.9, sumMi / sumGal);

        int filled = 0;
        for (int b = 0; b < TelemetryState.GRAPH_BARS; b++) {
            if (bSec[b] < 1.0 || bMi[b] < 0.002) st.mpgGraph[b] = Float.NaN;
            else if (bGal[b] <= 1e-6) { st.mpgGraph[b] = 50.0f; filled++; }
            else { st.mpgGraph[b] = (float) Math.min(50.0, bMi[b] / bGal[b]); filled++; }
        }
        st.mpgGraphCount = filled;
    }

    private void runDemoLoop() {
        resetTrip();
        TelemetryState st = new TelemetryState();
        st.connected = true;
        st.btLinkUp = true;
        st.ecuAwake = true;
        st.demoMode = true;
        st.statusText = "DEMO";
        notifyAwakeIfChanged(true);

        long seedBaseMs = System.currentTimeMillis() - 300_000L;
        for (int s = 0; s < 300; s++) {
            computeDemoPoint(s * 0.06f, st);
            st.usableSoc = prefs.computeUsableSoc(st.rawSoc);
            st.packKw = (st.packVolts * st.packAmps) / 1000.0f;
            integrateSample(seedBaseMs + s * 1000L, 1.0, st);
        }

        float phase = 300 * 0.06f;
        long lastMs = System.currentTimeMillis();
        while (running) {
            long curMs = System.currentTimeMillis();
            double dt = Math.max(0.05, Math.min(1.0, (curMs - lastMs) / 1000.0));
            lastMs = curMs;

            computeDemoPoint(phase, st);
            st.usableSoc = prefs.computeUsableSoc(st.rawSoc);
            st.packKw = (st.packVolts * st.packAmps) / 1000.0f;
            integrateSample(curMs, dt, st);
            fillRollingStats(st, curMs);
            if (perfTracker != null) {
                perfTracker.onSample(curMs, st.speedMph, st.packKw, st.usableSoc, st.deltaModV, true);
                st.zeroToSixtyStatus = perfTracker.getStatusLabel();
                st.lastZeroToSixtySec = perfTracker.getLastRunSec();
            }
            if (healthMonitor != null) healthMonitor.evaluate(st, curMs);
            applyStickCache(st);
            publish(st);

            phase += (float) (dt * 0.14);
            sleepInterruptible(180);
        }
    }

    private static void computeDemoPoint(float t, TelemetryState st) {
        float cyc = (float) (t % (Math.PI * 2.0));
        if (cyc < 1.6f) {
            st.speedMph = 28.0f + 8.0f * (float) Math.sin(cyc * 1.8f);
            st.engineRpm = 0.0f;
            st.mafGs = 0.0f;
            st.packAmps = -22.0f - 10.0f * (float) Math.sin(cyc * 2.0f);
            st.rawSoc = 53.5f - (cyc * 4.2f);
        } else if (cyc < 3.4f) {
            float u = (cyc - 1.6f) / 1.8f;
            st.speedMph = 36.0f + 30.0f * u;
            st.engineRpm = 2150.0f + 1350.0f * (float) Math.sin(u * Math.PI);
            st.mafGs = 17.5f + 22.0f * (float) Math.sin(u * Math.PI);
            st.packAmps = (u < 0.5f) ? -19.0f : 11.0f;
            st.rawSoc = 46.8f - 4.8f * (float) Math.sin(u * Math.PI * 0.7f);
        } else if (cyc < 4.9f) {
            float u = (cyc - 3.4f) / 1.5f;
            st.speedMph = 63.0f + 2.0f * (float) Math.sin(u * 4.0f);
            st.engineRpm = 2350.0f;
            st.mafGs = 22.0f + 3.0f * (float) Math.cos(u * 3.0f);
            st.packAmps = 6.5f;
            st.rawSoc = 43.5f + 6.5f * u;
        } else {
            float u = (cyc - 4.9f) / ((float) (Math.PI * 2.0) - 4.9f);
            st.speedMph = Math.max(0.0f, 62.0f * (1.0f - u));
            st.engineRpm = 0.0f;
            st.mafGs = 0.0f;
            st.packAmps = (st.speedMph > 4.0f) ? (44.0f * (1.0f - 0.5f * u)) : -1.2f;
            st.rawSoc = 50.0f + 5.5f * u;
        }
        st.packVolts = 324.0f + (st.rawSoc - 40.0f) * 1.4f + st.packAmps * 0.35f;
        st.deltaModV = 0.09f + Math.abs(st.packAmps) * 0.0022f;
        st.battTempF = 74.0f;
        st.battTempMaxF = 77.2f;
        st.battTempMinF = 71.8f;
        st.mecsTempF = 98.5f + 4.0f * (float) Math.sin(t * 0.3f);
        st.mg2TempF = 118.0f + 8.0f * (float) Math.sin(t * 0.4f);
        st.mg1TempF = 109.0f + 5.0f * (float) Math.cos(t * 0.3f);
        st.ectF = 192.0f;
        st.ltftPct = 1.6f;
        st.batt12V = 14.18f;
    }

    // ==================== ELM327 LOW-LEVEL TRANSPORT ====================
    private void initElm(Transport tr) throws IOException {
        sendCmd(tr, "ATZ", 2000);
        for (String cmd : new String[]{"ATE0", "ATL0", "ATS0", "ATH1", "ATAL", "ATCAF1", "ATAT1", "ATSP6"}) {
            sendCmd(tr, cmd, 800);
        }
    }

    private int[] queryMode22(Transport tr, String modeAndPid) throws IOException {
        if (modeAndPid == null || modeAndPid.length() < 4) return null;
        String prefix = "62" + modeAndPid.substring(2).toUpperCase(Locale.US);
        return queryGeneric(tr, modeAndPid.toUpperCase(Locale.US), prefix);
    }

    private int[] queryGeneric(Transport tr, String req, String expectedPrefix) throws IOException {
        String resp = sendCmd(tr, req, 1200);
        if (resp.isEmpty() || resp.contains("NO DATA") || resp.contains("ERROR") || resp.contains("?")
                || resp.contains("UNABLE")) {
            return null;
        }
        return parseIsoTpPayload(resp, expectedPrefix);
    }

    private String queryVin(Transport tr) throws IOException {
        String resp = sendCmd(tr, "0902", 2000);
        if (resp.isEmpty() || resp.contains("NO DATA") || resp.contains("ERROR")
                || resp.contains("?") || resp.contains("UNABLE")) {
            return null;
        }
        int[] bytes = parseIsoTpPayload(resp, "4902");
        if (bytes == null || bytes.length < 17) return null;
        StringBuilder sb = new StringBuilder(17);
        int start = (bytes.length >= 18 && bytes[0] < 0x20) ? 1 : 0;
        for (int i = start; i < bytes.length && sb.length() < 17; i++) {
            int b = bytes[i] & 0xFF;
            if ((b >= '0' && b <= '9') || (b >= 'A' && b <= 'Z')) {
                sb.append((char) b);
            } else if (b >= 'a' && b <= 'z') {
                sb.append((char) (b - 32));
            }
        }
        String norm = VinDecoder.normalizeVin(sb.toString());
        return norm.length() == 17 ? norm : null;
    }

    private float queryElmVoltage(Transport tr) throws IOException {
        String resp = sendCmd(tr, "ATRV", 800);
        if (resp.isEmpty()) return Float.NaN;
        String num = resp.replaceAll("[^0-9.]", "");
        if (num.isEmpty()) return Float.NaN;
        try {
            float v = Float.parseFloat(num);
            return (v >= 6.0f && v <= 18.0f) ? v : Float.NaN;
        } catch (NumberFormatException e) { return Float.NaN; }
    }

    static int[] parseIsoTpPayload(String rawResponse, String expectedPrefix) {
        String[] lines = rawResponse.replace('\r', '\n').split("\n");
        StringBuilder assembled = new StringBuilder();
        boolean multi = false;

        for (String rawLine : lines) {
            String hex = rawLine.replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.US);
            if (hex.length() < 6) continue;
            String data = (hex.length() % 2 == 1) ? hex.substring(3) : hex;
            if (!multi && data.startsWith("1") && data.length() >= 6) {
                multi = true;
                assembled.append(data.substring(4));
            } else if (multi && data.startsWith("2") && data.length() >= 4) {
                assembled.append(data.substring(2));
            } else if (!multi) {
                String candidate = (data.startsWith("0") && data.length() >= 4) ? data.substring(2) : data;
                if (candidate.contains(expectedPrefix)) {
                    assembled.setLength(0);
                    assembled.append(candidate);
                    break;
                }
                if (data.contains(expectedPrefix)) {
                    assembled.setLength(0);
                    assembled.append(data);
                    break;
                }
            }
        }

        String joined = assembled.toString();
        int idx = joined.indexOf(expectedPrefix);
        if (idx < 0) return null;
        String payloadHex = joined.substring(idx + expectedPrefix.length());
        int pairs = payloadHex.length() / 2;
        int[] out = new int[pairs];
        for (int i = 0; i < pairs; i++) {
            out[i] = Integer.parseInt(payloadHex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private String sendCmd(Transport tr, String cmd, int timeoutMs) throws IOException {
        tr.out.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
        tr.out.flush();
        long deadline = System.currentTimeMillis() + timeoutMs;
        StringBuilder sb = new StringBuilder();
        byte[] buf = new byte[512];
        while (System.currentTimeMillis() < deadline) {
            if (tr.in.available() > 0) {
                int n = tr.in.read(buf);
                if (n <= 0) break;
                String chunk = new String(buf, 0, n, StandardCharsets.US_ASCII);
                sb.append(chunk);
                if (chunk.indexOf('>') >= 0) break;
            } else {
                try { Thread.sleep(8); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
        return sb.toString().replace(">", "").trim().toUpperCase(Locale.US);
    }

    @SuppressLint("MissingPermission")
    private Transport openTransport() throws IOException {
        if (HudPrefs.MODE_TCP.equals(prefs.getMode())) {
            Socket sock = new Socket();
            sock.connect(new InetSocketAddress(prefs.getTcpHost(), prefs.getTcpPort()), 4000);
            sock.setTcpNoDelay(true);
            return new Transport(sock.getInputStream(), sock.getOutputStream(), sock::close);
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) throw new IOException("Bluetooth off");
        BluetoothDevice dev = resolveObdDevice(adapter, prefs.getBtAddress());
        if (dev == null) throw new IOException("Pair OBD2 Adapter");
        try { adapter.cancelDiscovery(); } catch (Exception ignored) {}
        BluetoothSocket sock = connectWithFallbacks(dev);
        return new Transport(sock.getInputStream(), sock.getOutputStream(), sock::close);
    }

    @SuppressLint("MissingPermission")
    private static BluetoothDevice resolveObdDevice(BluetoothAdapter adapter, String savedAddr) {
        if (savedAddr != null && !savedAddr.isEmpty()) {
            try { return adapter.getRemoteDevice(savedAddr); } catch (IllegalArgumentException ignored) {}
        }
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded == null || bonded.isEmpty()) return null;
        String[] keywords = {"VLINK", "VGATE", "OBD", "ELM", "VEEPEAK", "CARISTA", "KONNWEI", "STN", "FORSCAN", "BAFX"};
        for (BluetoothDevice d : bonded) {
            String n = d.getName() != null ? d.getName().toUpperCase(Locale.US) : "";
            for (String kw : keywords) if (n.contains(kw)) return d;
        }
        return null;
    }

    @SuppressLint("MissingPermission")
    private static BluetoothSocket connectWithFallbacks(BluetoothDevice dev) throws IOException {
        IOException lastErr = null;
        try { BluetoothSocket s = dev.createRfcommSocketToServiceRecord(SPP_UUID); s.connect(); return s; } catch (IOException e) { lastErr = e; }
        try { BluetoothSocket s = dev.createInsecureRfcommSocketToServiceRecord(SPP_UUID); s.connect(); return s; } catch (IOException e) { lastErr = e; }
        try {
            Method m = dev.getClass().getMethod("createRfcommSocket", int.class);
            BluetoothSocket s = (BluetoothSocket) m.invoke(dev, 1);
            if (s != null) { s.connect(); return s; }
        } catch (Exception e) {
            lastErr = (e instanceof IOException) ? (IOException) e : new IOException("RFCOMM ch1 failed");
        }
        throw lastErr != null ? lastErr : new IOException("BT connect failed");
    }

    private static String shortErr(Exception ex) {
        String m = ex.getMessage();
        if (m == null || m.isEmpty()) return ex.getClass().getSimpleName();
        return m.length() > 26 ? m.substring(0, 26) : m;
    }

    private interface Closer { void close() throws IOException; }
    private static final class Transport implements AutoCloseable {
        final InputStream in; final OutputStream out; private final Closer closer;
        Transport(InputStream in, OutputStream out, Closer closer) { this.in = in; this.out = out; this.closer = closer; }
        @Override public void close() throws IOException { closer.close(); }
    }
}
