package com.kaupa.fehcompanion;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Decodes 2-byte OBD-II / Ford UDS trouble codes (P/C/B/U) with a curated
 * 1st & 2nd Gen Ford Escape Hybrid (2005-2012) description dictionary.
 */
public final class DtcDecoder {
    private static final Map<String, String> DESC = new HashMap<>();

    static {
        // Hybrid Battery / BECM / MECS / eCVT
        DESC.put("P0A0D", "High Voltage System Interlock Circuit High (Service Plug)");
        DESC.put("P0A1F", "Battery Energy Control Module (BECM) Internal Fault");
        DESC.put("P0A78", "Drive Motor A Inverter Performance");
        DESC.put("P0A7A", "Generator Inverter Performance");
        DESC.put("P0A7F", "Hybrid Battery Pack Deterioration");
        DESC.put("P0A80", "Replace Hybrid Battery Pack (High Module Voltage Spread)");
        DESC.put("P0A81", "Hybrid Battery Pack Cooling Fan 1 Control Circuit");
        DESC.put("P0A82", "Hybrid Battery Pack Cooling Fan 1 Performance / Stuck Off");
        DESC.put("P0A94", "DC/DC Converter Performance");
        DESC.put("P0A95", "High Voltage Fuse Blown");
        DESC.put("P0A9B", "Hybrid Battery Temperature Sensor A Circuit");
        DESC.put("P0AA6", "Hybrid Battery Voltage System Isolation Fault");
        DESC.put("P0AC0", "Hybrid Battery Pack Current Sensor A Circuit");
        DESC.put("P1A0C", "Hybrid Powertrain Control Module — Engine Disabled");
        DESC.put("P1A0D", "Hybrid Powertrain Control Module — Generator Disabled");
        DESC.put("P1A0E", "Hybrid Powertrain Control Module — Motor Disabled");
        DESC.put("P1A10", "Hybrid Powertrain Control Module — Battery Disabled");
        DESC.put("P1A14", "Transmission / eCVT Park Lock Control");
        DESC.put("P0A00", "MECS Motor Electronics Coolant Temp Sensor Circuit");
        DESC.put("P0A01", "MECS Motor Electronics Coolant Temp Range/Performance");
        DESC.put("P1A09", "Motor Electronics Cooling System (MECS) Pump Performance");

        // Engine / Fuel / Emissions (2.3L & 2.5L Atkinson)
        DESC.put("P0128", "Coolant Thermostat Below Regulating Temperature");
        DESC.put("P0135", "O2 Sensor Heater Circuit (Bank 1 Sensor 1)");
        DESC.put("P0141", "O2 Sensor Heater Circuit (Bank 1 Sensor 2)");
        DESC.put("P0171", "System Too Lean (Bank 1 — check PCV/intake vacuum hoses)");
        DESC.put("P0172", "System Too Rich (Bank 1)");
        DESC.put("P0300", "Random/Multiple Cylinder Misfire Detected");
        DESC.put("P0301", "Cylinder 1 Misfire Detected");
        DESC.put("P0302", "Cylinder 2 Misfire Detected");
        DESC.put("P0303", "Cylinder 3 Misfire Detected");
        DESC.put("P0304", "Cylinder 4 Misfire Detected");
        DESC.put("P0401", "EGR Flow Insufficient");
        DESC.put("P0420", "Catalyst System Efficiency Below Threshold (Bank 1)");
        DESC.put("P0442", "EVAP System Small Leak Detected");
        DESC.put("P0455", "EVAP System Large Leak Detected");
        DESC.put("P0456", "EVAP System Very Small Leak Detected");
        DESC.put("P0457", "EVAP Leak Detected — Fuel Cap Loose/Off");
        DESC.put("P0562", "System Voltage Low (12V Battery / DC-DC)");
        DESC.put("P0563", "System Voltage High (12V DC-DC)");
        DESC.put("P2195", "O2 Sensor Signal Biased/Stuck Lean (Bank 1 Sensor 1)");
        DESC.put("P2196", "O2 Sensor Signal Biased/Stuck Rich (Bank 1 Sensor 1)");

        // ABS / Regenerative Brakes (very common on 05-12 FEH!)
        DESC.put("C1233", "Left Front Wheel Speed Sensor / Tone Ring Missing Signal");
        DESC.put("C1234", "Right Front Wheel Speed Sensor / Tone Ring Missing Signal");
        DESC.put("C1235", "Right Rear Wheel Speed Sensor / Tone Ring Missing Signal");
        DESC.put("C1236", "Left Rear Wheel Speed Sensor / Tone Ring Missing Signal");
        DESC.put("C1288", "Pressure Transducer Main/Primary Input Circuit Failure");
        DESC.put("C1470", "Traction Control / Brake Hydraulic Control Unit Fault");
        DESC.put("C1480", "ABS/Regen Hydraulic Control Unit Valve/Pump Fault");
        DESC.put("C1998", "Module Calibration Not Complete");

        // Restraints / Airbag (RCM) & Body (GEM/SJB/IC)
        DESC.put("B1869", "Airbag Warning Indicator Lamp Circuit Open");
        DESC.put("B1870", "Airbag Warning Indicator Lamp Circuit Short to Battery");
        DESC.put("B1884", "Passenger Airbag Deactivation (PAD) Lamp Fault");
        DESC.put("B2290", "Occupant Classification System (OCS) Fault (Passenger Seat)");
        DESC.put("B2292", "Restraint System — Safety Belt Pretensioner Fault");
        DESC.put("B2296", "Restraint System — Impact Sensor Fault");
        DESC.put("B1318", "Battery Voltage Low (12V Module Power)");
        DESC.put("B1600", "PATS Ignition Key Transponder Signal Not Received");

        // CAN Network
        DESC.put("U0100", "Lost Communication with ECM/PCM");
        DESC.put("U0101", "Lost Communication with TCM/eCVT");
        DESC.put("U0111", "Lost Communication with BECM (HV Battery Module)");
        DESC.put("U0121", "Lost Communication with ABS Module");
        DESC.put("U0140", "Lost Communication with Body Control Module (GEM/SJB)");
        DESC.put("U0155", "Lost Communication with Instrument Cluster (IC)");
        DESC.put("U1900", "CAN Communication Bus Fault — Receive Error");
        DESC.put("U2023", "Fault Received From External Node");
    }

