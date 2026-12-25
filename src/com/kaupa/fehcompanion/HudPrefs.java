package com.kaupa.fehcompanion;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

/**
 * Persistent settings for FEH Companion (1st Gen 2005-2008 & 2nd Gen 2009-2012 Ford Escape Hybrid).
 */
public final class HudPrefs {
    public static final String MODE_BT = "bluetooth";
    public static final String MODE_TCP = "tcp";
    public static final String MODE_DEMO = "demo";

    public static final int MIRROR_HUD = 0;    // Vertical flip (scaleY = -1) for windshield reflection
    public static final int MIRROR_HORIZ = 1;  // Horizontal flip (scaleX = -1)
    public static final int MIRROR_NONE = 2;   // Upright dash mount / desk preview

    public static final String GEN_1 = "gen1"; // 2005-2008 Escape Hybrid (2.3L Atkinson, BECM 745)
    public static final String GEN_2 = "gen2"; // 2009-2012 Escape Hybrid (2.5L Atkinson, BECM 7E4/745)

    public static final String FUEL_E0 = "e0";   // Pure gasoline (14.70:1)
    public static final String FUEL_E10 = "e10"; // Standard US 10% ethanol (14.08:1)
    public static final String FUEL_E15 = "e15"; // Unleaded 88 / 15% ethanol (13.80:1)

    public static final String THEME_SAN_JUNIPERO = "sanjunipero";
    public static final String THEME_OEM_HYBRID = "oem";
    public static final String THEME_CARBON = "carbon";
    public static final String THEME_AMBER = "amber";

    public static final String[] HUD_COLOR_PRESETS = {
            "#34ff76", // Hybrid Green
            "#05f2ff", // Electric Cyan
            "#ff2ec4", // San Junipero Magenta
            "#b967ff", // Ultraviolet
            "#ffb829", // Cluster Amber
            "#f4f8ff", // Pure White
            "#ff3b5c", // Crimson Red
            "#66b3ff", // Ice Blue
    };

    public static final int BRIDGE_TCP_PORT = 35000;
    public static final int HTTP_PORT = 8088;

    private static final String FILE = "feh_companion_prefs";
    private final SharedPreferences sp;

