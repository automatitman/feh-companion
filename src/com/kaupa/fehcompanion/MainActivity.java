package com.kaupa.fehcompanion;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * FEH Companion v2.1 — Main Menu & Native Companion Screens:
 *   Main Menu -> [ My Vehicle | Diagnostic Info | HUD | Web UI | Procedures | Options ]
 *   - Transparent mildly-cartoonized Gen 1 (05-07) & Gen 2 (08-12) Escape Hybrid models
 *   - Real-time factory paint color, 6 wheel options, OR attach your own photo from gallery!
 */
public final class MainActivity extends Activity implements CarHubService.UiListener {
    private static final int REQ_PERMS = 2012;
    private static final int REQ_PICK_PHOTO = 2013;

    private static final int PAGE_MENU = 0;
    private static final int PAGE_VEHICLE = 1;
    private static final int PAGE_DIAG = 2;
    private static final int PAGE_WEBUI = 3;
    private static final int PAGE_PROCEDURES = 4;
    private static final int PAGE_OPTIONS = 5;
    private static final int PAGE_SPECS = 6;

    private HudPrefs prefs;
    private int currentPage = PAGE_MENU;
    private volatile TelemetryState lastState = new TelemetryState();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private FrameLayout rootContainer;
    private TextView livePillView;
    private TextView liveSummaryView;
    private TextView main12vAlertView;
    private TextView diagLiveVitalsView;
    private TextView diagMecsView;
    private TextView diagBlendView;
    private TextView diag12vView;
    private StickChartView diagStickChartView;
    private TextView diagDtcResultsView;
    private TextView specsTimerView;
    private ImageView activePhotoView;

    // Palette computed from active theme
    private int cBg, cCard, cCard2, cBorder, cText, cMuted, cAccent, cCyan, cGreen, cAmber, cRed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new HudPrefs(this);