    /** Decode 2 raw DTC bytes (e.g. 0x0A, 0x80 -> "P0A80"). Returns null for 0000 padding. */
    public static String decodeBytes(int b1, int b2) {
        if ((b1 & 0xFF) == 0 && (b2 & 0xFF) == 0) return null;
        char prefix;
        switch ((b1 >> 6) & 0x03) {
            case 0: prefix = 'P'; break;
            case 1: prefix = 'C'; break;
            case 2: prefix = 'B'; break;
            default: prefix = 'U'; break;
        }
        int d1 = (b1 >> 4) & 0x03;
        int d2 = b1 & 0x0F;
        int d3 = (b2 >> 4) & 0x0F;
        int d4 = b2 & 0x0F;
        return String.format(Locale.US, "%c%d%X%X%X", prefix, d1, d2, d3, d4);
    }

    public static String describe(String code) {
        if (code == null) return "";
        String key = code.trim().toUpperCase(Locale.US);
        String d = DESC.get(key);
        if (d != null) return d;
        if (key.startsWith("P0A") || key.startsWith("P1A")) return "Ford Hybrid Powertrain / HV Battery Subsystem";
        if (key.startsWith("P0")) return "SAE Generic Powertrain Trouble Code";
        if (key.startsWith("P1") || key.startsWith("P2")) return "Ford Manufacturer Powertrain Code";
        if (key.startsWith("C")) return "Chassis / ABS / Regenerative Braking Code";
        if (key.startsWith("B")) return "Body / Lighting / Restraints (Airbag) Code";
        if (key.startsWith("U")) return "CAN Network Communication Code";
        return "Diagnostic Trouble Code";
    }
}
