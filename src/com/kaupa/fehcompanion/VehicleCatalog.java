package com.kaupa.fehcompanion;

/**
 * Factory Escape Hybrid paint colors, 6 wheel options, and verified rim coordinates
 * for the transparent mildly-cartoonized Gen 1 (05-07) & Gen 2 (08-12) models.
 */
public final class VehicleCatalog {
    public static final class PaintOption {
        public final String id;
        public final String label;
        public final String hex;

        PaintOption(String id, String label, String hex) {
            this.id = id; this.label = label; this.hex = hex;
        }
    }

    public static final class WheelOption {
        public final String id;
        public final String label;

        WheelOption(String id, String label) {
            this.id = id; this.label = label;
        }
    }

    public static final PaintOption[] PAINTS = {
            new PaintOption("silver", "Silver Metallic", "#cfd6df"),
            new PaintOption("black",  "Tuxedo Black",    "#222730"),
            new PaintOption("white",  "Oxford White",    "#f3f6fa"),
            new PaintOption("grey",   "Sterling Grey",   "#6b7582"),
            new PaintOption("red",    "Redfire Red",     "#b81d2c"),
            new PaintOption("green",  "Kiwi Green",      "#6f9f4b"),
            new PaintOption("blue",   "Blue Flame",      "#1c63c9"),
            new PaintOption("gold",   "Pueblo Gold",     "#c4a672"),
    };

    public static final WheelOption[] WHEELS = {
            new WheelOption("oem",      "OEM 5-Spoke"),
            new WheelOption("black5",   "Black 5-Spoke"),
            new WheelOption("gunmetal", "Gunmetal Split"),
            new WheelOption("bbs",      "Silver BBS Mesh"),
            new WheelOption("bronze",   "Bronze Rally"),
            new WheelOption("steelie",  "Winter Steelies"),
    };

    /** Exact normalized rim face ellipses [cx, cy, rx, ry] for 1120x630 models. */
    public static final float[][] GEN1_RIMS = {
            {0.4700f, 0.7340f, 0.0365f, 0.0880f},
            {0.8165f, 0.6635f, 0.0255f, 0.0720f},
    };
    public static final float[][] GEN2_RIMS = {
            {0.5335f, 0.7355f, 0.0355f, 0.0910f},
            {0.8130f, 0.6745f, 0.0245f, 0.0720f},
    };

    public static PaintOption findPaint(String id) {
        if (id != null) {
            for (PaintOption p : PAINTS) if (p.id.equalsIgnoreCase(id)) return p;
        }
        return PAINTS[0];
    }

    public static WheelOption findWheel(String id) {
        if (id != null) {
            for (WheelOption w : WHEELS) if (w.id.equalsIgnoreCase(id)) return w;
        }
        return WHEELS[0];
    }
}