    public HudPrefs(Context ctx) {
        this.sp = ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // --- Connection (Universal Bluetooth + Wi-Fi TCP + Demo) ---
    public String getMode() { return sp.getString("mode", MODE_BT); }
    public void setMode(String m) { sp.edit().putString("mode", m).apply(); }

    public String getBtAddress() { return sp.getString("bt_addr", ""); }
    public void setBtAddress(String a) { sp.edit().putString("bt_addr", a == null ? "" : a).apply(); }

    public String getBtName() { return sp.getString("bt_name", "Auto-Detect OBD2"); }
    public void setBtName(String n) { sp.edit().putString("bt_name", n == null ? "" : n).apply(); }

    public String getTcpHost() { return sp.getString("tcp_host", "192.168.0.10"); }
    public void setTcpHost(String h) { sp.edit().putString("tcp_host", h == null ? "192.168.0.10" : h.trim()).apply(); }

    public int getTcpPort() { return sp.getInt("tcp_port", 35000); }
    public void setTcpPort(int p) { sp.edit().putInt("tcp_port", Math.max(1, Math.min(65535, p))).apply(); }

    // --- HUD Display ---
    public int getMirrorMode() { return sp.getInt("mirror_mode", MIRROR_NONE); }
    public void setMirrorMode(int m) { sp.edit().putInt("mirror_mode", m).apply(); }

    public String getHudColorHex() { return sp.getString("hud_color", "#34ff76"); }
    public void setHudColorHex(String hex) {
        if (hex == null || hex.isEmpty()) return;
        String clean = hex.startsWith("#") ? hex : ("#" + hex);
        try {
            Color.parseColor(clean);
            sp.edit().putString("hud_color", clean.toLowerCase()).apply();
        } catch (IllegalArgumentException ignored) {}
    }

    public int getHudColorInt() {
        try { return Color.parseColor(getHudColorHex()); }
        catch (Exception e) { return Color.rgb(52, 255, 118); }
    }

    public void cycleHudColorPreset() {
        String cur = getHudColorHex();
        int next = 0;
        for (int i = 0; i < HUD_COLOR_PRESETS.length; i++) {
            if (HUD_COLOR_PRESETS[i].equalsIgnoreCase(cur)) {
                next = (i + 1) % HUD_COLOR_PRESETS.length;
                break;
            }
        }
        setHudColorHex(HUD_COLOR_PRESETS[next]);
    }

    public float getBrightness() { return sp.getFloat("brightness", 1.0f); }
    public void setBrightness(float b) {
        sp.edit().putFloat("brightness", Math.max(0.20f, Math.min(1.0f, b))).apply();
    }

    public boolean isAutoBrightness() { return sp.getBoolean("auto_brightness", true); }
    public void setAutoBrightness(boolean b) { sp.edit().putBoolean("auto_brightness", b).apply(); }

    public int getRollingMinutes() { return sp.getInt("rolling_min", 5); }
    public void setRollingMinutes(int m) { sp.edit().putInt("rolling_min", m).apply(); }

    public boolean isAutoSleep() { return sp.getBoolean("auto_sleep", true); }
    public void setAutoSleep(boolean b) { sp.edit().putBoolean("auto_sleep", b).apply(); }

    public boolean isLoggingEnabled() { return sp.getBoolean("logging_enabled", true); }
    public void setLoggingEnabled(boolean b) { sp.edit().putBoolean("logging_enabled", b).apply(); }

    public boolean isBridgeEnabled() { return sp.getBoolean("bridge_enabled", true); }
    public void setBridgeEnabled(boolean b) { sp.edit().putBoolean("bridge_enabled", b).apply(); }

    /** When enabled, logs raw TX/RX frames passing through :35000 (for sniffing BeltMinder / Rmode). */
    public boolean isBridgeSnifferEnabled() { return sp.getBoolean("bridge_sniffer", false); }
    public void setBridgeSnifferEnabled(boolean b) { sp.edit().putBoolean("bridge_sniffer", b).apply(); }

    // --- Vehicle Profile & Web Dashboard Personalization ---
    public String getGeneration() { return sp.getString("generation", GEN_1); }
    public void setGeneration(String g) {
        sp.edit().putString("generation", GEN_2.equals(g) ? GEN_2 : GEN_1).apply();
    }

    public String getCarColorId() { return sp.getString("car_color_id", "silver"); }
    public void setCarColorId(String id) { sp.edit().putString("car_color_id", id == null ? "silver" : id).apply(); }

    public String getCarColorHex() { return sp.getString("car_color_hex", "#cfd6df"); }
    public void setCarColorHex(String hex) {
        if (hex == null || hex.isEmpty()) return;
        String clean = hex.startsWith("#") ? hex : ("#" + hex);
        try {
            Color.parseColor(clean);
            sp.edit().putString("car_color_hex", clean.toLowerCase()).apply();
        } catch (IllegalArgumentException ignored) {}
    }

    public String getWheelStyle() { return sp.getString("wheel_style", "oem"); }
    public void setWheelStyle(String w) { sp.edit().putString("wheel_style", w == null ? "oem" : w).apply(); }

    public boolean isUsingCustomPhoto() { return sp.getBoolean("use_custom_photo", false); }
    public void setUsingCustomPhoto(boolean b) { sp.edit().putBoolean("use_custom_photo", b).apply(); }

    public long getCustomPhotoVersion() { return sp.getLong("custom_photo_ver", 0L); }
    public void bumpCustomPhotoVersion() { sp.edit().putLong("custom_photo_ver", System.currentTimeMillis()).apply(); }

    /** Auto-launch landscape OLED HUD when car wakes up via OBD2 (best OFF on daily phone, ON for dedicated dash phone). */
    public boolean isAutoLaunchHud() { return sp.getBoolean("auto_launch_hud", false); }
    public void setAutoLaunchHud(boolean b) { sp.edit().putBoolean("auto_launch_hud", b).apply(); }

    public String getDashTheme() { return sp.getString("dash_theme", THEME_SAN_JUNIPERO); }
    public void setDashTheme(String t) {
        if (THEME_OEM_HYBRID.equals(t) || THEME_CARBON.equals(t) || THEME_AMBER.equals(t) || THEME_SAN_JUNIPERO.equals(t)) {
            sp.edit().putString("dash_theme", t).apply();
        }
    }

    public String getVehicleName() { return sp.getString("vehicle_name", "Ford Escape Hybrid"); }
    public void setVehicleName(String s) { sp.edit().putString("vehicle_name", s == null ? "" : s).apply(); }

    public String getPlate() { return sp.getString("plate", ""); }
    public void setPlate(String s) { sp.edit().putString("plate", s == null ? "" : s).apply(); }

    public String getDrivetrain() { return sp.getString("drivetrain", "AWD"); }
    public void setDrivetrain(String s) { sp.edit().putString("drivetrain", s == null ? "AWD" : s).apply(); }

    public String getFuelBlend() { return sp.getString("fuel_blend", FUEL_E10); }
    public void setFuelBlend(String f) {
        if (FUEL_E0.equalsIgnoreCase(f)) sp.edit().putString("fuel_blend", FUEL_E0).apply();
        else if (FUEL_E15.equalsIgnoreCase(f)) sp.edit().putString("fuel_blend", FUEL_E15).apply();
        else sp.edit().putString("fuel_blend", FUEL_E10).apply();
    }

    /** Stoichiometric grams of air per US gallon for MAF-based MPG accuracy. */
    public double getAirGramsPerGallon() {
        String f = getFuelBlend();
        if (FUEL_E0.equals(f)) return 40498.5;  // 14.70:1 E0
        if (FUEL_E15.equals(f)) return 37750.0; // 13.80:1 E15 / Unleaded 88
        return 38500.0;                         // 14.08:1 E10 (default)
    }

    public String getVin() { return sp.getString("vin", ""); }
    public void setVin(String v) { sp.edit().putString("vin", v == null ? "" : v.trim().toUpperCase()).apply(); }

    public String getExtPaintCode() { return sp.getString("ext_paint_code", ""); }
    public void setExtPaintCode(String c) { sp.edit().putString("ext_paint_code", c == null ? "" : c.trim().toUpperCase()).apply(); }

    public boolean isAutoMatchVin() { return sp.getBoolean("auto_match_vin", true); }
    public void setAutoMatchVin(boolean b) { sp.edit().putBoolean("auto_match_vin", b).apply(); }

    // --- HV Battery SoC Mapping ---
    public float getSocMinRaw() { return sp.getFloat("soc_min_raw", 40.0f); }
    public float getSocMaxRaw() { return sp.getFloat("soc_max_raw", 58.0f); }

    public float computeUsableSoc(float rawSoc) {
        float lo = getSocMinRaw();
        float hi = getSocMaxRaw();
        if (hi <= lo + 0.5f) hi = lo + 18.0f;
        float pct = 5.0f + 95.0f * (rawSoc - lo) / (hi - lo);
        return Math.max(0.0f, Math.min(100.0f, pct));
    }

    // --- Odometer & Oil Maintenance (On-Device) ---
    public double getOdoBaseMiles() { return Double.longBitsToDouble(sp.getLong("odo_base_bits", Double.doubleToLongBits(0.0))); }
    public double getOdoAnchorLoggedMiles() { return Double.longBitsToDouble(sp.getLong("odo_anchor_logged_bits", Double.doubleToLongBits(0.0))); }
    public void setOdometerAnchor(double currentOdo, double totalLoggedMiles) {
        sp.edit()
                .putLong("odo_base_bits", Double.doubleToLongBits(currentOdo))
                .putLong("odo_anchor_logged_bits", Double.doubleToLongBits(totalLoggedMiles))
                .apply();
    }

    public double getLastOilMiles() { return Double.longBitsToDouble(sp.getLong("last_oil_mi_bits", Double.doubleToLongBits(0.0))); }
    public void setLastOilMiles(double mi) { sp.edit().putLong("last_oil_mi_bits", Double.doubleToLongBits(mi)).apply(); }

    public String getLastOilDate() { return sp.getString("last_oil_date", ""); }
    public void setLastOilDate(String d) { sp.edit().putString("last_oil_date", d == null ? "" : d).apply(); }

    public int getOilIntervalMiles() { return sp.getInt("oil_int_mi", 6214); }
    public void setOilIntervalMiles(int mi) { sp.edit().putInt("oil_int_mi", Math.max(1000, Math.min(15000, mi))).apply(); }

    // --- Optional Separate-Device Push URL for 12V Battery Warnings (e.g. https://ntfy.sh/my-escape) ---
    public String getAlertPushUrl() { return sp.getString("alert_push_url", ""); }
    public void setAlertPushUrl(String url) { sp.edit().putString("alert_push_url", url == null ? "" : url.trim()).apply(); }

    public long getLast12vPushEpochMs() { return sp.getLong("last_12v_push_ms", 0L); }
    public void setLast12vPushEpochMs(long ms) { sp.edit().putLong("last_12v_push_ms", ms).apply(); }
}
