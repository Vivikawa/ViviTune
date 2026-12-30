package dev.vivitune.android;

import android.content.SharedPreferences;
import io.nekohasekai.engine.*;
import io.nekohasekai.libbox.CommandServer;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

final class ServerSession implements AutoCloseable {
    private final List<String> keys = new ArrayList<>();
    private final JSONArray rows;
    final JSONArray outbounds = new JSONArray();
    private final SharedPreferences prefs;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private CommandServer server;
    private int current, failures;
    private boolean closed;
    private Probe watchProbe;
    volatile ServerScan scan;

    ServerSession(SharedPreferences prefs, JSONObject cache) throws Exception {
        this.prefs = prefs;
        rows = cache.getJSONArray("servers");
        JSONObject chosen = ServerScan.initial(rows, prefs, prefs.getBoolean("fastest", false));
        if (chosen == null) throw new IllegalArgumentException();
        JSONArray tags = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i), out = row.optJSONObject("out");
            if (out == null) continue;
            String tag = "s" + keys.size();
            keys.add(row.getString("key"));
            tags.put(tag);
            outbounds.put(TunnelService.tune(out).put("tag", tag));
        }
        current = keys.indexOf(chosen.getString("key"));
        outbounds.put(new JSONObject().put("type","selector").put("tag","proxy")
            .put("outbounds",tags).put("default","s" + current).put("interrupt_exist_connections",true));
        outbounds.put(new JSONObject().put("type","direct").put("tag","tcp-check"));
    }

    void start(CommandServer server) {
        this.server = server;
        prefs.edit().putString("chosen", keys.get(current)).remove("serverNotice").apply();
        if (prefs.getBoolean("fastest", false)) scan(false, "");
        else worker.execute(this::watch);
        worker.scheduleWithFixedDelay(this::watch, 30, 30, TimeUnit.SECONDS);
    }

    synchronized void pick(String key) {
        int index = keys.indexOf(key);
        if (closed || index < 0) return;
        if (scan != null) scan.cancel();
        if (watchProbe != null) { watchProbe.cancel(); watchProbe = null; }
        worker.execute(() -> { if (select(index)) watch(); });
    }

    private synchronized boolean select(int index) {
        if (closed || index < 0) return false;
        if (!Engine.selectServer(server, "s" + index)) {
            notice("Не удалось переключить сервер");
            return false;
        }
        current = index;
        failures = 0;
        prefs.edit().putString("chosen",keys.get(index)).remove("serverNotice").apply();
        return true;
    }

    private void notice(String value) {
        if (!closed) prefs.edit().putString("serverNotice", value).apply();
    }

    synchronized void scan(boolean manual, String exclude) {
        if (closed || scan != null) return;
        if (watchProbe != null) { watchProbe.cancel(); watchProbe = null; }
        ServerScan check = new ServerScan(prefs, manual);
        scan = check;
        worker.execute(() -> {
            try {
                check.run(rows, server, ServerScan.overrides(prefs), exclude);
                synchronized (this) {
                    if (closed) return;
                    check.results(prefs).apply();
                    if (check.cancelled || !prefs.getBoolean("fastest",false)) return;
                    if (check.best.isEmpty()) notice("Нет ответа от серверов для автовыбора");
                    else if (check.best.equals(keys.get(current)) || select(keys.indexOf(check.best))) {
                        failures = 0;
                        notice("HTTPS " + check.bestMs + " мс");
                    }
                }
            } catch (Exception e) {
                synchronized (this) { notice("Не удалось проверить серверы"); }
            } finally {
                scan = null;
            }
        });
    }

    private void watch() {
        Probe probe;
        synchronized (this) {
            if (closed || scan != null) return;
            watchProbe = probe = Engine.newProbe();
        }
        int delay = probe.measure(server, outbounds.optJSONObject(current).toString(), false, 4500).getHttps();
        synchronized (this) {
            probe.cancel();
            if (watchProbe != probe) return;
            watchProbe = null;
            if (closed || scan != null) return;
            if (delay > 0) { failures = 0; notice("HTTPS " + delay + " мс"); return; }
            if (++failures < 3) { notice("Нет ответа по HTTPS, повторим проверку"); return; }
            failures = 0;
            notice("Сервер не отвечает");
            if (prefs.getBoolean("fastest", false)) scan(false, keys.get(current));
        }
    }

    @Override public synchronized void close() {
        closed = true;
        if (scan != null) scan.cancel();
        if (watchProbe != null) watchProbe.cancel();
        worker.shutdownNow();
    }
}
