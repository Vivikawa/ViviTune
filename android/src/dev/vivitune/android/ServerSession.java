package dev.vivitune.android;

import android.content.SharedPreferences;
import io.nekohasekai.engine.Engine;
import org.json.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

final class ServerSession implements AutoCloseable {
    final int port;
    final String secret = UUID.randomUUID().toString();
    final List<String> keys = new ArrayList<>();
    final JSONArray outbounds = new JSONArray();
    final SharedPreferences prefs;
    final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private int current, failures;
    private volatile boolean closed;
    private boolean scanning;

    ServerSession(SharedPreferences prefs, JSONObject cache) throws Exception {
        this.prefs = prefs;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        JSONArray rows = cache.getJSONArray("servers"), tags = new JSONArray();
        String wanted = prefs.getString("chosen", "");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i), out = row.optJSONObject("out");
            if (out == null) continue;
            String key = row.getString("key"), tag = "s" + keys.size();
            if (key.equals(wanted)) current = keys.size();
            keys.add(key);
            tags.put(tag);
            outbounds.put(TunnelService.tune(out).put("tag", tag));
        }
        if (keys.isEmpty()) throw new IllegalArgumentException();
        outbounds.put(new JSONObject().put("type","selector").put("tag","proxy")
            .put("outbounds",tags).put("default","s" + current).put("interrupt_exist_connections",true));
    }

    void start() {
        prefs.edit().putString("chosen", keys.get(current)).remove("serverNotice").apply();
        if (prefs.getBoolean("fastest", false)) scan();
        worker.scheduleWithFixedDelay(this::watch, 30, 30, TimeUnit.SECONDS);
    }

    void pick(String key) {
        int index = keys.indexOf(key);
        if (!closed && index >= 0) worker.execute(() -> select(index));
    }

    private void select(int index) {
        try {
            Engine.serverAction(port, secret, "s" + index, true);
            if (closed) return;
            current = index; failures = 0;
            prefs.edit().putString("chosen",keys.get(index)).remove("serverNotice").apply();
        } catch (Exception e) { notice("Не удалось переключить сервер"); }
    }

    private int delay(int index) {
        try { return (int) Engine.serverAction(port, secret, "s" + index, false); }
        catch (Exception e) { return -1; }
    }
    private void notice(String value) {
        if (!closed) prefs.edit().putString("serverNotice", value).apply();
    }
    synchronized void scan() {
        if (closed || scanning) return;
        scanning = true;
        worker.execute(() -> {
            try {
                JSONObject delays = new JSONObject();
                int fastest = -1, best = Integer.MAX_VALUE;
                for (int i = 0; i < keys.size() && !closed; i++) {
                    int ms = delay(i);
                    if (closed) return;
                    delays.put(keys.get(i),ms);

                    if (ms > 0 && ms < best) { best = ms; fastest = i; }
                }
                if (closed) return;
                prefs.edit().putString("delays", delays.toString()).apply();
                if (fastest >= 0 && fastest != current && prefs.getBoolean("fastest",false)) select(fastest);
            } catch (JSONException ignored) {
            } finally { synchronized (this) { scanning = false; } }
        });
    }
    private void watch() {
        if (closed) return;
        if (delay(current) > 0) { failures = 0; notice(""); return; }
        if (++failures < 3) return;
        failures = 0;
        notice("Сервер не отвечает");
        if (prefs.getBoolean("fastest",false)) scan();
    }
    @Override public synchronized void close() {
        closed = true;
        worker.shutdownNow();
    }
}
