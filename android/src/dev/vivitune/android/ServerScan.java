package dev.vivitune.android;

import android.content.SharedPreferences;
import android.os.SystemClock;
import io.nekohasekai.engine.*;
import io.nekohasekai.libbox.CommandServer;
import org.json.*;
import java.util.*;
import java.util.regex.Pattern;

final class ServerScan {
    private static final Pattern MOBILE = Pattern.compile("(?<!\\p{L})(?:mobile|lte|мобильн\\p{L}*)(?!\\p{L})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private final Probe probe = Engine.newProbe();
    private final JSONObject delays, tcp;
    final boolean manual;
    volatile String progress = "Проверка…";
    volatile boolean cancelled;
    String best = "";
    int bestMs = Integer.MAX_VALUE;

    ServerScan(SharedPreferences prefs, boolean manual) {
        this.manual = manual;
        delays = manual ? new JSONObject() : read(prefs, "delays");
        tcp = new JSONObject();
    }

    static JSONObject read(SharedPreferences prefs, String key) {
        try { return new JSONObject(prefs.getString(key, "{}")); }
        catch (JSONException e) { return new JSONObject(); }
    }

    static boolean mobile(String name) {
        return MOBILE.matcher(name).find();
    }

    static boolean eligible(String name, String key, Set<String> overrides) {
        return mobile(name) == overrides.contains(key);
    }

    static Set<String> overrides(SharedPreferences prefs) {
        return prefs.getStringSet("autoOverrides", Collections.emptySet());
    }

    static JSONObject initial(JSONArray rows, SharedPreferences prefs, boolean auto) {
        String wanted = prefs.getString("chosen", "");
        JSONObject first = null;
        Set<String> overrides = overrides(prefs);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || !row.has("out")) continue;
            String key = row.optString("key");
            if (auto && !eligible(row.optString("name"), key, overrides)) continue;
            if (key.equals(wanted)) return row;
            if (first == null) first = row;
        }
        return first;
    }

    void cancel() {
        cancelled = true;
        probe.cancel();
    }

    void run(JSONArray rows, CommandServer server, Set<String> overrides, String exclude) throws Exception {
        long end = SystemClock.elapsedRealtime() + 20000;
        try {
            for (int i = 0; i < rows.length() && !cancelled; i++) {
                JSONObject row = rows.getJSONObject(i);
                if (!row.has("out")) continue;
                String key = row.getString("key");
                boolean allowed = eligible(row.getString("name"), key, overrides);
                if (!manual && (!allowed || key.equals(exclude))) continue;
                int timeout = manual ? 4500 : (int)Math.min(4500, end - SystemClock.elapsedRealtime());
                if (timeout <= 0) break;
                progress = "Проверка " + (i + 1) + " из " + rows.length();
                JSONObject out = row.getJSONObject("out");
                if (server == null) out = TunnelService.tune(new JSONObject(out.toString()));
                Latency result = probe.measure(server, out.toString(), manual, timeout);
                if (cancelled) return;
                int ms = result.getHttps();
                delays.put(key, ms);
                if (manual) tcp.put(key, result.getTcp() == 0 ? null : result.getTcp());
                if (allowed && ms > 0 && ms < bestMs) { bestMs = ms; best = key; }
            }
        } finally {
            probe.cancel();
        }
    }

    SharedPreferences.Editor results(SharedPreferences prefs) {
        if (delays.length() == 0) return prefs.edit();
        SharedPreferences.Editor edit = prefs.edit().putString("delays", delays.toString());
        if (manual) edit.putString("tcp", tcp.toString());
        return edit;
    }
}
