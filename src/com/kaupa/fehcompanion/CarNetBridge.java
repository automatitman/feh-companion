package com.kaupa.fehcompanion;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 100% On-Device Self-Hosted Web Dashboard + Multi-Module DTC API + CSV Analyzer + :35000 Wi-Fi Bridge.
 * Accessible directly on-phone at http://127.0.0.1:8088 or over Wi-Fi/Hotspot at http://<phone-ip>:8088.
 */
public final class CarNetBridge {
    private final Context appCtx;
    private final ObdEngine obd;
    private final TripLogger logger;
    private final PerformanceTracker perf;
    private final HealthMonitor health;
    private final HudPrefs prefs;
    private final Runnable onConfigChanged;

    private volatile boolean running = false;
    private ServerSocket bridgeServer;
    private ServerSocket httpServer;

    public CarNetBridge(Context ctx, ObdEngine obd, TripLogger logger,
                        PerformanceTracker perf, HealthMonitor health,
                        HudPrefs prefs, Runnable onConfigChanged) {
        this.appCtx = ctx.getApplicationContext();
        this.obd = obd;
        this.logger = logger;
        this.perf = perf;
        this.health = health;
        this.prefs = prefs;
        this.onConfigChanged = onConfigChanged;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        new Thread(this::runTcpBridgeServer, "FEH-TCP-35000").start();
        new Thread(this::runHttpServer, "FEH-HTTP-8088").start();
    }

    public synchronized void stop() {
        running = false;
        try { if (bridgeServer != null) bridgeServer.close(); } catch (Exception ignored) {}
        try { if (httpServer != null) httpServer.close(); } catch (Exception ignored) {}
        bridgeServer = null;
        httpServer = null;
    }

    public boolean isRunning() { return running; }

