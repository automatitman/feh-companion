package com.kaupa.fehcompanion;

/** Immutable-by-copy telemetry snapshot for Gen 1 & Gen 2 Ford Escape Hybrid. */
public final class TelemetryState {
    public static final int GRAPH_BARS = 15;

    public boolean connected = false;
    public boolean btLinkUp = false;
    public boolean ecuAwake = false;
    public boolean demoMode = false;
    public boolean bridgeClientActive = false;
    public boolean dtcScanActive = false;
    public boolean loggingActive = false;
    public String currentLogFile = "";
    public int logRowCount = 0;
    public String statusText = "Standby";
    public String activeBecmHdr = "745";
    public String vin = "";

    // Powertrain & Engine
    public float speedMph = 0.0f;
    public float engineRpm = 0.0f;
    public float mafGs = 0.0f;
    public float ectF = Float.NaN;
    public float ltftPct = Float.NaN;
    public float batt12V = Float.NaN;

    // 330V NiMH HV Battery (BECM)
    public float rawSoc = 49.0f;
    public float usableSoc = 52.5f;
    public float packVolts = 330.0f;
    public float packAmps = 0.0f;   // + = Regen/Charge, - = Assist/Discharge
    public float packKw = 0.0f;
    public float mxdAmps = Float.NaN;
    public float mxcAmps = Float.NaN;
    public float battTempF = Float.NaN;
    public float battTempMaxF = Float.NaN;
    public float battTempMinF = Float.NaN;
    public float battTempSpreadF = Float.NaN;
    public float deltaModV = Float.NaN;

    // MECS Pump & eCVT Traction Motors (TCM 7E1)
    public float mecsTempF = Float.NaN;
    public float peakMecsTempF = Float.NaN;
    public float mg2TempF = Float.NaN;
    public float mg1TempF = Float.NaN;

    // 25-Stick NiMH HV Pack Module Voltages (valid when stickScanValid == true)
    public static final int STICK_COUNT = 25;
    public final float[] stickVolts = new float[STICK_COUNT];
    public boolean stickScanValid = false;
    public boolean stickScanSimulated = false;
    public long stickScanTimeMs = 0L;
    public String stickScanNote = "Tap Scan 25 Sticks with ignition ON";

    // 12V Health & 0-60 Status (Dashboard only — never shown as driving HUD alert)
    public float minBatt12V = Float.NaN;
    public String batt12VStatus = "OK";
    public String mecsStatus = "OK";
    public String blendDoorStatus = "OK";
    public String zeroToSixtyStatus = "Stop to arm";
    public float lastZeroToSixtySec = Float.NaN;

    // Rolling & Trip MPG
    public float instMpg = Float.NaN;
    public float rollingMpg = Float.NaN;
    public float tripMpg = Float.NaN;
    public double tripMiles = 0.0;
    public double tripGallons = 0.0;
    public int rollingMinutes = 5;
    public final float[] mpgGraph = new float[GRAPH_BARS];
    public int mpgGraphCount = 0;

    public TelemetryState() {
        for (int i = 0; i < GRAPH_BARS; i++) mpgGraph[i] = Float.NaN;
        for (int i = 0; i < STICK_COUNT; i++) stickVolts[i] = Float.NaN;
    }

    public boolean isEvMode() { return engineRpm < 150.0f; }

    public boolean shouldScreenStayAwake() {
        return demoMode || (connected && ecuAwake) || bridgeClientActive || dtcScanActive;
    }

    public TelemetryState copy() {
        TelemetryState c = new TelemetryState();
        c.connected = connected;
        c.btLinkUp = btLinkUp;
        c.ecuAwake = ecuAwake;
        c.demoMode = demoMode;
        c.bridgeClientActive = bridgeClientActive;
        c.dtcScanActive = dtcScanActive;
        c.loggingActive = loggingActive;
        c.currentLogFile = currentLogFile;
        c.logRowCount = logRowCount;
        c.statusText = statusText;
        c.activeBecmHdr = activeBecmHdr;
        c.vin = vin;
        c.speedMph = speedMph;
        c.engineRpm = engineRpm;
        c.mafGs = mafGs;
        c.ectF = ectF;
        c.ltftPct = ltftPct;
        c.batt12V = batt12V;
        c.rawSoc = rawSoc;
        c.usableSoc = usableSoc;
        c.packVolts = packVolts;
        c.packAmps = packAmps;
        c.packKw = packKw;
        c.mxdAmps = mxdAmps;
        c.mxcAmps = mxcAmps;
        c.battTempF = battTempF;
        c.battTempMaxF = battTempMaxF;
        c.battTempMinF = battTempMinF;
        c.battTempSpreadF = battTempSpreadF;
        c.deltaModV = deltaModV;
        c.mecsTempF = mecsTempF;
        c.peakMecsTempF = peakMecsTempF;
        c.mg2TempF = mg2TempF;
        c.mg1TempF = mg1TempF;
        c.stickScanValid = stickScanValid;
        c.stickScanSimulated = stickScanSimulated;
        c.stickScanTimeMs = stickScanTimeMs;
        c.stickScanNote = stickScanNote;
        System.arraycopy(stickVolts, 0, c.stickVolts, 0, STICK_COUNT);
        c.minBatt12V = minBatt12V;
        c.batt12VStatus = batt12VStatus;
        c.mecsStatus = mecsStatus;
        c.blendDoorStatus = blendDoorStatus;
        c.zeroToSixtyStatus = zeroToSixtyStatus;
        c.lastZeroToSixtySec = lastZeroToSixtySec;
        c.instMpg = instMpg;
        c.rollingMpg = rollingMpg;
        c.tripMpg = tripMpg;
        c.tripMiles = tripMiles;
        c.tripGallons = tripGallons;
        c.rollingMinutes = rollingMinutes;
        c.mpgGraphCount = mpgGraphCount;
        System.arraycopy(mpgGraph, 0, c.mpgGraph, 0, GRAPH_BARS);
        return c;
    }
}
