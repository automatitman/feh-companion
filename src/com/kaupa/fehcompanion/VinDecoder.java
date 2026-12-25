package com.kaupa.fehcompanion;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Offline Ford Escape Hybrid (and Mariner / Tribute Hybrid) VIN & Door-Jamb EXT PNT Code Decoder.
 *
 * - 17-character VIN (read automatically over OBD-II Mode 09 02 or entered manually) deterministically
 *   identifies Model Year, Generation (Gen 1 2005-2007 vs Gen 2 2008-2012), Drivetrain (FWD vs 4WD),
 *   Trim, and Engine (2.3L vs 2.5L Atkinson Hybrid).
 * - Ford does NOT encode exterior paint color inside the 17-character VIN; it is stamped on the
 *   driver-side B-pillar door jamb sticker next to "EXT PNT" (2-character code such as YN, UX, UH,
 *   YZ, UJ, G2, NZ, SZ, G3). This decoder maps 30+ factory Ford codes directly to the app's complete
 *   studio models.
 */
public final class VinDecoder {

    public static final class VinInfo {
        public boolean valid;
        public String vin = "";
        public int year = 0;
        public String generation = HudPrefs.GEN_1;
        public String makeModel = "Ford Escape Hybrid";
        public String drivetrain = "4WD";
        public String engine = "2.3L Atkinson Hybrid";
        public boolean isHybrid = true;
        public String summary = "";
    }

    public static final class PaintMatch {
        public final String extCode;
        public final String fordName;
        public final String presetId;

        PaintMatch(String extCode, String fordName, String presetId) {
            this.extCode = extCode;
            this.fordName = fordName;
            this.presetId = presetId;
        }
    }

    private static final Map<String, PaintMatch> PAINT_CODES = new HashMap<>();

    static {
        // Silver Metallic
        putPaint("YN", "Silver Metallic", "silver");
        putPaint("UX", "Ingot Silver Metallic", "silver");
        putPaint("TL", "Satin Silver Metallic", "silver");
        putPaint("JP", "Silver Birch Metallic", "silver");
        putPaint("TS", "Silver Frost Metallic", "silver");

        // Tuxedo Black / Ebony
        putPaint("UH", "Tuxedo Black Metallic", "black");
        putPaint("UA", "Ebony Black", "black");

        // Oxford White / White Suede / Platinum
        putPaint("YZ", "Oxford White", "white");
        putPaint("Z1", "Oxford White", "white");
        putPaint("UG", "White Platinum / Suede", "white");
        putPaint("WS", "White Suede", "white");
        putPaint("WT", "Performance White", "white");

        // Sterling Grey / Charcoal / Dark Shadow
        putPaint("UJ", "Sterling Grey Metallic", "grey");
        putPaint("CX", "Dark Shadow Grey", "grey");
        putPaint("TK", "Mineral Grey Metallic", "grey");
        putPaint("T7", "Charcoal Beige / Grey", "grey");
        putPaint("U3", "Vapor Silver / Grey", "grey");

        // Redfire Red / Torch / Candy / Toreador
        putPaint("G2", "Redfire Pearl Metallic", "red");
        putPaint("D3", "Torch Red", "red");
        putPaint("RZ", "Red Candy Metallic", "red");
        putPaint("FL", "Toreador Red Metallic", "red");
        putPaint("E9", "Laser Red Metallic", "red");
        putPaint("PQ", "Race Red", "red");
        putPaint("U6", "Sangria Red Metallic", "red");

        // Kiwi Green / Sage / Forest / Amazon
        putPaint("NZ", "Kiwi Green Metallic", "green");
        putPaint("D4", "Moss / Sage Green", "green");
        putPaint("GG", "Forest Green Metallic", "green");
        putPaint("SU", "Amazon Green Metallic", "green");
        putPaint("FW", "Light Sage Metallic", "green");
        putPaint("FA", "Green Metallic", "green");
        putPaint("P5", "Lime Squeeze / Green", "green");

        // Blue Flame / Sonic / Kona / Ice / Steel Blue
        putPaint("SZ", "Blue Flame Metallic", "blue");
        putPaint("SN", "Sonic Blue Pearl", "blue");
        putPaint("K1", "Kona Blue Metallic", "blue");
        putPaint("JV", "Light Ice Blue Metallic", "blue");
        putPaint("LK", "Dark Blue Pearl", "blue");
        putPaint("DX", "Dark Blue Metallic", "blue");
        putPaint("B6", "Vista Blue Metallic", "blue");
        putPaint("KM", "Steel Blue Metallic", "blue");
        putPaint("N1", "Blue Jeans Metallic", "blue");
        putPaint("L2", "True Blue Metallic", "blue");

        // Pueblo Gold / Gold Leaf / Arizona Beige / Sand
        putPaint("G3", "Pueblo Gold Metallic", "gold");
        putPaint("B7", "Gold Leaf Metallic", "gold");
        putPaint("AQ", "Arizona Beige Metallic", "gold");
        putPaint("BA", "Cashmere / Sand Metallic", "gold");
        putPaint("HG", "Smokestone Metallic", "gold");
        putPaint("T8", "Tungsten / Champagne", "gold");
        putPaint("BG", "Gold Ash Metallic", "gold");
    }

