package dev.vivitune.android;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.TrafficStats;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Collections;

public final class VpnTile extends TileService implements SharedPreferences.OnSharedPreferenceChangeListener {
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::render;
    private SharedPreferences prefs;
    private boolean listening;
    private String server;
    private long timestamp, rx, tx;

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("vpn", MODE_PRIVATE);
    }

    @Override public void onStartListening() {
        super.onStartListening();
        listening = true;
        prefs.registerOnSharedPreferenceChangeListener(this);
        refresh();
    }

    @Override public void onStopListening() {
        listening = false;
        prefs.unregisterOnSharedPreferenceChangeListener(this);
        timer.removeCallbacks(tick);
        super.onStopListening();
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        if (!listening) return;
        if ("status".equals(key) || "chosen".equals(key) || "fastest".equals(key) ||
                "cache".equals(key) || "link".equals(key) || "autoOverrides".equals(key)) refresh();
    }

    private String serverName() {
        String link = prefs.getString("link", "");
        String name;
        if (link.startsWith("vless://") && link.length() > 8) {
            name = Uri.parse(link).getFragment();
            if (name == null || name.trim().isEmpty()) return "VLESS";
        } else {
            if (link.isEmpty() || !link.equals(prefs.getString("cacheUrl", ""))) return null;
            JSONArray rows = ServerScan.read(prefs, "cache").optJSONArray("servers");
            if (rows == null) return null;
            JSONObject chosen = ServerScan.initial(rows, prefs, !TunnelService.isRunning() && prefs.getBoolean("fastest", false));
            if (chosen == null) return null;
            name = chosen.optString("name");
        }
        return tileName(name);
    }

    static String tileName(String name) {
        name = name.replaceAll("[\\p{Cntrl}\\p{Cf}⭐✨⚡📱\\uFE0F]", "").replaceAll(" +", " ").trim();
        return name.isEmpty() || name.contains("://") || name.length() > 128 ? "Сервер" : name;
    }

    private void refresh() {
        timer.removeCallbacks(tick);
        timestamp = 0;
        server = serverName();
        render();
    }

    private void render() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean active = TunnelService.isRunning();
        String label = server == null ? "ViviTune" : server;
        String detail = active ? prefs.getString("status", "Подключено") : "Отключено";
        if (active) {
            long now = SystemClock.elapsedRealtime();
            int uid = android.os.Process.myUid();
            long down = TrafficStats.getUidRxBytes(uid), up = TrafficStats.getUidTxBytes(uid);
            if (timestamp > 0 && now > timestamp && rx >= 0 && tx >= 0 && down >= rx && up >= tx) {
                detail = speed(down - rx, up - tx, now - timestamp);
            }
            rx = down;
            tx = up;
            timestamp = now;
            timer.postDelayed(tick, 1000);
        }
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setContentDescription((server == null ? "" : "ViviTune, ") + label + ", " + detail);
        if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle(detail);
        else if (active) label += " " + detail;
        tile.setLabel(label);
        tile.updateTile();
    }

    static String speed(long down, long up, long millis) {
        long rx = down * 1000 / millis, tx = up * 1000 / millis;
        long max = Math.max(rx, tx);
        int unit = max >= 1000000 ? 1000000 : max >= 1000 ? 1000 : 1;
        String suffix = unit == 1 ? "Б/с" : unit == 1000 ? "КБ/с" : "МБ/с";
        return "↓" + rate(rx, unit) + " ↑" + rate(tx, unit) + " " + suffix;
    }

    private static String rate(long bytes, int unit) {
        long tenths = Math.round(bytes * 10.0 / unit);
        if (tenths < 100 && tenths % 10 != 0) return tenths / 10 + "," + tenths % 10;
        return Long.toString(Math.round(bytes / (double) unit));
    }

    @Override public void onClick() {
        if (isLocked()) unlockAndRun(this::toggle);
        else toggle();
    }

    private void toggle() {
        boolean start = !TunnelService.isRunning();
        if (start && MainActivity.pendingBeforeConnect > 0) {
            Toast.makeText(this, "Подождите, пока ViviTune завершит проверку или обновление", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean needsProfile = start && !MainActivity.validProfile(prefs.getString("link", ""));
        boolean emptyRoute = prefs.getBoolean("selected", false) &&
                prefs.getStringSet("packages", Collections.emptySet()).isEmpty();
        try {
            if (!start || (!needsProfile && !emptyRoute && serverName() != null && VpnService.prepare(this) == null)) {
                TunnelService.setEnabled(this, start);
                return;
            }
        } catch (IllegalStateException | SecurityException denied) {
            // Some Android builds require a visible activity to start the tunnel.
        }
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (needsProfile) open.setAction(MainActivity.SETUP_PROFILE);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 2, open, PendingIntent.FLAG_IMMUTABLE));
        } else startActivityAndCollapse(open);
    }
}