    public static String getLanIp() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) return addr.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return "no-wifi";
    }

    private void runTcpBridgeServer() {
        while (running) {
            try (ServerSocket ss = new ServerSocket(HudPrefs.BRIDGE_TCP_PORT)) {
                ss.setReuseAddress(true);
                bridgeServer = ss;
                while (running) {
                    Socket client = ss.accept();
                    if (!obd.requestExternalBridge(client)) {
                        try { client.close(); } catch (Exception ignored) {}
                    }
                }
            } catch (Exception e) {
                if (!running) break;
                try { Thread.sleep(3000); } catch (InterruptedException ie) { break; }
            }
        }
    }

    private void runHttpServer() {
        while (running) {
            try (ServerSocket ss = new ServerSocket(HudPrefs.HTTP_PORT)) {
                ss.setReuseAddress(true);
                httpServer = ss;
                while (running) {
                    Socket client = ss.accept();
                    new Thread(() -> handleHttp(client), "FEH-HTTP-Req").start();
                }
            } catch (Exception e) {
                if (!running) break;
                try { Thread.sleep(3000); } catch (InterruptedException ie) { break; }
            }
        }
    }

    private void handleHttp(Socket sock) {
        try (Socket s = sock) {
            s.setSoTimeout(25000); // Allow time for full 7-module DTC scan
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();

            String reqLine = readLine(in);
            if (reqLine == null || reqLine.isEmpty()) return;
            int contentLength = 0;
            String hdr;
            while ((hdr = readLine(in)) != null && !hdr.isEmpty()) {
                if (hdr.toLowerCase(Locale.US).startsWith("content-length:")) {
                    try { contentLength = Integer.parseInt(hdr.substring(15).trim()); } catch (Exception ignored) {}
                }
            }
            String[] parts = reqLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String rawPath = parts.length > 1 ? parts[1] : "/";
            String query = "";
            String path = rawPath;
            int q = rawPath.indexOf('?');
            if (q >= 0) {
                path = rawPath.substring(0, q);
                query = rawPath.substring(q + 1);
            }

            // Binary photo upload endpoint (up to 12 MB raw image bytes)
            if ("POST".equalsIgnoreCase(method) && "/api/photo".equals(path)) {
                if (contentLength <= 0 || contentLength > 12 * 1024 * 1024) {
                    writeResponse(out, "400 Bad Request", "application/json", "{\"ok\":false,\"error\":\"Invalid size\"}");
                    return;
                }
                byte[] imgBuf = new byte[contentLength];
                int read = 0;
                while (read < contentLength) {
                    int n = in.read(imgBuf, read, contentLength - read);
                    if (n <= 0) break;
                    read += n;
                }
                boolean saved = VehicleRenderer.saveCustomPhotoBytes(appCtx, imgBuf);
                if (saved) {
                    prefs.setUsingCustomPhoto(true);
                    prefs.bumpCustomPhotoVersion();
                    if (onConfigChanged != null) onConfigChanged.run();
                    writeResponse(out, "200 OK", "application/json", "{\"ok\":true}");
                } else {
                    writeResponse(out, "400 Bad Request", "application/json", "{\"ok\":false,\"error\":\"Decode failed\"}");
                }
                return;
            }

            String body = "";
            if (contentLength > 0 && contentLength < 65536) {
                byte[] buf = new byte[contentLength];
                int read = 0;
                while (read < contentLength) {
                    int n = in.read(buf, read, contentLength - read);
                    if (n <= 0) break;
                    read += n;
                }
                body = new String(buf, 0, read, StandardCharsets.UTF_8);
            }

            if ("/".equals(path) || "/dashboard".equals(path)) {
                writeAsset(out, "dashboard.html", "text/html; charset=utf-8");
            } else if (path.startsWith("/assets/") && !path.contains("..")) {
                String assetName = path.substring("/assets/".length());
                if (assetName.endsWith(".png")) writeAsset(out, assetName, "image/png");
                else if (assetName.endsWith(".webp")) writeAsset(out, assetName, "image/webp");
                else if (assetName.endsWith(".jpg")) writeAsset(out, assetName, "image/jpeg");
                else writeResponse(out, "404 Not Found", "text/plain", "Not found");
            } else if ("/custom_photo.jpg".equals(path)) {
                File cf = VehicleRenderer.getCustomPhotoFile(appCtx);
                if (!cf.exists()) {
                    writeResponse(out, "404 Not Found", "text/plain", "No custom photo");
                    return;
                }
                writeInlineFileResponse(out, cf, "image/jpeg");
            } else if ("/api/dashboard".equals(path)) {
                int days = parseQueryInt(query, "days", 7);
                writeResponse(out, "200 OK", "application/json", buildDashboardJson(days));
            } else if ("/api/live".equals(path)) {
                writeResponse(out, "200 OK", "application/json", buildLiveJson());
            } else if ("/api/logs".equals(path)) {
                writeResponse(out, "200 OK", "application/json", buildLogsJson());
            } else if ("/api/dtc".equals(path)) {
                writeResponse(out, "200 OK", "application/json", buildDtcJson(obd.getLastDtcReport()));
            } else if ("POST".equalsIgnoreCase(method) && "/api/dtc/scan".equals(path)) {
                ObdEngine.DtcScanReport rep = obd.scanAllDtcs();
                writeResponse(out, "200 OK", "application/json", buildDtcJson(rep));
            } else if ("POST".equalsIgnoreCase(method) && "/api/dtc/clear".equals(path)) {
                ObdEngine.DtcScanReport rep = obd.clearAllDtcs();
                writeResponse(out, "200 OK", "application/json", buildDtcJson(rep));
            } else if ("POST".equalsIgnoreCase(method) && "/api/sticks/scan".equals(path)) {
                TelemetryState st = obd.scan25Sticks();
                writeResponse(out, "200 OK", "application/json", buildSticksJson(st));
            } else if ("/api/health_report".equals(path)) {
                String txt = health.generateHealthReport(obd.getLatestState(), perf, obd.getLastDtcReport());
                writeResponse(out, "200 OK", "text/plain; charset=utf-8", txt);
            } else if ("POST".equalsIgnoreCase(method) && "/api/push/test".equals(path)) {
                String res = HealthMonitor.sendPushNotification(
                        prefs.getAlertPushUrl(),
                        prefs.getVehicleName() + " - Test 12V Alert",
                        "FEH Companion 12V push notifications are working!");
                writeResponse(out, "200 OK", "application/json", "{\"ok\":true,\"message\":\"" + esc(res) + "\"}");
            } else if ("POST".equalsIgnoreCase(method) && "/api/perf/clear".equals(path)) {
                perf.clearTopRuns();
                writeResponse(out, "200 OK", "application/json", "{\"ok\":true}");
            } else if ("POST".equalsIgnoreCase(method) && "/api/settings".equals(path)) {
                boolean restartObd = applySettingsJson(body);
                if (restartObd) CarHubService.sendAction(appCtx, CarHubService.ACTION_RESTART_OBD);
                if (onConfigChanged != null) onConfigChanged.run();
                writeResponse(out, "200 OK", "application/json", "{\"ok\":true}");
            } else if ("POST".equalsIgnoreCase(method) && "/api/reset".equals(path)) {
                obd.resetTrip();
                writeResponse(out, "200 OK", "application/json", "{\"ok\":true}");
            } else if (path.startsWith("/logs/")) {
                String name = path.substring("/logs/".length());
                if (name.contains("..") || name.contains("/") || !(name.endsWith(".csv") || name.endsWith(".log") || name.endsWith(".txt"))) {
                    writeResponse(out, "400 Bad Request", "text/plain", "Invalid filename");
                    return;
                }
                File f = new File(logger.getLogDir(), name);
                if (!f.exists() || !f.isFile()) {
                    writeResponse(out, "404 Not Found", "text/plain", "File not found");
                    return;
                }
                String mime = name.endsWith(".csv") ? "text/csv; charset=utf-8" : "text/plain; charset=utf-8";
                writeFileResponse(out, f, mime);
            } else {
                writeResponse(out, "404 Not Found", "text/plain", "Not found");
            }
        } catch (Exception ignored) {}
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') bos.write(b);
            if (bos.size() > 8192) break;
        }
        if (b == -1 && bos.size() == 0) return null;
        return new String(bos.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static int parseQueryInt(String query, String key, int defVal) {
        if (query == null || query.isEmpty()) return defVal;
        for (String kv : query.split("&")) {
            int eq = kv.indexOf('=');
            if (eq > 0 && key.equals(kv.substring(0, eq))) {
                try { return Integer.parseInt(kv.substring(eq + 1)); } catch (Exception ignored) {}
            }
        }
        return defVal;
    }

    // ==================== ON-DEVICE CSV TRIP ANALYZER ====================
    private static final class TripSummary {
        String name, date, time;
        long modifiedMs;
        double miles, gallons;
        Double mpg, avgDv, maxDv, maxTempF;
        double evPct;
        int rows;
    }

    private List<TripSummary> parseAllTrips() {
        File[] files = logger.listTripCsvFiles();
        List<TripSummary> list = new ArrayList<>();
        for (File f : files) {
            TripSummary ts = parseOneCsv(f);
            if (ts != null) list.add(ts);
        }
        return list;
    }

    private TripSummary parseOneCsv(File f) {
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String header = br.readLine();
            if (header == null) return null;
            String[] cols = header.split(",");
            int iTs = idx(cols, "timestamp"), iEv = idx(cols, "ev_mode"),
                iDv = idx(cols, "delta_mod_v"), iTemp = idx(cols, "batt_temp_f"),
                iMi = idx(cols, "trip_miles"), iGal = idx(cols, "trip_gal");

            double firstMi = Double.NaN, lastMi = Double.NaN;
            double firstGal = Double.NaN, lastGal = Double.NaN;
            double sumDv = 0, maxDv = 0, maxTemp = -999;
            int cntDv = 0, evRows = 0, rowCnt = 0;
            String firstTs = "";

            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) continue;
                String[] c = line.split(",", -1);
                if (c.length < 6) continue;
                rowCnt++;
                if (firstTs.isEmpty() && iTs >= 0 && iTs < c.length) firstTs = c[iTs];

                double mi = getD(c, iMi), gal = getD(c, iGal);
                if (!Double.isNaN(mi)) { if (Double.isNaN(firstMi)) firstMi = mi; lastMi = mi; }
                if (!Double.isNaN(gal)) { if (Double.isNaN(firstGal)) firstGal = gal; lastGal = gal; }

                if (iEv >= 0 && iEv < c.length && "1".equals(c[iEv])) evRows++;
                double dv = getD(c, iDv);
                if (!Double.isNaN(dv) && dv >= 0) { sumDv += dv; cntDv++; if (dv > maxDv) maxDv = dv; }
                double tf = getD(c, iTemp);
                if (!Double.isNaN(tf) && tf > maxTemp) maxTemp = tf;
            }
            if (rowCnt < 2) return null;

            double dMi = (!Double.isNaN(firstMi) && !Double.isNaN(lastMi)) ? Math.max(0.0, lastMi - firstMi) : 0.0;
            double dGal = (!Double.isNaN(firstGal) && !Double.isNaN(lastGal)) ? Math.max(0.0, lastGal - firstGal) : 0.0;

            TripSummary t = new TripSummary();
            t.name = f.getName();
            t.modifiedMs = f.lastModified();
            if (firstTs.length() >= 19) {
                t.date = firstTs.substring(0, 10);
                t.time = firstTs.substring(11, 16);
            } else {
                t.date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(f.lastModified()));
                t.time = new SimpleDateFormat("HH:mm", Locale.US).format(new Date(f.lastModified()));
            }
            t.miles = dMi;
            t.gallons = dGal;
            t.mpg = (dGal > 0.0005 && dMi > 0.02) ? Math.min(99.9, dMi / dGal) : null;
            t.evPct = 100.0 * evRows / rowCnt;
            t.avgDv = cntDv > 0 ? (sumDv / cntDv) : null;
            t.maxDv = cntDv > 0 ? maxDv : null;
            t.maxTempF = maxTemp > -100 ? maxTemp : null;
            t.rows = rowCnt;
            return t;
        } catch (Exception e) { return null; }
    }

    private static int idx(String[] cols, String name) {
        for (int i = 0; i < cols.length; i++) if (name.equals(cols[i].trim())) return i;
        return -1;
    }

    private static double getD(String[] c, int i) {
        if (i < 0 || i >= c.length || c[i] == null || c[i].isEmpty()) return Double.NaN;
        try { return Double.parseDouble(c[i]); } catch (Exception e) { return Double.NaN; }
    }

    private String buildDashboardJson(int days) {
        List<TripSummary> all = parseAllTrips();
        long cutoffMs = (days >= 365) ? 0L : (System.currentTimeMillis() - (days * 86_400_000L));

        double totalLoggedMiles = 0.0;
        for (TripSummary t : all) totalLoggedMiles += t.miles;

        double winMi = 0, winGal = 0, sumEvWeighted = 0, sumDv = 0, maxDv = 0, maxTemp = -999;
        int totalRows = 0, cntDv = 0;
        List<TripSummary> winTrips = new ArrayList<>();
        for (TripSummary t : all) {
            if (t.modifiedMs >= cutoffMs) {
                winTrips.add(t);
                winMi += t.miles;
                winGal += t.gallons;
                sumEvWeighted += t.evPct * t.rows;
                totalRows += t.rows;
                if (t.avgDv != null) { sumDv += t.avgDv; cntDv++; }
                if (t.maxDv != null && t.maxDv > maxDv) maxDv = t.maxDv;
                if (t.maxTempF != null && t.maxTempF > maxTemp) maxTemp = t.maxTempF;
            }
        }

        double estOdo = prefs.getOdoBaseMiles() > 0
                ? prefs.getOdoBaseMiles() + Math.max(0.0, totalLoggedMiles - prefs.getOdoAnchorLoggedMiles())
                : totalLoggedMiles;
        double lastOil = prefs.getLastOilMiles();
        int oilInt = prefs.getOilIntervalMiles();
        Double oilPct = null, milesUntilOil = null;
        String oilStatus = "SET IN SETTINGS";
        if (lastOil > 0 && estOdo > 0) {
            double driven = Math.max(0.0, estOdo - lastOil);
            milesUntilOil = Math.max(0.0, oilInt - driven);
            oilPct = Math.max(0.0, Math.min(100.0, 100.0 * milesUntilOil / oilInt));
            oilStatus = oilPct <= 10 ? "DUE NOW" : (oilPct <= 25 ? "SOON" : "GOOD");
        }

        File[] sniffs = logger.listSniffLogFiles();

        StringBuilder sb = new StringBuilder(6144);
        sb.append("{\"live\":").append(buildLiveJson());
        sb.append(",\"dtc\":").append(buildDtcJson(obd.getLastDtcReport()));
        sb.append(",\"summary\":{");
        sb.append("\"days\":").append(days);
        sb.append(",\"trips\":").append(winTrips.size());
        sb.append(",\"total_archived\":").append(all.size());
        sb.append(",\"miles\":").append(f2(winMi));
        sb.append(",\"gallons\":").append(f3(winGal));
        sb.append(",\"avg_mpg\":").append((winGal > 0.001 && winMi > 0.05) ? f2(winMi / winGal) : "null");
        sb.append(",\"ev_pct\":").append(totalRows > 0 ? f1(sumEvWeighted / totalRows) : "null");
        sb.append(",\"avg_dv\":").append(cntDv > 0 ? f3(sumDv / cntDv) : "null");
        sb.append(",\"max_dv\":").append(cntDv > 0 ? f3(maxDv) : "null");
        sb.append(",\"peak_temp_f\":").append(maxTemp > -100 ? f1(maxTemp) : "null");
        sb.append(",\"odometer\":").append(estOdo > 0 ? f1(estOdo) : "null");
        sb.append(",\"oil_pct\":").append(oilPct != null ? f1(oilPct) : "null");
        sb.append(",\"miles_until_oil\":").append(milesUntilOil != null ? f1(milesUntilOil) : "null");
        sb.append(",\"oil_status\":\"").append(esc(oilStatus)).append("\"");
        sb.append("},\"config\":{");
        sb.append("\"generation\":\"").append(esc(prefs.getGeneration())).append("\"");
        sb.append(",\"car_color_id\":\"").append(esc(prefs.getCarColorId())).append("\"");
        sb.append(",\"car_color_hex\":\"").append(esc(prefs.getCarColorHex())).append("\"");
        sb.append(",\"wheel_style\":\"").append(esc(prefs.getWheelStyle())).append("\"");
        sb.append(",\"use_custom_photo\":").append(prefs.isUsingCustomPhoto() && VehicleRenderer.hasCustomPhotoFile(appCtx));
        sb.append(",\"has_custom_photo\":").append(VehicleRenderer.hasCustomPhotoFile(appCtx));
        sb.append(",\"custom_photo_ver\":").append(prefs.getCustomPhotoVersion());
        sb.append(",\"dash_theme\":\"").append(esc(prefs.getDashTheme())).append("\"");
        sb.append(",\"hud_color\":\"").append(esc(prefs.getHudColorHex())).append("\"");
        sb.append(",\"mirror_mode\":").append(prefs.getMirrorMode());
        sb.append(",\"vehicle_name\":\"").append(esc(prefs.getVehicleName())).append("\"");
        sb.append(",\"vin\":\"").append(esc(prefs.getVin())).append("\"");
        VinDecoder.VinInfo vi = VinDecoder.decodeVin(prefs.getVin());
        sb.append(",\"vin_summary\":\"").append(esc(vi.valid ? vi.summary : "")).append("\"");
        sb.append(",\"ext_paint_code\":\"").append(esc(prefs.getExtPaintCode())).append("\"");
        sb.append(",\"auto_match_vin\":").append(prefs.isAutoMatchVin());
        sb.append(",\"plate\":\"").append(esc(prefs.getPlate())).append("\"");
        sb.append(",\"drivetrain\":\"").append(esc(prefs.getDrivetrain())).append("\"");
        sb.append(",\"fuel_blend\":\"").append(esc(prefs.getFuelBlend())).append("\"");
        sb.append(",\"conn_mode\":\"").append(esc(prefs.getMode())).append("\"");
        sb.append(",\"bt_name\":\"").append(esc(prefs.getBtName())).append("\"");
        sb.append(",\"tcp_host\":\"").append(esc(prefs.getTcpHost())).append("\"");
        sb.append(",\"tcp_port\":").append(prefs.getTcpPort());
        sb.append(",\"bridge_sniffer\":").append(prefs.isBridgeSnifferEnabled());
        sb.append(",\"last_oil_miles\":").append(lastOil > 0 ? f1(lastOil) : "null");
        sb.append(",\"last_oil_date\":\"").append(esc(prefs.getLastOilDate())).append("\"");
        sb.append(",\"oil_interval_miles\":").append(oilInt);
        sb.append(",\"alert_push_url\":\"").append(esc(prefs.getAlertPushUrl())).append("\"");
        sb.append(",\"lan_ip\":\"").append(esc(getLanIp())).append("\"");
        sb.append("},\"sticks\":").append(buildSticksJson(obd.getLatestState()));
        sb.append(",\"top5_0to60\":[");
        List<PerformanceTracker.RunEntry> runs = perf.getTopRuns();
        for (int i = 0; i < runs.size(); i++) {
            PerformanceTracker.RunEntry r = runs.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"rank\":").append(i + 1)
              .append(",\"sec\":").append(f2(r.seconds))
              .append(",\"date\":\"").append(esc(r.date)).append("\"")
              .append(",\"peak_kw\":").append(f1(r.peakKw))
              .append(",\"soc\":").append(f1(r.startSoc))
              .append(",\"dv\":").append(f2(r.peakDeltaV)).append('}');
        }
        sb.append("],\"blend_log\":[");
        List<String> bl = health.getRecentBlendLogLines(8);
        for (int i = 0; i < bl.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(esc(bl.get(i))).append('"');
        }
        sb.append("],\"sniff_logs\":[");
        for (int i = 0; i < sniffs.length; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"name\":\"").append(esc(sniffs[i].getName())).append("\",\"bytes\":").append(sniffs[i].length()).append('}');
        }
        sb.append("],\"trips\":[");
        for (int i = 0; i < winTrips.size(); i++) {
            TripSummary t = winTrips.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"name\":\"").append(esc(t.name)).append("\"");
            sb.append(",\"date\":\"").append(esc(t.date)).append("\"");
            sb.append(",\"time\":\"").append(esc(t.time)).append("\"");
            sb.append(",\"miles\":").append(f2(t.miles));
            sb.append(",\"gallons\":").append(f3(t.gallons));
            sb.append(",\"mpg\":").append(t.mpg != null ? f2(t.mpg) : "null");
            sb.append(",\"ev_pct\":").append(f1(t.evPct));
            sb.append(",\"avg_dv\":").append(t.avgDv != null ? f3(t.avgDv) : "null");
            sb.append(",\"max_dv\":").append(t.maxDv != null ? f3(t.maxDv) : "null");
            sb.append(",\"max_temp_f\":").append(t.maxTempF != null ? f1(t.maxTempF) : "null");
            sb.append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    private String buildDtcJson(ObdEngine.DtcScanReport rep) {
        if (rep == null) return "{\"ok\":false,\"message\":\"Not scanned yet\",\"total\":0,\"modules\":[]}";
        StringBuilder sb = new StringBuilder(1024);
        sb.append("{\"ok\":").append(rep.ok);
        sb.append(",\"timestamp_ms\":").append(rep.timestampMs);
        sb.append(",\"message\":\"").append(esc(rep.message)).append("\"");
        sb.append(",\"total\":").append(rep.totalCodes());
        sb.append(",\"modules\":[");
        for (int i = 0; i < rep.modules.size(); i++) {
            ObdEngine.ModuleDtcResult m = rep.modules.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"id\":\"").append(esc(m.moduleId)).append("\"");
            sb.append(",\"header\":\"").append(esc(m.header)).append("\"");
            sb.append(",\"name\":\"").append(esc(m.moduleName)).append("\"");
            sb.append(",\"responded\":").append(m.responded);
            sb.append(",\"codes\":[");
            for (int j = 0; j < m.codes.size(); j++) {
                ObdEngine.DtcEntry e = m.codes.get(j);
                if (j > 0) sb.append(',');
                sb.append("{\"code\":\"").append(esc(e.code)).append("\"");
                sb.append(",\"kind\":\"").append(esc(e.kind)).append("\"");
                sb.append(",\"desc\":\"").append(esc(e.description)).append("\"}");
            }
            sb.append("]}");
        }
        sb.append("]}");
        return sb.toString();
    }

    private String buildSticksJson(TelemetryState st) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"valid\":").append(st.stickScanValid);
        sb.append(",\"simulated\":").append(st.stickScanSimulated);
        sb.append(",\"timestamp_ms\":").append(st.stickScanTimeMs);
        sb.append(",\"note\":\"").append(esc(st.stickScanNote)).append("\"");
        sb.append(",\"pack_volts\":").append(f1(st.packVolts));
        sb.append(",\"delta_v\":").append(fmtNumOrNull(st.deltaModV));
        sb.append(",\"volts\":[");
        for (int i = 0; i < TelemetryState.STICK_COUNT; i++) {
            if (i > 0) sb.append(',');
            sb.append(fmtNumOrNull(st.stickVolts[i]));
        }
        sb.append("]}");
        return sb.toString();
    }

    private boolean applySettingsJson(String json) {
        if (json == null || json.isEmpty()) return false;
        boolean restartObd = false;

        String gen = jsonStr(json, "generation");
        if (gen != null) {
            if (!gen.equals(prefs.getGeneration())) restartObd = true;
            prefs.setGeneration(gen);
        }
        String cid = jsonStr(json, "car_color_id");
        if (cid != null) prefs.setCarColorId(cid);
        String chex = jsonStr(json, "car_color_hex");
        if (chex != null) prefs.setCarColorHex(chex);
        String wheel = jsonStr(json, "wheel_style");
        if (wheel != null) prefs.setWheelStyle(wheel);
        Boolean useCustom = jsonBool(json, "use_custom_photo");
        if (useCustom != null) prefs.setUsingCustomPhoto(useCustom);
        String theme = jsonStr(json, "dash_theme");
        if (theme != null) prefs.setDashTheme(theme);
        String hudCol = jsonStr(json, "hud_color");
        if (hudCol != null) prefs.setHudColorHex(hudCol);
        Double mir = jsonNum(json, "mirror_mode");
        if (mir != null) prefs.setMirrorMode(mir.intValue());

        String vname = jsonStr(json, "vehicle_name");
        if (vname != null) prefs.setVehicleName(vname);
        String plate = jsonStr(json, "plate");
        if (plate != null) prefs.setPlate(plate);
        String dt = jsonStr(json, "drivetrain");
        if (dt != null) prefs.setDrivetrain(dt);
        String fblend = jsonStr(json, "fuel_blend");
        if (fblend != null) prefs.setFuelBlend(fblend);

        Boolean autoVin = jsonBool(json, "auto_match_vin");
        if (autoVin != null) prefs.setAutoMatchVin(autoVin);

        String vinStr = jsonStr(json, "vin");
        if (vinStr != null) {
            String norm = VinDecoder.normalizeVin(vinStr);
            if (norm.length() == 17) {
                String oldGen = prefs.getGeneration();
                VinDecoder.VinInfo decoded = VinDecoder.applyVinToPrefs(prefs, norm, jsonBool(json, "match_vin") == Boolean.TRUE);
                if (decoded.valid && !decoded.generation.equals(oldGen)) restartObd = true;
            } else if (norm.isEmpty()) {
                prefs.setVin("");
            }
        }
        String extPnt = jsonStr(json, "ext_paint_code");
        if (extPnt != null) {
            if (extPnt.trim().isEmpty()) {
                prefs.setExtPaintCode("");
            } else {
                VinDecoder.applyPaintCodeToPrefs(prefs, extPnt);
            }
        }

        String cmode = jsonStr(json, "conn_mode");
        if (cmode != null && (HudPrefs.MODE_BT.equals(cmode) || HudPrefs.MODE_TCP.equals(cmode) || HudPrefs.MODE_DEMO.equals(cmode))) {
            if (!cmode.equals(prefs.getMode())) restartObd = true;
            prefs.setMode(cmode);
        }
        String tcpHost = jsonStr(json, "tcp_host");
        if (tcpHost != null && !tcpHost.isEmpty()) {
            if (!tcpHost.equals(prefs.getTcpHost())) restartObd = true;
            prefs.setTcpHost(tcpHost);
        }
        Double tcpPort = jsonNum(json, "tcp_port");
        if (tcpPort != null) {
            if (tcpPort.intValue() != prefs.getTcpPort()) restartObd = true;
            prefs.setTcpPort(tcpPort.intValue());
        }
        Boolean sniff = jsonBool(json, "bridge_sniffer");
        if (sniff != null) prefs.setBridgeSnifferEnabled(sniff);

        Double totalLogged = null;
        Double odo = jsonNum(json, "odometer");
        if (odo != null && odo > 0) {
            totalLogged = sumAllLoggedMiles();
            prefs.setOdometerAnchor(odo, totalLogged);
        }
        if (jsonBool(json, "oil_changed_now") == Boolean.TRUE) {
            if (totalLogged == null) totalLogged = sumAllLoggedMiles();
            double curOdo = prefs.getOdoBaseMiles() > 0
                    ? prefs.getOdoBaseMiles() + Math.max(0.0, totalLogged - prefs.getOdoAnchorLoggedMiles())
                    : totalLogged;
            if (curOdo > 0) prefs.setLastOilMiles(curOdo);
            prefs.setLastOilDate(new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));
        }
        Double lastOil = jsonNum(json, "last_oil_miles");
        if (lastOil != null) prefs.setLastOilMiles(lastOil);
        String lastOilDate = jsonStr(json, "last_oil_date");
        if (lastOilDate != null) prefs.setLastOilDate(lastOilDate);
        Double oilInt = jsonNum(json, "oil_interval_miles");
        if (oilInt != null) prefs.setOilIntervalMiles(oilInt.intValue());
        String pushUrl = jsonStr(json, "alert_push_url");
        if (pushUrl != null) prefs.setAlertPushUrl(pushUrl);

        return restartObd;
    }

    private double sumAllLoggedMiles() {
        double sum = 0.0;
        for (TripSummary t : parseAllTrips()) sum += t.miles;
        return sum;
    }

    private String buildLiveJson() {
        TelemetryState st = obd.getLatestState();
        StringBuilder sb = new StringBuilder(512);
        sb.append('{');
        sb.append("\"connected\":").append(st.connected);
        sb.append(",\"btLinkUp\":").append(st.btLinkUp);
        sb.append(",\"ecuAwake\":").append(st.ecuAwake);
        sb.append(",\"demoMode\":").append(st.demoMode);
        sb.append(",\"status\":\"").append(esc(st.statusText)).append("\"");
        sb.append(",\"becmHdr\":\"").append(esc(st.activeBecmHdr)).append("\"");
        sb.append(",\"vin\":\"").append(esc(st.vin)).append("\"");
        sb.append(",\"speedMph\":").append(f2(st.speedMph));
        sb.append(",\"engineRpm\":").append(f1(st.engineRpm));
        sb.append(",\"evMode\":").append(st.isEvMode());
        sb.append(",\"usableSoc\":").append(f1(st.usableSoc));
        sb.append(",\"rawSoc\":").append(f1(st.rawSoc));
        sb.append(",\"packVolts\":").append(f1(st.packVolts));
        sb.append(",\"packAmps\":").append(f2(st.packAmps));
        sb.append(",\"packKw\":").append(f2(st.packKw));
        sb.append(",\"battTempF\":").append(fmtNumOrNull(st.battTempF));
        sb.append(",\"battTempMaxF\":").append(fmtNumOrNull(st.battTempMaxF));
        sb.append(",\"battTempMinF\":").append(fmtNumOrNull(st.battTempMinF));
        sb.append(",\"battTempSpreadF\":").append(fmtNumOrNull(st.battTempSpreadF));
        sb.append(",\"deltaModV\":").append(fmtNumOrNull(st.deltaModV));
        sb.append(",\"mecsTempF\":").append(fmtNumOrNull(st.mecsTempF));
        sb.append(",\"peakMecsTempF\":").append(fmtNumOrNull(st.peakMecsTempF));
        sb.append(",\"mg2TempF\":").append(fmtNumOrNull(st.mg2TempF));
        sb.append(",\"mg1TempF\":").append(fmtNumOrNull(st.mg1TempF));
        sb.append(",\"mecsStatus\":\"").append(esc(st.mecsStatus)).append("\"");
        sb.append(",\"blendDoorStatus\":\"").append(esc(st.blendDoorStatus)).append("\"");
        sb.append(",\"ectF\":").append(fmtNumOrNull(st.ectF));
        sb.append(",\"ltftPct\":").append(fmtNumOrNull(st.ltftPct));
        sb.append(",\"batt12V\":").append(fmtNumOrNull(st.batt12V));
        sb.append(",\"minBatt12V\":").append(fmtNumOrNull(st.minBatt12V));
        sb.append(",\"batt12VStatus\":\"").append(esc(st.batt12VStatus)).append("\"");
        sb.append(",\"zeroToSixtyStatus\":\"").append(esc(st.zeroToSixtyStatus)).append("\"");
        sb.append(",\"lastZeroToSixtySec\":").append(fmtNumOrNull(st.lastZeroToSixtySec));
        sb.append(",\"instMpg\":").append(fmtNumOrNull(st.instMpg));
        sb.append(",\"rollingMpg\":").append(fmtNumOrNull(st.rollingMpg));
        sb.append(",\"tripMpg\":").append(fmtNumOrNull(st.tripMpg));
        sb.append(",\"tripMiles\":").append(f3(st.tripMiles));
        sb.append(",\"loggingActive\":").append(st.loggingActive);
        sb.append(",\"logRowCount\":").append(st.logRowCount);
        sb.append('}');
        return sb.toString();
    }

    private String buildLogsJson() {
        File[] files = logger.listTripCsvFiles();
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            if (i > 0) sb.append(',');
            sb.append("{\"name\":\"").append(esc(f.getName())).append("\",\"bytes\":").append(f.length())
                    .append(",\"url\":\"/logs/").append(esc(f.getName())).append("\"}");
        }
        sb.append(']');
        return sb.toString();
    }

    private void writeAsset(OutputStream out, String assetName, String contentType) throws IOException {
        AssetManager am = appCtx.getAssets();
        try (InputStream is = am.open(assetName)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            byte[] data = bos.toByteArray();
            String hdr = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: " + contentType + "\r\n"
                    + "Content-Length: " + data.length + "\r\n"
                    + "Cache-Control: " + (contentType.startsWith("image/") ? "public, max-age=3600" : "no-cache") + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(hdr.getBytes(StandardCharsets.US_ASCII));
            out.write(data);
            out.flush();
        }
    }

    private static void writeResponse(OutputStream out, String status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Cache-Control: no-cache\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static void writeFileResponse(OutputStream out, File f, String mime) throws IOException {
        String hdr = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + mime + "\r\n"
                + "Content-Disposition: attachment; filename=\"" + f.getName() + "\"\r\n"
                + "Content-Length: " + f.length() + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) out.write(buf, 0, n);
        }
        out.flush();
    }

    private static void writeInlineFileResponse(OutputStream out, File f, String mime) throws IOException {
        String hdr = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + mime + "\r\n"
                + "Content-Length: " + f.length() + "\r\n"
                + "Cache-Control: no-cache\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) out.write(buf, 0, n);
        }
        out.flush();
    }

    private static String jsonStr(String json, String key) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"").matcher(json);
        if (!m.find()) return null;
        return m.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static Double jsonNum(String json, String key) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").matcher(json);
        if (!m.find()) return null;
        try { return Double.parseDouble(m.group(1)); } catch (Exception e) { return null; }
    }

    private static Boolean jsonBool(String json, String key) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(true|false)").matcher(json);
        if (!m.find()) return null;
        return "true".equals(m.group(1));
    }

    private static String f1(double v) { return String.format(Locale.US, "%.1f", v); }
    private static String f2(double v) { return String.format(Locale.US, "%.2f", v); }
    private static String f3(double v) { return String.format(Locale.US, "%.3f", v); }
    private static String fmtNumOrNull(float v) {
        if (Float.isNaN(v)) return "null";
        if (Float.isInfinite(v)) return "99.9";
        return String.format(Locale.US, "%.2f", Math.min(99.9f, v));
    }
    private static String esc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