    private static void putPaint(String code, String name, String presetId) {
        PAINT_CODES.put(code.toUpperCase(Locale.US), new PaintMatch(code.toUpperCase(Locale.US), name, presetId));
    }

    public static String normalizeVin(String raw) {
        if (raw == null) return "";
        return raw.toUpperCase(Locale.US).replaceAll("[^A-HJ-NPR-Z0-9]", "");
    }

    public static VinInfo decodeVin(String rawVin) {
        VinInfo info = new VinInfo();
        String vin = normalizeVin(rawVin);
        info.vin = vin;
        if (vin.length() != 17) {
            info.valid = false;
            info.summary = vin.isEmpty() ? "No VIN entered" : "VIN must be 17 characters (no I, O, Q)";
            return info;
        }
        info.valid = true;

        // 1. Model Year (Position 10, index 9)
        char yChar = vin.charAt(9);
        info.year = decodeYearChar(yChar);

        // 2. Generation (Gen 1: 2005-2007, Gen 2: 2008-2012)
        if (info.year >= 2008 && info.year <= 2012) {
            info.generation = HudPrefs.GEN_2;
        } else if (info.year >= 2005 && info.year <= 2007) {
            info.generation = HudPrefs.GEN_1;
        } else {
            info.generation = (info.year >= 2008) ? HudPrefs.GEN_2 : HudPrefs.GEN_1;
        }

        // 3. Make / Corporate Twin (Positions 1-3, index 0..2)
        String wmi = vin.substring(0, 3);
        String baseName = "Ford Escape";
        if (wmi.startsWith("4M2") || wmi.startsWith("2M2")) {
            baseName = "Mercury Mariner";
        } else if (wmi.startsWith("4F2")) {
            baseName = "Mazda Tribute";
        }

        // 4. VDS Line / Series / Body / Drivetrain (Positions 5-7, index 4..6)
        String vds = vin.substring(4, 7);
        String trim = "Hybrid";
        if ("U95".equals(vds) || "U49".equals(vds) || "U29".equals(vds)) {
            info.drivetrain = "FWD";
            info.isHybrid = true;
        } else if ("U96".equals(vds) || "U59".equals(vds) || "U39".equals(vds)) {
            info.drivetrain = "4WD";
            info.isHybrid = true;
        } else if ("U4K".equals(vds) || "U4D".equals(vds)) {
            info.drivetrain = "FWD";
            trim = "Hybrid Limited";
            info.isHybrid = true;
        } else if ("U5K".equals(vds) || "U5D".equals(vds)) {
            info.drivetrain = "4WD";
            trim = "Hybrid Limited";
            info.isHybrid = true;
        } else {
            // Heuristic fallback for Escape VDS: U5x/U96/U3x = 4WD, U4x/U95/U2x = FWD
            char drv = vds.charAt(1);
            info.drivetrain = (drv == '5' || drv == '3' || vds.endsWith("6")) ? "4WD" : "FWD";
        }

        // 5. Engine Code (Position 8, index 7)
        char eng = vin.charAt(7);
        if (eng == '3') {
            info.engine = "2.5L Atkinson Hybrid";
            info.isHybrid = true;
            if (info.year == 0) info.generation = HudPrefs.GEN_2;
        } else if (eng == 'H') {
            info.engine = "2.3L Atkinson Hybrid";
            info.isHybrid = true;
        } else if (eng == '7') {
            info.engine = "2.5L I4";
            info.isHybrid = false;
            trim = "";
        } else if (eng == 'G' || eng == '1') {
            info.engine = "3.0L V6";
            info.isHybrid = false;
            trim = "";
        } else {
            info.engine = (HudPrefs.GEN_2.equals(info.generation) && info.year >= 2009)
                    ? "2.5L Atkinson Hybrid" : "2.3L Atkinson Hybrid";
        }

        String yrPrefix = (info.year > 0) ? (info.year + " ") : "";
        info.makeModel = (yrPrefix + baseName + (trim.isEmpty() ? "" : (" " + trim))).trim();
        String genLabel = HudPrefs.GEN_2.equals(info.generation) ? "Gen 2 (08–12)" : "Gen 1 (05–07)";
        info.summary = info.makeModel + " " + info.drivetrain + " · " + genLabel + " · " + info.engine;
        return info;
    }

