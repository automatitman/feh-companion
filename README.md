# FEH Companion — 1st & 2nd Gen Ford Escape Hybrid Companion App

A free, self-hosted Android companion app built specifically for **1st Gen (`2005–2007`)** and **2nd Gen (`2008–2012`) Ford Escape Hybrid** (plus Mercury Mariner Hybrid & Mazda Tribute Hybrid) owners.

Works with standard **Bluetooth** (`ELM327`, `vLinker`, `OBDLink`) and **Wi-Fi TCP** OBD-II adapters on **Android 8.0+ (API 26+)** — or try everything from your couch using built-in **Demo Mode** (`My Vehicle → OBD2 → Demo`).

---

## Features

### Vehicle Personalization & Automatic VIN Matching
* **Automatic OBD-II VIN Read (`Mode 09 02`):** Automatically detects Model Year, Generation (`Gen 1` vs `Gen 2`), Engine (`2.3L` / `2.5L` Atkinson), Drivetrain (`FWD` / `4WD`), and active BECM header (`745` / `7E4`), or enter any 17-character VIN manually.
* **Door-Jamb `EXT PNT` Paint Matcher:** Enter your 2-letter Ford door-jamb paint code (`YN`, `UX`, `UH`, `UA`, `YZ`, `UJ`, `G2`, `NZ`, `SZ`, `G3`, etc.) or pick from **16 individually rendered transparent studio models** (8 factory colors × Gen 1 & Gen 2), **6 wheel styles**, or attach your own photo.
* **4 Synchronized Themes:** *San Junipero*, *OEM Hybrid*, *Midnight Carbon*, and *Night Amber* across both the Android app and on-device Web UI.

### Escape Hybrid Diagnostics & Health Watchdogs
* **7-Module Trouble Code Scanner & Clearer:** Reads and clears DTCs across `PCM (7E0)`, `TCM (7E1)`, `BECM (745/7E4)`, `ABS (760)`, `IC (720)`, `GEM (726)`, and `RCM (737)` with built-in FEH-specific descriptions.
* **25-Stick HV Battery Pack Health Chart:** Inspects 330V NiMH pack voltage, `ΔV` module spread, `MXD`/`MXC` power limits, and per-stick bar visualization.
* **MECS Pump & eCVT Cooling Monitor (`TCM 7E1`):** Tracks live & peak **MECS coolant temperature (`224983`)** plus `MG2`/`MG1` coil temps against Ford's `150 °F` (`65 °C`) ceiling.
* **Rear HV Battery Blend-Door & Cooling Log:** Monitors all pack thermistors (`224911` Max / Min / Avg & `ΔT` spread) and logs thermal anomalies to `hv_blend_door_health.log`.
* **12V Battery & DC-DC Health:** Quietly flags weak 12V or low DC-DC voltage in the Dashboard & Diagnostics (never flashes on the driving HUD), with optional push alerts to a separate device via `ntfy.sh` or webhook.
* **1-Tap Complete Health Report:** Generates a shareable plain-text summary (`feh_health_report.txt`) combining VIN, HV pack health, MECS pump, blend-door log, 12V status, DTCs, and Top 5 `0–60` runs.

### Driving HUD, On-Device Web Dashboard & Specs Sheet
* **Full-Screen Windshield & Dash HUD:** High-contrast landscape HUD showing speed, usable EV %, rolling MPG graph, HV power/regen kW, mirror modes (`Normal`, `HUD ↕`, `Flip ↔`), custom HUD color, auto-brightness, and auto-sleep when parked.
* **100% On-Device Web UI (`http://<phone-ip>:8088`):** Full interactive dashboard, trip MPG & `ΔV` charts, 1 Hz CSV drive logs, DTC scanner, and vehicle customizer hosted right from your phone with no external server required.
* **Vehicle Specs Sheet & Top 5 All-Time `0–60 mph` Logger:** Factory Gen 1 / Gen 2 specs plus an auto-arming `0–60 mph` timer saving your Top 5 fastest runs to `top5_0to60.txt`.

---

## Included Escape Hybrid Models & Wheel Options

### Gen 1 (2005–2007)
![Gen 1 Escape Hybrid Models](docs/gen1_colors.jpg)

### Gen 2 (2008–2012)
![Gen 2 Escape Hybrid Models](docs/gen2_colors.jpg)

### Selectable Wheel Options
![Wheel Options](docs/wheel_options.jpg)

---

## Install (Android 8.0+)

1. Download **`FEH-Companion.apk`** from the **[Latest Release](../../releases/latest)**.
2. Open the `.apk` on your Android phone and allow **"Install unknown apps"** for your browser or file manager if prompted.
3. Open **FEH Companion**:
   * **No OBD2 adapter yet?** Tap **My Vehicle → OBD2 → Demo** to test the live HUD, 25-stick chart, MECS monitor, and Web UI immediately.
   * **Bluetooth OBD2:** Pair your ELM327 / vLinker / OBDLink adapter in Android Bluetooth settings, then select it under **My Vehicle → Bluetooth**.
   * **Wi-Fi OBD2:** Connect to your adapter's Wi-Fi and enter its IP/Port under **My Vehicle → Wi-Fi TCP**.

### Latest Release Checksum (`v2.4.2`)
```text
SHA-256: 1613d985eef534e8f347532ce43a00a7b4f42a45d7e4fa3c8feae73e4d4384f6  FEH-Companion.apk
```

---

## Support Development

FEH Companion is free for the Ford Escape Hybrid community. If it saves you a shop visit or helps keep your Escape rolling past 200k+ miles, tips are always appreciated:

**[Support via PayPal (paypal.me/tipforme999)](https://paypal.me/tipforme999)**

---

## Disclaimer
Use responsibly — never interact with your phone while driving. Diagnostic readings and DTC clearing are provided as-is for enthusiast and educational use.