        rootContainer = new FrameLayout(this);
        setContentView(rootContainer);
        ensurePermissionsAndStartHub();
        renderPage(PAGE_MENU);
    }

    @Override
    protected void onResume() {
        super.onResume();
        CarHubService.addListener(this);
        renderPage(currentPage);
    }

    @Override
    protected void onPause() {
        super.onPause();
        CarHubService.removeListener(this);
    }

    @Override
    public void onBackPressed() {
        if (currentPage != PAGE_MENU) {
            renderPage(PAGE_MENU);
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public void onTelemetry(TelemetryState state) {
        this.lastState = state;
        uiHandler.post(this::refreshLiveViews);
    }

    @Override
    public void onConfigChanged() {
        uiHandler.post(() -> renderPage(currentPage));
    }

    private void loadThemeColors() {
        String t = prefs.getDashTheme();
        if (HudPrefs.THEME_OEM_HYBRID.equals(t)) {
            cBg = Color.parseColor("#070c14");
            cCard = Color.parseColor("#101826");
            cCard2 = Color.parseColor("#162336");
            cBorder = Color.parseColor("#243956");
            cText = Color.parseColor("#e8f1fc");
            cMuted = Color.parseColor("#849ebb");
            cAccent = Color.parseColor("#34ff76");
            cCyan = Color.parseColor("#00e5ff");
            cGreen = Color.parseColor("#34ff76");
            cAmber = Color.parseColor("#ffb829");
            cRed = Color.parseColor("#ff5252");
        } else if (HudPrefs.THEME_CARBON.equals(t)) {
            cBg = Color.parseColor("#0b0d11");
            cCard = Color.parseColor("#131720");
            cCard2 = Color.parseColor("#1c222e");
            cBorder = Color.parseColor("#2e3748");
            cText = Color.parseColor("#f0f4fa");
            cMuted = Color.parseColor("#8f9bb0");
            cAccent = Color.parseColor("#3b82f6");
            cCyan = Color.parseColor("#38bdf8");
            cGreen = Color.parseColor("#34d399");
            cAmber = Color.parseColor("#fbbf24");
            cRed = Color.parseColor("#f87171");
        } else if (HudPrefs.THEME_AMBER.equals(t)) {
            cBg = Color.parseColor("#0d0804");
            cCard = Color.parseColor("#18110a");
            cCard2 = Color.parseColor("#24190f");
            cBorder = Color.parseColor("#47301b");
            cText = Color.parseColor("#fff2e0");
            cMuted = Color.parseColor("#b89878");
            cAccent = Color.parseColor("#ff9f1c");
            cCyan = Color.parseColor("#ffd166");
            cGreen = Color.parseColor("#7ae582");
            cAmber = Color.parseColor("#ff9f1c");
            cRed = Color.parseColor("#ff4d4d");
        } else {
            // San Junipero (default)
            cBg = Color.parseColor("#090414");
            cCard = Color.parseColor("#160a2a");
            cCard2 = Color.parseColor("#231042");
            cBorder = Color.parseColor("#6c3bb3");
            cText = Color.parseColor("#f5ecff");
            cMuted = Color.parseColor("#a68ec9");
            cAccent = Color.parseColor("#ff2ec4");
            cCyan = Color.parseColor("#05f2ff");
            cGreen = Color.parseColor("#2ef9b8");
            cAmber = Color.parseColor("#ff9e64");
            cRed = Color.parseColor("#ff3b6b");
        }
        getWindow().setStatusBarColor(cBg);
        getWindow().setNavigationBarColor(cBg);
    }

    private void renderPage(int page) {
        currentPage = page;
        loadThemeColors();
        livePillView = null;
        liveSummaryView = null;
        main12vAlertView = null;
        diagLiveVitalsView = null;
        diagMecsView = null;
        diagBlendView = null;
        diag12vView = null;
        diagStickChartView = null;
        diagDtcResultsView = null;
        specsTimerView = null;
        activePhotoView = null;

        rootContainer.removeAllViews();
        rootContainer.setBackgroundColor(cBg);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        col.setPadding(pad, dp(18), pad, dp(28));
        scroll.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rootContainer.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        switch (page) {
            case PAGE_VEHICLE:    buildMyVehiclePage(col); break;
            case PAGE_DIAG:       buildDiagnosticsPage(col); break;
            case PAGE_WEBUI:      buildWebUiPage(col); break;
            case PAGE_OPTIONS:    buildOptionsPage(col); break;
            case PAGE_SPECS:      buildSpecsSheetPage(col); break;
            case PAGE_MENU:
            default:              buildMainMenuPage(col); break;
        }
        refreshLiveViews();
    }

    // ==================== 0. MAIN MENU ====================
    private void buildMainMenuPage(LinearLayout col) {
        // Header row
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = makeText(prefs.getVehicleName(), 21, true, cText);
        String genTxt = HudPrefs.GEN_2.equals(prefs.getGeneration()) ? "Gen 2 (2008–2012)" : "Gen 1 (2005–2007)";
        String plateTxt = prefs.getPlate().isEmpty() ? "" : (" · " + prefs.getPlate());
        TextView tvSub = makeText(genTxt + " " + prefs.getDrivetrain() + plateTxt, 12, false, cMuted);
        titleCol.addView(tvTitle);
        titleCol.addView(tvSub);
        hdr.addView(titleCol);

        livePillView = makeText("STANDBY", 10.5f, true, cMuted);
        livePillView.setPadding(dp(10), dp(5), dp(10), dp(5));
        livePillView.setBackground(roundBg(cCard2, cBorder, 20));
        hdr.addView(livePillView);
        col.addView(hdr);

        // Hero transparent mildly-cartoonized Escape (or user's attached photo)
        LinearLayout hero = makeCard();
        hero.setPadding(dp(8), dp(8), dp(8), 0);
        ImageView iv = new ImageView(this);
        iv.setScaleType(prefs.isUsingCustomPhoto() ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        iv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(175)));
        activePhotoView = iv;
        hero.addView(iv);
        renderVehicleInto(iv);

        liveSummaryView = makeText("Tap My Vehicle to customize · OBD2 Standby", 12, true, cCyan);
        liveSummaryView.setPadding(dp(8), dp(8), dp(8), dp(10));
        hero.addView(liveSummaryView);
        col.addView(hero);

        // Dashboard-only 12V Battery Warning Banner (hidden when healthy; NEVER shown while driving on HUD)
        main12vAlertView = makeText("", 12, true, cRed);
        main12vAlertView.setPadding(dp(12), dp(9), dp(12), dp(9));
        main12vAlertView.setBackground(roundBg(cCard2, cRed, 10));
        LinearLayout.LayoutParams alertLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alertLp.topMargin = dp(8);
        main12vAlertView.setLayoutParams(alertLp);
        main12vAlertView.setVisibility(View.GONE);
        main12vAlertView.setOnClickListener(v -> renderPage(PAGE_DIAG));
        col.addView(main12vAlertView);

        // 2-Column Main Menu Grid
        addMenuRow(col,
                "My Vehicle", "VIN match, Gen 1/2, color, wheels & OBD2", () -> renderPage(PAGE_VEHICLE),
                "Diagnostic Info", "Health report, 25 sticks, MECS & DTCs", () -> renderPage(PAGE_DIAG));
        addMenuRow(col,
                "HUD", "Full-screen windshield & dash display", this::launchHud,
                "Web UI", "On-device dashboard & LAN sharing", () -> renderPage(PAGE_WEBUI));
        addMenuRow(col,
                "Specs & 0–60", "Factory specs & Top 5 all-time 0–60 mph", () -> renderPage(PAGE_SPECS),
                "Options", "Themes, HUD color & 12V push alerts", () -> renderPage(PAGE_OPTIONS));

        // Support / PayPal Donation Footer Card
        LinearLayout donateCard = makeCard();
        donateCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout dRow = new LinearLayout(this);
        dRow.setOrientation(LinearLayout.HORIZONTAL);
        dRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout dTxt = new LinearLayout(this);
        dTxt.setOrientation(LinearLayout.VERTICAL);
        dTxt.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dTxt.addView(makeText("Support FEH Companion", 14, true, cText));
        TextView dSub = makeText("Enjoying the app? Buy the dev a coffee via PayPal", 11.5f, false, cMuted);
        dSub.setPadding(0, dp(2), dp(8), 0);
        dTxt.addView(dSub);
        dRow.addView(dTxt);

        Button btnDonate = new Button(this);
        btnDonate.setText("PayPal Tip");
        btnDonate.setAllCaps(false);
        btnDonate.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btnDonate.setTypeface(null, Typeface.BOLD);
        btnDonate.setTextColor(Color.BLACK);
        btnDonate.setPadding(dp(14), dp(9), dp(14), dp(9));
        btnDonate.setMinHeight(0);
        btnDonate.setMinimumHeight(0);
        btnDonate.setBackground(roundBg(cCyan, cCyan, 10));
        btnDonate.setOnClickListener(v -> {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://paypal.me/tipforme999"));
                startActivity(i);
            } catch (Exception e) {
                toast("Visit paypal.me/tipforme999");
            }
        });
        dRow.addView(btnDonate);
        donateCard.addView(dRow);
        col.addView(donateCard);
    }

    private void addMenuRow(LinearLayout parent,
                            String t1, String s1, Runnable a1,
                            String t2, String s2, Runnable a2) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(10);
        row.setLayoutParams(rLp);

        View left = makeMenuTile(t1, s1, a1);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, dp(104), 1f);
        lLp.rightMargin = dp(5);
        left.setLayoutParams(lLp);

        View right = makeMenuTile(t2, s2, a2);
        LinearLayout.LayoutParams rtLp = new LinearLayout.LayoutParams(0, dp(104), 1f);
        rtLp.leftMargin = dp(5);
        right.setLayoutParams(rtLp);

        row.addView(left);
        row.addView(right);
        parent.addView(row);
    }

    private LinearLayout makeMenuTile(String title, String sub, Runnable onClick) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        box.setBackground(roundBg(cCard, cBorder, 14));
        box.setClickable(true);
        box.setOnClickListener(v -> onClick.run());

        TextView tvT = makeText(title, 16, true, cText);
        TextView tvS = makeText(sub, 11.5f, false, cMuted);
        tvS.setPadding(0, dp(5), 0, 0);
        box.addView(tvT);
        box.addView(tvS);
        return box;
    }

    // ==================== 1. MY VEHICLE (Direct Vehicle Options) ====================
    private void buildMyVehiclePage(LinearLayout col) {
        addSubHeader(col, "My Vehicle", "Generation, paint color, wheels, custom photo & OBD2");

        // Live transparent Escape preview (or attached user photo)
        LinearLayout photoCard = makeCard();
        photoCard.setPadding(dp(8), dp(8), dp(8), 0);
        ImageView iv = new ImageView(this);
        iv.setScaleType(prefs.isUsingCustomPhoto() ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        iv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(175)));
        activePhotoView = iv;
        photoCard.addView(iv);
        renderVehicleInto(iv);

        VehicleCatalog.PaintOption curPaint = VehicleCatalog.findPaint(prefs.getCarColorId());
        VehicleCatalog.WheelOption curWheel = VehicleCatalog.findWheel(prefs.getWheelStyle());
        String capText = prefs.isUsingCustomPhoto()
                ? "Custom Attached Photo"
                : ((HudPrefs.GEN_2.equals(prefs.getGeneration()) ? "Gen 2 (08–12)" : "Gen 1 (05–07)")
                        + " · " + ("custom".equals(prefs.getCarColorId()) ? prefs.getCarColorHex().toUpperCase(Locale.US) : curPaint.label)
                        + " · " + curWheel.label);
        TextView cap = makeText(capText, 12, true, cCyan);
        cap.setPadding(dp(6), dp(6), dp(6), dp(10));
        photoCard.addView(cap);
        col.addView(photoCard);

        // Quick jump to Vehicle Specs Sheet & Top 5 0-60 mph Leaderboard
        col.addView(makeActionBtn("Vehicle Specs Sheet & Top 5 0–60 mph  →", true, () -> renderPage(PAGE_SPECS)));

        // VIN Auto-Match & Door-Jamb EXT PNT Paint Code Matcher
        LinearLayout vinCard = makeCard();
        vinCard.addView(makeSectionLabel("VIN AUTO-MATCH & DOOR-JAMB PAINT CODE"));
        String curVin = prefs.getVin();
        VinDecoder.VinInfo vinInfo = VinDecoder.decodeVin(curVin);
        TextView tvVinSummary = makeText(
                vinInfo.valid
                        ? ("Matched: " + vinInfo.summary)
                        : "Connect OBD2 to auto-read VIN (Mode 09 02) or enter 17-char VIN below",
                12, true, vinInfo.valid ? cGreen : cMuted);
        tvVinSummary.setPadding(0, dp(2), 0, dp(4));
        vinCard.addView(tvVinSummary);

        EditText etVin = addLabeledInput(vinCard, "17-Character VIN (sets Gen 1/2, Year, Engine & Drivetrain)",
                curVin, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        etVin.setHint("e.g. 1FMCU96H66KA12345");

        LinearLayout vinBtnRow = new LinearLayout(this);
        vinBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        vinBtnRow.setPadding(0, dp(6), 0, 0);
        vinBtnRow.addView(makeChoiceBtn("Match VIN", true, () -> {
            String raw = etVin.getText().toString().trim();
            VinDecoder.VinInfo res = VinDecoder.applyVinToPrefs(prefs, raw, true);
            if (!res.valid) {
                toast(res.summary);
                return;
            }
            prefs.setUsingCustomPhoto(false);
            CarHubService.sendAction(this, CarHubService.ACTION_RESTART_OBD);
            CarHubService.notifyConfigChanged();
            toast("Matched: " + res.summary);
            renderPage(PAGE_VEHICLE);
        }));
        vinBtnRow.addView(makeChoiceBtn("Auto-OBD VIN: " + (prefs.isAutoMatchVin() ? "ON" : "OFF"),
                prefs.isAutoMatchVin(), () -> {
                    prefs.setAutoMatchVin(!prefs.isAutoMatchVin());
                    CarHubService.notifyConfigChanged();
                    renderPage(PAGE_VEHICLE);
                }));
        vinCard.addView(vinBtnRow);

        EditText etExtPnt = addLabeledInput(vinCard, "Door-Jamb Paint Code (EXT PNT on B-pillar sticker)",
                prefs.getExtPaintCode(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        etExtPnt.setHint("e.g. YN, UX, UH, UA, YZ, UJ, G2, NZ, SZ, G3");

        vinCard.addView(makeActionBtn("Match Paint Code", false, () -> {
            String code = etExtPnt.getText().toString().trim();
            VinDecoder.PaintMatch pm = VinDecoder.applyPaintCodeToPrefs(prefs, code);
            if (pm == null) {
                toast("Unknown EXT PNT code — pick your color swatch below");
                return;
            }
            CarHubService.notifyConfigChanged();
            toast("Paint matched: " + pm.extCode + " -> " + pm.fordName);
            renderPage(PAGE_VEHICLE);
        }));

        TextView tvVinNote = makeText(
                "Note: Ford encodes Year, Gen 1/2, Engine & 4WD/FWD in the 17-char VIN, "
                        + "but keeps Exterior Paint on the driver door jamb sticker (EXT PNT).",
                11, false, cMuted);
        tvVinNote.setPadding(0, dp(6), 0, 0);
        vinCard.addView(tvVinNote);
        col.addView(vinCard);

        // Generation, Paint Color, Wheels & Custom Photo card
        LinearLayout genCard = makeCard();
        genCard.addView(makeSectionLabel("ESCAPE HYBRID GENERATION"));
        LinearLayout gRow = new LinearLayout(this);
        gRow.setOrientation(LinearLayout.HORIZONTAL);
        boolean isG2 = HudPrefs.GEN_2.equals(prefs.getGeneration());
        gRow.addView(makeChoiceBtn("Gen 1 (2005–2007)", !isG2, () -> {
            prefs.setGeneration(HudPrefs.GEN_1);
            prefs.setUsingCustomPhoto(false);
            CarHubService.sendAction(this, CarHubService.ACTION_RESTART_OBD);
            CarHubService.notifyConfigChanged();
            renderPage(PAGE_VEHICLE);
        }));
        gRow.addView(makeChoiceBtn("Gen 2 (2008–2012)", isG2, () -> {
            prefs.setGeneration(HudPrefs.GEN_2);
            prefs.setUsingCustomPhoto(false);
            CarHubService.sendAction(this, CarHubService.ACTION_RESTART_OBD);
            CarHubService.notifyConfigChanged();
            renderPage(PAGE_VEHICLE);
        }));
        genCard.addView(gRow);

        genCard.addView(makeSectionLabel("PAINT COLOR (TRANSPARENT MODEL)"));
        for (int r = 0; r < VehicleCatalog.PAINTS.length; r += 2) {
            LinearLayout cRow = new LinearLayout(this);
            cRow.setOrientation(LinearLayout.HORIZONTAL);
            for (int k = 0; k < 2 && (r + k) < VehicleCatalog.PAINTS.length; k++) {
                VehicleCatalog.PaintOption opt = VehicleCatalog.PAINTS[r + k];
                boolean on = !prefs.isUsingCustomPhoto() && opt.id.equalsIgnoreCase(prefs.getCarColorId());
                cRow.addView(makeChoiceBtn(opt.label, on, () -> {
                    prefs.setCarColorId(opt.id);
                    prefs.setCarColorHex(opt.hex);
                    prefs.setUsingCustomPhoto(false);
                    CarHubService.notifyConfigChanged();
                    renderPage(PAGE_VEHICLE);
                }));
            }
            genCard.addView(cRow);
        }
        genCard.addView(makeActionBtn("Custom Paint Hex Color...", false, this::showCustomPaintDialog));

        genCard.addView(makeSectionLabel("WHEEL OPTIONS"));
        for (int r = 0; r < VehicleCatalog.WHEELS.length; r += 2) {
            LinearLayout wRow = new LinearLayout(this);
            wRow.setOrientation(LinearLayout.HORIZONTAL);
            for (int k = 0; k < 2 && (r + k) < VehicleCatalog.WHEELS.length; k++) {
                VehicleCatalog.WheelOption wo = VehicleCatalog.WHEELS[r + k];
                boolean on = !prefs.isUsingCustomPhoto() && wo.id.equalsIgnoreCase(prefs.getWheelStyle());
                wRow.addView(makeChoiceBtn(wo.label, on, () -> {
                    prefs.setWheelStyle(wo.id);
                    prefs.setUsingCustomPhoto(false);
                    CarHubService.notifyConfigChanged();
                    renderPage(PAGE_VEHICLE);
                }));
            }
            genCard.addView(wRow);
        }

        genCard.addView(makeSectionLabel("ATTACH YOUR OWN PHOTO"));
        LinearLayout pRow = new LinearLayout(this);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        pRow.addView(makeChoiceBtn("Pick Photo from Gallery", prefs.isUsingCustomPhoto(), this::launchGalleryPhotoPicker));
        if (prefs.isUsingCustomPhoto()) {
            pRow.addView(makeChoiceBtn("Use Escape Model", false, () -> {
                prefs.setUsingCustomPhoto(false);
                CarHubService.notifyConfigChanged();
                renderPage(PAGE_VEHICLE);
            }));
        }
        genCard.addView(pRow);
        col.addView(genCard);

        // OBD2 Connection Mode (Bluetooth + Wi-Fi + Demo)
        LinearLayout obdCard = makeCard();
        obdCard.addView(makeSectionLabel("OBD2 ADAPTER (BLUETOOTH / WI-FI / DEMO)"));
        String mode = prefs.getMode();
        LinearLayout mRow = new LinearLayout(this);
        mRow.setOrientation(LinearLayout.HORIZONTAL);
        mRow.addView(makeChoiceBtn("Bluetooth", HudPrefs.MODE_BT.equals(mode), () -> showBluetoothPicker()));
        mRow.addView(makeChoiceBtn("Wi-Fi TCP", HudPrefs.MODE_TCP.equals(mode), () -> showWifiObdDialog()));
        mRow.addView(makeChoiceBtn("Demo", HudPrefs.MODE_DEMO.equals(mode), () -> {
            prefs.setMode(HudPrefs.MODE_DEMO);
            CarHubService.sendAction(this, CarHubService.ACTION_RESTART_OBD);
            CarHubService.notifyConfigChanged();
            renderPage(PAGE_VEHICLE);
        }));
        obdCard.addView(mRow);
        String obdInfo = HudPrefs.MODE_TCP.equals(mode)
                ? ("Wi-Fi: " + prefs.getTcpHost() + ":" + prefs.getTcpPort())
                : (HudPrefs.MODE_DEMO.equals(mode) ? "Simulated FEH Drive (Demo)" : ("Bluetooth: " + prefs.getBtName()));
        obdCard.addView(makeText(obdInfo, 12, false, cMuted));
        col.addView(obdCard);

        // Editable Vehicle & Maintenance Form
        LinearLayout formCard = makeCard();
        formCard.addView(makeSectionLabel("VEHICLE PROFILE & MAINTENANCE"));
        EditText etName = addLabeledInput(formCard, "Vehicle Name", prefs.getVehicleName(), InputType.TYPE_CLASS_TEXT);
        EditText etPlate = addLabeledInput(formCard, "License Plate (optional)", prefs.getPlate(), InputType.TYPE_CLASS_TEXT);
        EditText etOdo = addLabeledInput(formCard, "Current Odometer (mi)",
                prefs.getOdoBaseMiles() > 0 ? String.format(Locale.US, "%.1f", prefs.getOdoBaseMiles()) : "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText etOilMi = addLabeledInput(formCard, "Last Oil Change (mi)",
                prefs.getLastOilMiles() > 0 ? String.format(Locale.US, "%.1f", prefs.getLastOilMiles()) : "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText etOilInt = addLabeledInput(formCard, "Oil Interval (mi)",
                String.valueOf(prefs.getOilIntervalMiles()), InputType.TYPE_CLASS_NUMBER);

        LinearLayout dtRow = new LinearLayout(this);
        dtRow.setOrientation(LinearLayout.HORIZONTAL);
        boolean isAwd = !"FWD".equalsIgnoreCase(prefs.getDrivetrain());
        dtRow.addView(makeChoiceBtn("AWD", isAwd, () -> { prefs.setDrivetrain("AWD"); renderPage(PAGE_VEHICLE); }));
        dtRow.addView(makeChoiceBtn("FWD", !isAwd, () -> { prefs.setDrivetrain("FWD"); renderPage(PAGE_VEHICLE); }));
        formCard.addView(dtRow);

        formCard.addView(makeSectionLabel("FUEL BLEND (MAF MPG ACCURACY)"));
        LinearLayout fbRow = new LinearLayout(this);
        fbRow.setOrientation(LinearLayout.HORIZONTAL);
        String fb = prefs.getFuelBlend();
        fbRow.addView(makeChoiceBtn("E0 (Pure)", HudPrefs.FUEL_E0.equals(fb), () -> {
            prefs.setFuelBlend(HudPrefs.FUEL_E0); CarHubService.notifyConfigChanged(); renderPage(PAGE_VEHICLE);
        }));
        fbRow.addView(makeChoiceBtn("E10 (87 Reg)", HudPrefs.FUEL_E10.equals(fb), () -> {
            prefs.setFuelBlend(HudPrefs.FUEL_E10); CarHubService.notifyConfigChanged(); renderPage(PAGE_VEHICLE);
        }));
        fbRow.addView(makeChoiceBtn("E15 (88)", HudPrefs.FUEL_E15.equals(fb), () -> {
            prefs.setFuelBlend(HudPrefs.FUEL_E15); CarHubService.notifyConfigChanged(); renderPage(PAGE_VEHICLE);
        }));
        formCard.addView(fbRow);

        formCard.addView(makeActionBtn("Save Vehicle Settings", true, () -> {
            String nm = etName.getText().toString().trim();
            if (!nm.isEmpty()) prefs.setVehicleName(nm);
            prefs.setPlate(etPlate.getText().toString().trim());
            try {
                String os = etOdo.getText().toString().trim();
                if (!os.isEmpty()) prefs.setOdometerAnchor(Double.parseDouble(os), 0.0);
            } catch (Exception ignored) {}
            try {
                String ls = etOilMi.getText().toString().trim();
                if (!ls.isEmpty()) prefs.setLastOilMiles(Double.parseDouble(ls));
            } catch (Exception ignored) {}
            try {
                String is = etOilInt.getText().toString().trim();
                if (!is.isEmpty()) prefs.setOilIntervalMiles(Integer.parseInt(is));
            } catch (Exception ignored) {}
            CarHubService.notifyConfigChanged();
            toast("Vehicle settings saved");
            renderPage(PAGE_VEHICLE);
        }));
        formCard.addView(makeActionBtn("Log Oil Change Today", false, () -> {
            if (prefs.getOdoBaseMiles() > 0) prefs.setLastOilMiles(prefs.getOdoBaseMiles());
            prefs.setLastOilDate(new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));
            CarHubService.notifyConfigChanged();
            toast("Oil change logged today!");
            renderPage(PAGE_VEHICLE);
        }));
        col.addView(formCard);
    }

    // ==================== 2. DIAGNOSTIC INFO ====================
    private void buildDiagnosticsPage(LinearLayout col) {
        addSubHeader(col, "Diagnostic Info", "Health report, 25-stick HV pack, MECS pump, blend door & DTCs");
        CarHubService svc = CarHubService.getInstance();

        // 1-Tap Complete Health Report & Specs Sheet
        LinearLayout repCard = makeCard();
        repCard.addView(makeSectionLabel("COMPLETE FEH HEALTH REPORT"));
        repCard.addView(makeText("Generates a plain-text report with VIN, 25-stick pack health, MECS pump, blend door log, 12V status, DTCs & Top 5 0–60.", 12, false, cMuted));
        LinearLayout repRow = new LinearLayout(this);
        repRow.setOrientation(LinearLayout.HORIZONTAL);
        repRow.setPadding(0, dp(6), 0, 0);
        repRow.addView(makeChoiceBtn("View / Share Health Report", true, this::showAndShareHealthReport));
        repRow.addView(makeChoiceBtn("Specs & Top 5 0–60", false, () -> renderPage(PAGE_SPECS)));
        repCard.addView(repRow);
        col.addView(repCard);

        // 25-Stick HV Battery Pack Health Card
        LinearLayout stickCard = makeCard();
        stickCard.addView(makeSectionLabel("25-STICK HV BATTERY HEALTH (330V NiMH)"));
        diagStickChartView = new StickChartView(this);
        diagStickChartView.setThemeColors(cBg, cText, cMuted, cGreen, cAmber, cRed, cCyan);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(148));
        scLp.topMargin = dp(4);
        diagStickChartView.setLayoutParams(scLp);
        stickCard.addView(diagStickChartView);
        stickCard.addView(makeActionBtn("Scan All 25 HV Sticks (BECM)", true, this::runInAppStickScan));
        col.addView(stickCard);

        // MECS Pump, Rear Blend Door & 12V Battery Watchdogs
        LinearLayout watchCard = makeCard();
        watchCard.addView(makeSectionLabel("MECS PUMP · BLEND DOOR · 12V HEALTH"));
        diagMecsView = makeText("MECS Pump: Waiting for TCM 7E1...", 12.5f, false, cText);
        diagMecsView.setTypeface(Typeface.MONOSPACE);
        watchCard.addView(diagMecsView);

        diagBlendView = makeText("Blend Door / Cooling: Waiting for BECM 224911...", 12.5f, false, cText);
        diagBlendView.setTypeface(Typeface.MONOSPACE);
        diagBlendView.setPadding(0, dp(6), 0, 0);
        watchCard.addView(diagBlendView);

        diag12vView = makeText("12V Battery: Waiting...", 12.5f, false, cText);
        diag12vView.setTypeface(Typeface.MONOSPACE);
        diag12vView.setPadding(0, dp(6), 0, 0);
        watchCard.addView(diag12vView);

        if (svc != null && svc.getHealthMonitor() != null) {
            List<String> bl = svc.getHealthMonitor().getRecentBlendLogLines(4);
            if (!bl.isEmpty()) {
                StringBuilder bsb = new StringBuilder("\nRecent Blend-Door / Cooling Log:\n");
                for (String l : bl) bsb.append("• ").append(l).append("\n");
                TextView tvBl = makeText(bsb.toString().trim(), 11, false, cAmber);
                tvBl.setTypeface(Typeface.MONOSPACE);
                watchCard.addView(tvBl);
            }
        }
        col.addView(watchCard);

        // Trouble Code Scanner (7 Modules)
        LinearLayout actCard = makeCard();
        actCard.addView(makeSectionLabel("TROUBLE CODE SCANNER (7 MODULES)"));
        actCard.addView(makeActionBtn("Read Trouble Codes (PCM · TCM · BECM · ABS · IC · GEM · RCM)", true, this::runInAppDtcScan));
        actCard.addView(makeActionBtn("Clear All Trouble Codes", false, this::confirmClearDtcs));

        diagDtcResultsView = makeText("Tap \"Read Trouble Codes\" with ignition ON (KOEO or READY) to scan all modules.", 12.5f, false, cMuted);
        diagDtcResultsView.setPadding(dp(4), dp(10), dp(4), dp(2));
        diagDtcResultsView.setTypeface(Typeface.MONOSPACE);
        actCard.addView(diagDtcResultsView);
        col.addView(actCard);

        // Live HV & Powertrain Vitals Card
        LinearLayout vitalsCard = makeCard();
        vitalsCard.addView(makeSectionLabel("LIVE HV BATTERY & ENGINE VITALS"));
        diagLiveVitalsView = makeText("Waiting for telemetry...", 13, false, cText);
        diagLiveVitalsView.setTypeface(Typeface.MONOSPACE);
        vitalsCard.addView(diagLiveVitalsView);
        col.addView(vitalsCard);

        // Recorded CSV Trip Logs summary
        LinearLayout logCard = makeCard();
        logCard.addView(makeSectionLabel("ON-DEVICE TRIP LOGS"));
        File[] csvs = (svc != null && svc.getTripLogger() != null) ? svc.getTripLogger().listTripCsvFiles() : new File[0];
        StringBuilder sb = new StringBuilder();
        sb.append(csvs.length).append(" CSV drive log(s) stored on this phone.\n");
        for (int i = 0; i < Math.min(8, csvs.length); i++) {
            sb.append("• ").append(csvs[i].getName())
                    .append(" (").append(Math.max(1, csvs[i].length() / 1024)).append(" KB)\n");
        }
        logCard.addView(makeText(sb.toString().trim(), 12, false, cMuted));
        logCard.addView(makeActionBtn("View Charts & Download CSVs in Web UI", false, this::openLocalWebUi));
        col.addView(logCard);

        // Render last DTC report if already scanned
        if (svc != null && svc.getObdEngine() != null && !svc.getObdEngine().getLastDtcReport().modules.isEmpty()) {
            renderDtcReportIntoView(svc.getObdEngine().getLastDtcReport());
        }
    }

    // ==================== 6. VEHICLE SPECS SHEET & TOP 5 0-60 MPH ====================
    private void buildSpecsSheetPage(LinearLayout col) {
        addSubHeader(col, "Specs & 0–60 Sheet", "Factory Escape Hybrid specs & Top 5 all-time 0–60 mph runs");
        boolean isG2 = HudPrefs.GEN_2.equals(prefs.getGeneration());
        VinDecoder.VinInfo vi = VinDecoder.decodeVin(prefs.getVin());
        CarHubService svc = CarHubService.getInstance();

        // Top 5 All-Time 0-60 mph Plain-Text Leaderboard
        LinearLayout perfCard = makeCard();
        perfCard.addView(makeSectionLabel("TOP 5 ALL-TIME 0–60 MPH (PLAIN TEXT LOG)"));
        specsTimerView = makeText("0–60 Timer: " + (lastState != null ? lastState.zeroToSixtyStatus : "Stop to arm"), 12.5f, true, cCyan);
        specsTimerView.setPadding(0, dp(2), 0, dp(6));
        perfCard.addView(specsTimerView);

        String topTxt = (svc != null && svc.getPerfTracker() != null)
                ? svc.getPerfTracker().getPlainText()
                : "(Start service to view Top 5 0–60 log)";
        TextView tvTop = makeText(topTxt, 11.5f, false, cText);
        tvTop.setTypeface(Typeface.MONOSPACE);
        tvTop.setPadding(dp(8), dp(8), dp(8), dp(8));
        tvTop.setBackground(roundBg(cBg, cBorder, 8));
        perfCard.addView(tvTop);

        LinearLayout pBtnRow = new LinearLayout(this);
        pBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        pBtnRow.setPadding(0, dp(8), 0, 0);
        pBtnRow.addView(makeChoiceBtn("Share / Copy 0–60 Log", true, () -> sharePlainText("FEH Top 5 0-60 mph", topTxt)));
        pBtnRow.addView(makeChoiceBtn("Clear Top 5", false, () -> new AlertDialog.Builder(this)
                .setTitle("Clear Top 5 0–60 Runs?")
                .setMessage("This will erase your saved Top 5 0–60 mph leaderboard.")
                .setPositiveButton("Clear", (d, w) -> {
                    if (svc != null && svc.getPerfTracker() != null) svc.getPerfTracker().clearTopRuns();
                    renderPage(PAGE_SPECS);
                })
                .setNegativeButton("Cancel", null).show()));
        perfCard.addView(pBtnRow);
        col.addView(perfCard);

        // Factory Specs Sheet (Gen 1 vs Gen 2)
        LinearLayout specCard = makeCard();
        specCard.addView(makeSectionLabel(isG2 ? "GEN 2 (2008–2012) FACTORY SPECS" : "GEN 1 (2005–2007) FACTORY SPECS"));
        StringBuilder sp = new StringBuilder();
        sp.append("Vehicle       : ").append(prefs.getVehicleName()).append("\n");
        if (vi.valid) sp.append("VIN           : ").append(vi.vin).append("\n");
        sp.append("Drivetrain    : ").append(prefs.getDrivetrain()).append("\n");
        sp.append("Engine        : ").append(isG2 ? "2.5L Duratec I4 Atkinson (08: 2.3L)" : "2.3L Duratec I4 Atkinson").append("\n");
        sp.append("Net System HP : ").append(isG2 ? "177 hp combined (153 ICE + 94 EV)" : "155 hp combined (133 ICE + 94 EV)").append("\n");
        sp.append("Transmission  : Planetary eCVT (MG1 + MG2)\n");
        sp.append("HV Battery    : 330V NiMH (250 cells / 25 sticks)\n");
        sp.append("BECM Address  : ").append(isG2 ? "7E4 / 745" : "745").append("  |  TCM/MECS: 7E1\n");
        sp.append("EV Max Speed  : ").append(isG2 ? "~44 mph (EV Glide)" : "~40 mph (EV Glide)").append("\n");
        sp.append("MECS Spec Max : <= 150 °F (Inverter/eCVT loop)\n");
        sp.append("Engine Oil    : ").append(isG2 ? "5.3 qt 5W-20 Synthetic" : "4.5 qt 5W-20 Synthetic").append("\n");
        sp.append("eCVT Fluid    : Mercon LV / Mercon V (spec by yr)\n");
        sp.append("Wheel / Bolt  : 16x7\" OEM Alloy · 5x114.3 mm (67.1 CB)\n");
        sp.append("Factory Tire  : P235/70R16\n");
        sp.append("Factory 0–60  : ").append(isG2 ? "~9.8–10.5 s (stock)" : "~10.4–11.2 s (stock)");
        TextView tvSpec = makeText(sp.toString(), 12, false, cText);
        tvSpec.setTypeface(Typeface.MONOSPACE);
        specCard.addView(tvSpec);
        col.addView(specCard);
    }

    // ==================== 3. WEB UI ====================
    private void buildWebUiPage(LinearLayout col) {
        addSubHeader(col, "Web UI", "Self-hosted Escape Hybrid dashboard running on this phone");

        String ip = CarNetBridge.getLanIp();
        String localUrl = "http://127.0.0.1:" + HudPrefs.HTTP_PORT + "/";
        String lanUrl = "no-wifi".equals(ip) ? "Connect to Wi-Fi or Hotspot for LAN URL" : ("http://" + ip + ":" + HudPrefs.HTTP_PORT + "/");

        LinearLayout card = makeCard();
        card.addView(makeSectionLabel("ON-DEVICE WEB SERVER"));
        card.addView(makeText("This Phone:  " + localUrl, 13, true, cCyan));
        card.addView(makeText("Wi-Fi / LAN: " + lanUrl, 13, false, cText));
        card.addView(makeText("OBD2 Bridge: " + ("no-wifi".equals(ip) ? "127.0.0.1" : ip) + ":" + HudPrefs.BRIDGE_TCP_PORT, 12, false, cMuted));

        card.addView(makeActionBtn("Open Web Dashboard on This Phone", true, this::openLocalWebUi));
        card.addView(makeActionBtn("Copy LAN URL to Clipboard", false, () -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("FEH Web UI", "no-wifi".equals(ip) ? localUrl : lanUrl));
                toast("Copied: " + ("no-wifi".equals(ip) ? localUrl : lanUrl));
            }
        }));
        boolean enabled = prefs.isBridgeEnabled();
        card.addView(makeActionBtn("Web Server & :35000 Bridge: " + (enabled ? "ON" : "OFF"), false, () -> {
            prefs.setBridgeEnabled(!prefs.isBridgeEnabled());
            CarHubService.sendAction(this, CarHubService.ACTION_APPLY_BRIDGE);
            renderPage(PAGE_WEBUI);
        }));
        card.addView(makeActionBtn("Reset Live Trip Odometer", false, () -> {
            CarHubService.sendAction(this, CarHubService.ACTION_RESET_TRIP);
            toast("Live trip reset");
        }));
        col.addView(card);
    }

    // ==================== 4. PROCEDURES ====================
    private void buildProceduresPage(LinearLayout col) {
        addSubHeader(col, "Procedures", "Escape Hybrid service routines & CAN capture tools");

        LinearLayout procCard = makeCard();
        procCard.addView(makeSectionLabel("SERVICE PROCEDURES"));
        procCard.addView(makeActionBtn("Rmode HV Battery Rebalance  [Awaiting CAN Capture]", false, () ->
                showInfoDialog("Rmode HV Battery Rebalance",
                        "Native 1-tap Rmode Rebalance will be unlocked as soon as we capture the exact FORScan BECM UDS routine frames via the :35000 CAN Sniffer below.\n\n"
                                + "How to capture in 1 run:\n"
                                + "1. Turn on FORScan :35000 CAN Sniffer below.\n"
                                + "2. Point FORScan Wi-Fi adapter to this phone's IP on port 35000.\n"
                                + "3. Start BCM -> Rmode Rebalance in FORScan.\n"
                                + "4. Download the saved sniff_*.log from Web UI and we'll wire the verified factory sequence right into this button!")));

        procCard.addView(makeActionBtn("BeltMinder Disable  [CAN Capture + 30s Ford Guide]", false, () ->
                showInfoDialog("BeltMinder Disable (Gen 1 & Gen 2 FEH)",
                        "Native 1-tap IC 720-01-01 write will be added once sniffed via FORScan.\n\n"
                                + "Manual Ford Procedure (works right now without a tool):\n"
                                + "1. Parking brake ON, shift in Park, doors closed, seatbelt UNBUCKLED.\n"
                                + "2. Turn ignition to ON (do NOT start engine) and wait ~1 min until the red seatbelt light turns OFF.\n"
                                + "3. Within 50 seconds, buckle & unbuckle the seatbelt 9 times (ending unbuckled).\n"
                                + "4. The airbag/belt light flashes — buckle & unbuckle 1 more time to confirm!\n\n"
                                + "Or enable the CAN Sniffer below and toggle BeltMinder in FORScan once to unlock native 1-tap toggle.")));

        procCard.addView(makeActionBtn("Autolock Disable Guide (Ford 30s Sequence)", false, () ->
                showInfoDialog("Disable Automatic Door Locking",
                        "Works on 2005–2012 Escape Hybrids without any scanner:\n\n"
                                + "1. Close all doors and turn ignition to ON (do not start).\n"
                                + "2. Within 30 seconds:\n"
                                + "   • Press power UNLOCK 3 times.\n"
                                + "   • Turn ignition OFF.\n"
                                + "   • Press power UNLOCK 3 times.\n"
                                + "   • Turn ignition ON (horn chirps once -> programming mode).\n"
                                + "3. Press UNLOCK once, then LOCK once (horn chirps: 1 short = OFF, 1 short + 1 long = ON).\n"
                                + "4. Turn ignition OFF to save (horn chirps once to confirm).")));
        col.addView(procCard);

        // Built-in FORScan :35000 CAN Sniffer card
        LinearLayout sniffCard = makeCard();
        sniffCard.addView(makeSectionLabel("FORSCAN :35000 CAN/UDS SNIFFER"));
        boolean snOn = prefs.isBridgeSnifferEnabled();
        String ip = CarNetBridge.getLanIp();
        sniffCard.addView(makeText("When ON, any FORScan session connecting to "
                + ("no-wifi".equals(ip) ? "<phone-ip>" : ip)
                + ":35000 saves a timestamped TX/RX capture (sniff_*.log) for decoding BeltMinder & Rmode.", 12, false, cMuted));
        sniffCard.addView(makeActionBtn("FORScan CAN Sniffer: " + (snOn ? "ON (Recording)" : "OFF"), snOn, () -> {
            prefs.setBridgeSnifferEnabled(!prefs.isBridgeSnifferEnabled());
            CarHubService.notifyConfigChanged();
            renderPage(PAGE_PROCEDURES);
        }));

        CarHubService svc = CarHubService.getInstance();
        File[] sniffs = (svc != null && svc.getTripLogger() != null) ? svc.getTripLogger().listSniffLogFiles() : new File[0];
        if (sniffs.length > 0) {
            StringBuilder sb = new StringBuilder("Captured sniff logs (download via Web UI):\n");
            for (File f : sniffs) sb.append("• ").append(f.getName()).append(" (").append(Math.max(1, f.length() / 1024)).append(" KB)\n");
            sniffCard.addView(makeText(sb.toString().trim(), 11.5f, false, cCyan));
        }
        col.addView(sniffCard);
    }

    // ==================== 5. OPTIONS (Themes, HUD Colors, Behavior) ====================
    private void buildOptionsPage(LinearLayout col) {
        addSubHeader(col, "Options", "Themes, HUD colors, mirroring & automation");

        // App & Web Dashboard Theme
        LinearLayout thCard = makeCard();
        thCard.addView(makeSectionLabel("APP & WEB DASHBOARD THEME"));
        String curTh = prefs.getDashTheme();
        LinearLayout r1 = new LinearLayout(this); r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.addView(makeChoiceBtn("San Junipero", HudPrefs.THEME_SAN_JUNIPERO.equals(curTh), () -> applyTheme(HudPrefs.THEME_SAN_JUNIPERO)));
        r1.addView(makeChoiceBtn("OEM Hybrid", HudPrefs.THEME_OEM_HYBRID.equals(curTh), () -> applyTheme(HudPrefs.THEME_OEM_HYBRID)));
        thCard.addView(r1);
        LinearLayout r2 = new LinearLayout(this); r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.addView(makeChoiceBtn("Midnight Carbon", HudPrefs.THEME_CARBON.equals(curTh), () -> applyTheme(HudPrefs.THEME_CARBON)));
        r2.addView(makeChoiceBtn("Night Amber", HudPrefs.THEME_AMBER.equals(curTh), () -> applyTheme(HudPrefs.THEME_AMBER)));
        thCard.addView(r2);
        col.addView(thCard);

        // HUD Color Picker
        LinearLayout hudColCard = makeCard();
        hudColCard.addView(makeSectionLabel("HUD COLOR (" + prefs.getHudColorHex().toUpperCase(Locale.US) + ")"));
        String[] names = {"Green", "Cyan", "Magenta", "Violet", "Amber", "White", "Red", "Ice Blue"};
        for (int i = 0; i < HudPrefs.HUD_COLOR_PRESETS.length; i += 4) {
            LinearLayout cr = new LinearLayout(this);
            cr.setOrientation(LinearLayout.HORIZONTAL);
            for (int k = 0; k < 4 && (i + k) < HudPrefs.HUD_COLOR_PRESETS.length; k++) {
                String hex = HudPrefs.HUD_COLOR_PRESETS[i + k];
                boolean on = hex.equalsIgnoreCase(prefs.getHudColorHex());
                int colInt = Color.parseColor(hex);
                Button b = makeChoiceBtn(names[i + k], on, () -> {
                    prefs.setHudColorHex(hex);
                    CarHubService.notifyConfigChanged();
                    renderPage(PAGE_OPTIONS);
                });
                b.setTextColor(on ? Color.BLACK : colInt);
                if (on) b.setBackground(roundBg(colInt, Color.WHITE, 10));
                cr.addView(b);
            }
            hudColCard.addView(cr);
        }
        hudColCard.addView(makeActionBtn("Enter Custom HUD Hex Color...", false, this::showCustomHudColorDialog));
        col.addView(hudColCard);

        // HUD Display & Behavior
        LinearLayout behCard = makeCard();
        behCard.addView(makeSectionLabel("HUD MIRROR & ROLLING MPG WINDOW"));
        int mir = prefs.getMirrorMode();
        LinearLayout mr = new LinearLayout(this); mr.setOrientation(LinearLayout.HORIZONTAL);
        mr.addView(makeChoiceBtn("Normal", mir == HudPrefs.MIRROR_NONE, () -> { prefs.setMirrorMode(HudPrefs.MIRROR_NONE); CarHubService.notifyConfigChanged(); renderPage(PAGE_OPTIONS); }));
        mr.addView(makeChoiceBtn("HUD ↕", mir == HudPrefs.MIRROR_HUD, () -> { prefs.setMirrorMode(HudPrefs.MIRROR_HUD); CarHubService.notifyConfigChanged(); renderPage(PAGE_OPTIONS); }));
        mr.addView(makeChoiceBtn("Flip ↔", mir == HudPrefs.MIRROR_HORIZ, () -> { prefs.setMirrorMode(HudPrefs.MIRROR_HORIZ); CarHubService.notifyConfigChanged(); renderPage(PAGE_OPTIONS); }));
        behCard.addView(mr);

        int win = prefs.getRollingMinutes();
        LinearLayout wr = new LinearLayout(this); wr.setOrientation(LinearLayout.HORIZONTAL);
        wr.addView(makeChoiceBtn("5 min", win == 5, () -> { prefs.setRollingMinutes(5); renderPage(PAGE_OPTIONS); }));
        wr.addView(makeChoiceBtn("15 min", win == 15, () -> { prefs.setRollingMinutes(15); renderPage(PAGE_OPTIONS); }));
        wr.addView(makeChoiceBtn("30 min", win == 30, () -> { prefs.setRollingMinutes(30); renderPage(PAGE_OPTIONS); }));
        behCard.addView(wr);

        behCard.addView(makeSectionLabel("AUTOMATION & POWER"));
        behCard.addView(makeActionBtn("Ambient Auto-Brightness: " + (prefs.isAutoBrightness() ? "ON" : "OFF"), prefs.isAutoBrightness(), () -> {
            prefs.setAutoBrightness(!prefs.isAutoBrightness()); CarHubService.notifyConfigChanged(); renderPage(PAGE_OPTIONS);
        }));
        behCard.addView(makeActionBtn("Auto-Sleep HUD When Parked: " + (prefs.isAutoSleep() ? "ON" : "OFF"), prefs.isAutoSleep(), () -> {
            prefs.setAutoSleep(!prefs.isAutoSleep()); CarHubService.notifyConfigChanged(); renderPage(PAGE_OPTIONS);
        }));
        behCard.addView(makeActionBtn("Auto-Launch HUD on Car Start: " + (prefs.isAutoLaunchHud() ? "ON" : "OFF"), prefs.isAutoLaunchHud(), () -> {
            prefs.setAutoLaunchHud(!prefs.isAutoLaunchHud()); renderPage(PAGE_OPTIONS);
        }));
        behCard.addView(makeActionBtn("Auto 1 Hz CSV Trip Logging: " + (prefs.isLoggingEnabled() ? "ON" : "OFF"), prefs.isLoggingEnabled(), () -> {
            prefs.setLoggingEnabled(!prefs.isLoggingEnabled()); renderPage(PAGE_OPTIONS);
        }));
        col.addView(behCard);

        // Optional Separate-Device Push Alert for Low 12V Battery (NEVER pops up while driving on HUD)
        LinearLayout pushCard = makeCard();
        pushCard.addView(makeSectionLabel("12V BATTERY PUSH ALERT (OPTIONAL · SEPARATE DEVICE)"));
        pushCard.addView(makeText("12V warnings show quietly in the Dashboard & Diagnostics (never while driving on HUD). Optionally enter an ntfy.sh or webhook URL to push low-12V alerts to another phone/device.", 11.5f, false, cMuted));
        EditText etPush = addLabeledInput(pushCard, "Push Notification URL (optional)", prefs.getAlertPushUrl(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        etPush.setHint("e.g. https://ntfy.sh/my-escape-12v");
        LinearLayout pr = new LinearLayout(this);
        pr.setOrientation(LinearLayout.HORIZONTAL);
        pr.setPadding(0, dp(8), 0, 0);
        pr.addView(makeChoiceBtn("Save Push URL", true, () -> {
            prefs.setAlertPushUrl(etPush.getText().toString().trim());
            CarHubService.notifyConfigChanged();
            toast(prefs.getAlertPushUrl().isEmpty() ? "12V push alerts disabled" : "12V push URL saved");
        }));
        pr.addView(makeChoiceBtn("Send Test Push", false, () -> {
            String u = etPush.getText().toString().trim();
            prefs.setAlertPushUrl(u);
            if (u.isEmpty()) { toast("Enter a push URL first"); return; }
            toast("Sending test push...");
            new Thread(() -> {
                String res = HealthMonitor.sendPushNotification(u,
                        prefs.getVehicleName() + " - Test 12V Alert",
                        "FEH Companion 12V push alert test succeeded!");
                uiHandler.post(() -> toast(res));
            }).start();
        }));
        pushCard.addView(pr);
        col.addView(pushCard);
    }

    // ==================== ACTIONS & LIVE UPDATES ====================
    private void applyTheme(String theme) {
        prefs.setDashTheme(theme);
        CarHubService.notifyConfigChanged();
        renderPage(PAGE_OPTIONS);
    }

    private void launchHud() {
        startActivity(new Intent(this, HudActivity.class));
    }

    private void openLocalWebUi() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:" + HudPrefs.HTTP_PORT + "/")));
        } catch (Exception e) {
            toast("Open http://127.0.0.1:8088 in your browser");
        }
    }

    private void refreshLiveViews() {
        TelemetryState st = lastState;
        if (st == null) return;
        if (livePillView != null) {
            if (st.connected) {
                livePillView.setText(st.demoMode ? "DEMO LIVE" : "LIVE OBD2");
                livePillView.setTextColor(st.demoMode ? cAccent : cGreen);
                livePillView.setBackground(roundBg(cCard2, st.demoMode ? cAccent : cGreen, 20));
            } else {
                livePillView.setText("STANDBY");
                livePillView.setTextColor(cMuted);
                livePillView.setBackground(roundBg(cCard2, cBorder, 20));
            }
        }
        if (liveSummaryView != null) {
            if (st.connected) {
                String mpg = Float.isNaN(st.rollingMpg) ? "--" : String.format(Locale.US, "%.1f MPG", st.rollingMpg);
                String dv = Float.isNaN(st.deltaModV) ? "--" : String.format(Locale.US, "Δ%.2fV", st.deltaModV);
                liveSummaryView.setText(String.format(Locale.US, "%.0f mph  ·  EV %.0f%%  ·  %s  ·  %s",
                        st.speedMph, st.usableSoc, mpg, dv));
            } else {
                liveSummaryView.setText("OBD2: " + st.statusText + "  ·  Tap My Vehicle or HUD");
            }
        }
        if (main12vAlertView != null) {
            boolean warn12v = st.batt12VStatus != null && (st.batt12VStatus.contains("WEAK") || st.batt12VStatus.contains("LOW") || st.batt12VStatus.contains("WATCH"));
            if (warn12v && !Float.isNaN(st.batt12V)) {
                main12vAlertView.setText(String.format(Locale.US, "⚠ 12V Battery Alert: %.2fV (%s) — Tap for Diagnostics", st.batt12V, st.batt12VStatus));
                main12vAlertView.setVisibility(View.VISIBLE);
            } else {
                main12vAlertView.setVisibility(View.GONE);
            }
        }
        if (diagStickChartView != null) {
            diagStickChartView.setState(st);
        }
        if (diagMecsView != null) {
            String mecsCur = Float.isNaN(st.mecsTempF) ? "--" : String.format(Locale.US, "%.1f°F", st.mecsTempF);
            String mecsPk = Float.isNaN(st.peakMecsTempF) ? "--" : String.format(Locale.US, "%.1f°F", st.peakMecsTempF);
            String mg2 = Float.isNaN(st.mg2TempF) ? "--" : String.format(Locale.US, "%.0f°F", st.mg2TempF);
            String mg1 = Float.isNaN(st.mg1TempF) ? "--" : String.format(Locale.US, "%.0f°F", st.mg1TempF);
            diagMecsView.setText(String.format(Locale.US, "MECS Pump : %s (Peak %s) [%s]\nMG2 / MG1 : %s / %s",
                    mecsCur, mecsPk, st.mecsStatus, mg2, mg1));
            diagMecsView.setTextColor(st.mecsStatus.contains("CHECK") ? cRed : (st.mecsStatus.contains("WARM") ? cAmber : cText));
        }
        if (diagBlendView != null) {
            String tmax = Float.isNaN(st.battTempMaxF) ? "--" : String.format(Locale.US, "%.1f°F", st.battTempMaxF);
            String tmin = Float.isNaN(st.battTempMinF) ? "--" : String.format(Locale.US, "%.1f°F", st.battTempMinF);
            String spr = Float.isNaN(st.battTempSpreadF) ? "--" : String.format(Locale.US, "%.1f°F", st.battTempSpreadF);
            diagBlendView.setText(String.format(Locale.US, "Blend Door: [%s]\nPack Temps: Max %s | Min %s | ΔT %s",
                    st.blendDoorStatus, tmax, tmin, spr));
            diagBlendView.setTextColor(st.blendDoorStatus.contains("CHECK") ? cRed : (st.blendDoorStatus.contains("WARM") ? cAmber : cText));
        }
        if (diag12vView != null) {
            String v12 = Float.isNaN(st.batt12V) ? "--" : String.format(Locale.US, "%.2fV", st.batt12V);
            String vmin = Float.isNaN(st.minBatt12V) ? "--" : String.format(Locale.US, "%.2fV", st.minBatt12V);
            diag12vView.setText(String.format(Locale.US, "12V Bus   : %s (Min %s) [%s]", v12, vmin, st.batt12VStatus));
            boolean w12 = st.batt12VStatus != null && (st.batt12VStatus.contains("WEAK") || st.batt12VStatus.contains("LOW") || st.batt12VStatus.contains("WATCH"));
            diag12vView.setTextColor(w12 ? cRed : cGreen);
        }
        if (specsTimerView != null) {
            specsTimerView.setText("0–60 Timer: " + st.zeroToSixtyStatus);
        }
        if (diagLiveVitalsView != null) {
            StringBuilder sb = new StringBuilder();
            sb.append(String.format(Locale.US, "Status:   %s (BECM %s)\n", st.statusText, st.activeBecmHdr));
            sb.append(String.format(Locale.US, "Speed:    %.1f mph   RPM: %.0f (%s)\n", st.speedMph, st.engineRpm, st.isEvMode() ? "EV" : "ICE"));
            sb.append(String.format(Locale.US, "HV SoC:   %.0f%% usable (%.1f%% raw)\n", st.usableSoc, st.rawSoc));
            sb.append(String.format(Locale.US, "HV Pack:  %.1f V  %+.1f A  (%+.1f kW)\n", st.packVolts, st.packAmps, st.packKw));
            sb.append(String.format(Locale.US, "Balance:  ΔV=%s   Temp=%s\n",
                    Float.isNaN(st.deltaModV) ? "--" : String.format(Locale.US, "%.3f V", st.deltaModV),
                    Float.isNaN(st.battTempF) ? "--" : String.format(Locale.US, "%.1f °F", st.battTempF)));
            sb.append(String.format(Locale.US, "Limits:   MXD=%s   MXC=%s\n",
                    Float.isNaN(st.mxdAmps) ? "--" : String.format(Locale.US, "%.0f A", st.mxdAmps),
                    Float.isNaN(st.mxcAmps) ? "--" : String.format(Locale.US, "%.0f A", st.mxcAmps)));
            sb.append(String.format(Locale.US, "Engine:   ECT=%s  LTFT=%s  12V=%s\n",
                    Float.isNaN(st.ectF) ? "--" : String.format(Locale.US, "%.0f°F", st.ectF),
                    Float.isNaN(st.ltftPct) ? "--" : String.format(Locale.US, "%+.1f%%", st.ltftPct),
                    Float.isNaN(st.batt12V) ? "--" : String.format(Locale.US, "%.2fV", st.batt12V)));
            sb.append(String.format(Locale.US, "Economy:  5m=%s  Trip=%s (%.2f mi)",
                    Float.isNaN(st.rollingMpg) ? "--" : String.format(Locale.US, "%.1f MPG", st.rollingMpg),
                    Float.isNaN(st.tripMpg) ? "--" : String.format(Locale.US, "%.1f MPG", st.tripMpg),
                    st.tripMiles));
            diagLiveVitalsView.setText(sb.toString());
        }
    }

    private void runInAppDtcScan() {
        CarHubService svc = CarHubService.getInstance();
        if (svc == null || svc.getObdEngine() == null) { toast("Service starting — try again"); return; }
        if (diagDtcResultsView != null) diagDtcResultsView.setText("Scanning PCM, TCM, BECM, ABS, IC, GEM, and RCM...");
        new Thread(() -> {
            ObdEngine.DtcScanReport rep = svc.getObdEngine().scanAllDtcs();
            uiHandler.post(() -> renderDtcReportIntoView(rep));
        }, "FEH-Diag-Scan").start();
    }

    private void confirmClearDtcs() {
        new AlertDialog.Builder(this)
                .setTitle("Clear All Trouble Codes?")
                .setMessage("Sends a DTC clear to PCM and all responding Escape Hybrid modules, then rescans.")
                .setPositiveButton("Clear All", (d, w) -> {
                    CarHubService svc = CarHubService.getInstance();
                    if (svc == null || svc.getObdEngine() == null) return;
                    if (diagDtcResultsView != null) diagDtcResultsView.setText("Clearing codes & rescanning...");
                    new Thread(() -> {
                        ObdEngine.DtcScanReport rep = svc.getObdEngine().clearAllDtcs();
                        uiHandler.post(() -> renderDtcReportIntoView(rep));
                    }, "FEH-Diag-Clear").start();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void renderDtcReportIntoView(ObdEngine.DtcScanReport rep) {
        if (diagDtcResultsView == null || rep == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append(rep.message).append("\n");
        for (ObdEngine.ModuleDtcResult m : rep.modules) {
            sb.append("\n[").append(m.moduleId).append(" ").append(m.header).append("] ");
            if (!m.responded) sb.append("No reply");
            else if (m.codes.isEmpty()) sb.append("OK (0 codes)");
            else {
                sb.append(m.codes.size()).append(" code(s):");
                for (ObdEngine.DtcEntry e : m.codes) {
                    sb.append("\n  • ").append(e.code).append(" [").append(e.kind).append("] ").append(e.description);
                }
            }
        }
        diagDtcResultsView.setText(sb.toString());
        diagDtcResultsView.setTextColor(rep.totalCodes() > 0 ? cAmber : (rep.ok ? cGreen : cMuted));
    }

    private void runInAppStickScan() {
        CarHubService svc = CarHubService.getInstance();
        if (svc == null || svc.getObdEngine() == null) { toast("Service starting..."); return; }
        toast("Scanning 25 HV sticks via BECM...");
        new Thread(() -> {
            TelemetryState st = svc.getObdEngine().scan25Sticks();
            uiHandler.post(() -> {
                lastState = st;
                refreshLiveViews();
                toast(st.stickScanValid ? "25-stick scan complete!" : "BECM summary refreshed");
            });
        }, "FEH-Stick-Scan").start();
    }

    private void showAndShareHealthReport() {
        CarHubService svc = CarHubService.getInstance();
        if (svc == null || svc.getHealthMonitor() == null) { toast("Service starting..."); return; }
        String report = svc.getHealthMonitor().generateHealthReport(
                lastState, svc.getPerfTracker(), svc.getObdEngine().getLastDtcReport());
        ScrollView sv = new ScrollView(this);
        TextView tv = makeText(report, 11, false, Color.WHITE);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(dp(14), dp(12), dp(14), dp(12));
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("FEH Complete Health Report")
                .setView(sv)
                .setPositiveButton("Share / Save", (d, w) -> sharePlainText("FEH Health Report", report))
                .setNeutralButton("Copy", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("FEH Health Report", report));
                        toast("Health report copied!");
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void sharePlainText(String subject, String text) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, subject);
        i.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(i, subject));
    }

    /** Renders the transparent mildly-cartoonized Escape (+ paint + wheels) or attached user photo asynchronously. */
    private void renderVehicleInto(ImageView iv) {
        new Thread(() -> {
            Bitmap bmp = VehicleRenderer.render(this, prefs);
            if (bmp != null) {
                uiHandler.post(() -> {
                    if (activePhotoView == iv) iv.setImageBitmap(bmp);
                });
            }
        }, "FEH-Model-Render").start();
    }

    private void launchGalleryPhotoPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(i, REQ_PICK_PHOTO);
        } catch (Exception e) {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.setType("image/*");
            startActivityForResult(fallback, REQ_PICK_PHOTO);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_PHOTO && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            new Thread(() -> {
                boolean ok = VehicleRenderer.saveCustomPhotoFromUri(this, uri);
                uiHandler.post(() -> {
                    if (ok) {
                        prefs.setUsingCustomPhoto(true);
                        prefs.bumpCustomPhotoVersion();
                        CarHubService.notifyConfigChanged();
                        toast("Custom Escape photo attached!");
                        renderPage(PAGE_VEHICLE);
                    } else {
                        toast("Could not load selected photo");
                    }
                });
            }, "FEH-Photo-Save").start();
        }
    }

    private void showCustomPaintDialog() {
        EditText et = new EditText(this);
        et.setHint("#b81d2c");
        et.setText(prefs.getCarColorHex());
        new AlertDialog.Builder(this)
                .setTitle("Custom Escape Paint Color (Hex)")
                .setView(et)
                .setPositiveButton("Apply", (d, w) -> {
                    prefs.setCarColorId("custom");
                    prefs.setCarColorHex(et.getText().toString().trim());
                    prefs.setUsingCustomPhoto(false);
                    CarHubService.notifyConfigChanged();
                    renderPage(PAGE_VEHICLE);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ==================== DIALOGS & WIDGET HELPERS ====================
    private void showCustomHudColorDialog() {
        EditText et = new EditText(this);
        et.setHint("#34ff76");
        et.setText(prefs.getHudColorHex());
        new AlertDialog.Builder(this)
                .setTitle("Custom HUD Color (Hex)")
                .setView(et)
                .setPositiveButton("Apply", (d, w) -> {
                    prefs.setHudColorHex(et.getText().toString().trim());
                    CarHubService.notifyConfigChanged();
                    renderPage(PAGE_OPTIONS);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showWifiObdDialog() {
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding(dp(20), dp(12), dp(20), dp(6));
        EditText etHost = new EditText(this);
        etHost.setHint("Wi-Fi OBD2 IP (e.g. 192.168.0.10)");
        etHost.setText(prefs.getTcpHost());
        lay.addView(etHost);
        EditText etPort = new EditText(this);
        etPort.setHint("Port (35000 or 23)");
        etPort.setInputType(InputType.TYPE_CLASS_NUMBER);
        etPort.setText(String.valueOf(prefs.getTcpPort()));
        lay.addView(etPort);
        new AlertDialog.Builder(this)
                .setTitle("Wi-Fi OBD2 Adapter")
                .setView(lay)
                .setPositiveButton("Connect Wi-Fi", (d, w) -> {
                    String h = etHost.getText().toString().trim();
                    int p = 35000;
                    try { p = Integer.parseInt(etPort.getText().toString().trim()); } catch (Exception ignored) {}
                    if (!h.isEmpty()) prefs.setTcpHost(h);
                    prefs.setTcpPort(p);
                    prefs.setMode(HudPrefs.MODE_TCP);
                    CarHubService.sendAction(this, CarHubService.ACTION_RESTART_OBD);
                    CarHubService.notifyConfigChanged();
                    renderPage(PAGE_VEHICLE);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @SuppressLint("MissingPermission")
    private void showBluetoothPicker() {
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_PERMS);
            return;
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            showInfoDialog("Bluetooth Off", "Enable Bluetooth and pair your OBD2 adapter (ELM327 / vLinker / OBDLink) in Android Settings first.");
            return;
        }
        List<String> labels = new ArrayList<>();
        List<String> addrs = new ArrayList<>();
        labels.add("Auto-Detect OBD2 (Vlink / OBDLink / ELM327)");
        addrs.add("");
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded != null) {
            for (BluetoothDevice d : bonded) {
                labels.add((d.getName() != null ? d.getName() : "Unknown") + " [" + d.getAddress() + "]");
                addrs.add(d.getAddress());
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Select Bluetooth OBD2 Adapter")
                .setItems(labels.toArray(new String[0]), (dlg, which) -> {
                    prefs.setBtAddress(addrs.get(which));
                    prefs.setBtName(labels.get(which));
                    prefs.setMode(HudPrefs.MODE_BT);
                    CarHubService.sendAction(this, CarHubService.ACTION_RESTART_OBD);
                    CarHubService.notifyConfigChanged();
                    renderPage(PAGE_VEHICLE);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void addSubHeader(LinearLayout col, String title, String sub) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        Button back = new Button(this);
        back.setText("← Menu");
        back.setAllCaps(false);
        back.setTextColor(cText);
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        back.setPadding(dp(12), dp(6), dp(12), dp(6));
        back.setMinHeight(0); back.setMinimumHeight(0);
        back.setBackground(roundBg(cCard2, cBorder, 10));
        back.setOnClickListener(v -> renderPage(PAGE_MENU));
        bar.addView(back);

        LinearLayout tc = new LinearLayout(this);
        tc.setOrientation(LinearLayout.VERTICAL);
        tc.setPadding(dp(12), 0, 0, 0);
        tc.addView(makeText(title, 20, true, cText));
        tc.addView(makeText(sub, 11.5f, false, cMuted));
        bar.addView(tc);
        col.addView(bar);
    }

    private LinearLayout makeCard() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        box.setBackground(roundBg(cCard, cBorder, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        box.setLayoutParams(lp);
        return box;
    }

    private TextView makeSectionLabel(String txt) {
        TextView tv = makeText(txt, 10.5f, true, cMuted);
        tv.setLetterSpacing(0.08f);
        tv.setPadding(0, dp(6), 0, dp(6));
        return tv;
    }

    private TextView makeText(String txt, float sp, boolean bold, int col) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(col);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private Button makeChoiceBtn(String text, boolean selected, Runnable onClick) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setTextColor(selected ? Color.BLACK : cText);
        b.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        b.setPadding(dp(8), dp(8), dp(8), dp(8));
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setBackground(roundBg(selected ? cAccent : cCard2, selected ? cAccent : cBorder, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private Button makeActionBtn(String text, boolean primary, Runnable onClick) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(primary ? Color.BLACK : cText);
        b.setPadding(dp(14), dp(12), dp(14), dp(12));
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setBackground(roundBg(primary ? cAccent : cCard2, primary ? cAccent : cBorder, 11));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private EditText addLabeledInput(LinearLayout parent, String label, String value, int inputType) {
        TextView tv = makeText(label, 11, false, cMuted);
        tv.setPadding(0, dp(8), 0, dp(3));
        parent.addView(tv);
        EditText et = new EditText(this);
        et.setText(value);
        et.setInputType(inputType);
        et.setTextColor(cText);
        et.setHintTextColor(cMuted);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        et.setBackground(roundBg(cBg, cBorder, 8));
        parent.addView(et);
        return et;
    }

    private GradientDrawable roundBg(int fill, int stroke, int radDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radDp));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void showInfoDialog(String title, String msg) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void ensurePermissionsAndStartHub() {
        List<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), REQ_PERMS);
            return;
        }
        CarHubService.sendAction(this, CarHubService.ACTION_START);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) CarHubService.sendAction(this, CarHubService.ACTION_START);
    }
}