    private static int decodeYearChar(char c) {
        switch (c) {
            case '1': return 2001;
            case '2': return 2002;
            case '3': return 2003;
            case '4': return 2004;
            case '5': return 2005;
            case '6': return 2006;
            case '7': return 2007;
            case '8': return 2008;
            case '9': return 2009;
            case 'A': return 2010;
            case 'B': return 2011;
            case 'C': return 2012;
            case 'D': return 2013;
            case 'E': return 2014;
            default:  return 0;
        }
    }

    public static PaintMatch decodeDoorPaintCode(String rawCode) {
        if (rawCode == null) return null;
        String clean = rawCode.trim().toUpperCase(Locale.US).replaceAll("[^A-Z0-9]", "");
        if (clean.isEmpty()) return null;
        PaintMatch exact = PAINT_CODES.get(clean);
        if (exact != null) return exact;
        // Also accept typing a color keyword like "red", "blue", "kiwi", "gold", "black", "white", "grey", "silver"
        String low = rawCode.trim().toLowerCase(Locale.US);
        if (low.contains("silver") || low.contains("ingot")) return new PaintMatch(clean, "Silver Metallic", "silver");
        if (low.contains("black") || low.contains("ebony")) return new PaintMatch(clean, "Tuxedo Black", "black");
        if (low.contains("white") || low.contains("suede")) return new PaintMatch(clean, "Oxford White", "white");
        if (low.contains("grey") || low.contains("gray") || low.contains("charcoal")) return new PaintMatch(clean, "Sterling Grey", "grey");
        if (low.contains("red") || low.contains("crimson") || low.contains("candy")) return new PaintMatch(clean, "Redfire Red", "red");
        if (low.contains("green") || low.contains("kiwi") || low.contains("sage")) return new PaintMatch(clean, "Kiwi Green", "green");
        if (low.contains("blue") || low.contains("flame") || low.contains("kona")) return new PaintMatch(clean, "Blue Flame", "blue");
        if (low.contains("gold") || low.contains("pueblo") || low.contains("beige") || low.contains("tan")) return new PaintMatch(clean, "Pueblo Gold", "gold");
        return null;
    }

    /** Applies a decoded VIN to HudPrefs (Generation, Drivetrain, and optionally Vehicle Name). */
    public static VinInfo applyVinToPrefs(HudPrefs prefs, String rawVin, boolean forceName) {
        VinInfo info = decodeVin(rawVin);
        if (!info.valid) return info;
        prefs.setVin(info.vin);
        prefs.setGeneration(info.generation);
        prefs.setDrivetrain(info.drivetrain);
        String curName = prefs.getVehicleName();
        boolean isDefaultName = curName == null || curName.isEmpty()
                || "Ford Escape Hybrid".equalsIgnoreCase(curName.trim())
                || curName.matches("^20[01][0-9] (Ford Escape|Mercury Mariner|Mazda Tribute).*");
        if (forceName || isDefaultName) {
            prefs.setVehicleName(info.makeModel);
        }
        return info;
    }

    /** Applies a 2-character Ford door-jamb EXT PNT code to HudPrefs, selecting the matching studio model. */
    public static PaintMatch applyPaintCodeToPrefs(HudPrefs prefs, String rawCode) {
        PaintMatch m = decodeDoorPaintCode(rawCode);
        if (m == null) return null;
        VehicleCatalog.PaintOption opt = VehicleCatalog.findPaint(m.presetId);
        prefs.setExtPaintCode(m.extCode);
        prefs.setCarColorId(opt.id);
        prefs.setCarColorHex(opt.hex);
        prefs.setUsingCustomPhoto(false);
        return m;
    }
}
