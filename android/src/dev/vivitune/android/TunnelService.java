package dev.vivitune.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.nekohasekai.engine.Engine;
import io.nekohasekai.libbox.CommandServer;
import io.nekohasekai.libbox.CommandServerHandler;
import io.nekohasekai.libbox.Libbox;
import io.nekohasekai.libbox.OverrideOptions;
import io.nekohasekai.libbox.SetupOptions;
import io.nekohasekai.libbox.SystemProxyStatus;

public final class TunnelService extends VpnService implements CommandServerHandler {
    private static final String START = "dev.vivitune.android.START";
    private static final String STOP = "dev.vivitune.android.STOP";
    private static final String CHANNEL = "tunnel";
    private static final String CONNECTING = "Подключение…";
    private static final String CONNECTED = "Подключено";
    private static final String STOPPING = "Отключение…";
    private static final String STOPPED = "Отключено";
    private static final ExecutorService ENGINE = Executors.newSingleThreadExecutor();
    private static volatile TunnelService active;
    static long txBase, rxBase, startedAt;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int latestStartId;
    private boolean destroyed;
    private CommandServer server;
    private Platform platform;
    private volatile ServerSession servers;
    static ServerSession servers() {
        TunnelService s = active;
        return s == null ? null : s.servers;
    }

    public static boolean isRunning() {
        return active != null;
    }

    static void setEnabled(Context context, boolean enabled) {
        Intent intent = new Intent(context, TunnelService.class);
        if (enabled) context.startForegroundService(intent.setAction(START));
        else context.startService(intent.setAction(STOP));
    }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "VPN", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        latestStartId = startId;
        String action = intent == null ? null : intent.getAction();
        if (START.equals(action)) {
            int uid = android.os.Process.myUid();
            txBase = android.net.TrafficStats.getUidTxBytes(uid);
            rxBase = android.net.TrafficStats.getUidRxBytes(uid);
            startedAt = android.os.SystemClock.elapsedRealtime();
            active = this;
            try {
                startForeground(1, notification(CONNECTING));
            } catch (RuntimeException e) {
                stop(startId, "Android запретил запуск VPN");
                return START_NOT_STICKY;
            }
            status(CONNECTING);
            ENGINE.execute(() -> connect(startId));
        } else {
            stop(startId, STOPPED);
        }
        return START_NOT_STICKY;
    }

    private Notification notification(String message) {
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), flags);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, TunnelService.class).setAction(STOP), flags);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle("ViviTune").setContentText(message)
                .setSmallIcon(android.R.drawable.ic_lock_lock).setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Отключить", stop).build())
                .setOnlyAlertOnce(true).setOngoing(true).build();
    }

    private void status(String value) {
        getSharedPreferences("vpn", MODE_PRIVATE).edit().putString("status", value).apply();
    }

    private void connect(int startId) {
        String failure = "Не удалось запустить VPN";
        try {
            if (prepare(this) != null) {
                finishAttempt(startId, "Требуется разрешение на VPN");
                return;
            }
            if (server == null) {
                String link = getSharedPreferences("vpn", MODE_PRIVATE).getString("link", "");
                failure = "Проверьте параметры VLESS-ссылки";
                android.content.SharedPreferences prefs = getSharedPreferences("vpn", MODE_PRIVATE);
                JSONArray outbounds;
                ServerSession session = null;
                if (link.startsWith("http://") || link.startsWith("https://")) {
                    failure = "Проверьте подписку и выбор серверов для авто";
                    if (!link.equals(prefs.getString("cacheUrl", ""))) throw new IllegalArgumentException();
                    session = new ServerSession(prefs, new JSONObject(prefs.getString("cache", "{}")));
                    outbounds = session.outbounds;
                } else {
                    outbounds = new JSONArray().put(tune(new JSONObject(Engine.decode(link))));
                }
                String config = config(outbounds);
                failure = "Не удалось подготовить VPN";
                File base = getNoBackupFilesDir();
                File snapshot = new File(base, "configuration.json");
                Files.deleteIfExists(snapshot.toPath());
                SetupOptions setup = new SetupOptions();
                setup.setBasePath(base.getAbsolutePath());
                setup.setWorkingPath(base.getAbsolutePath());
                setup.setTempPath(getCacheDir().getAbsolutePath());
                setup.setFixAndroidStack(Build.VERSION.SDK_INT >= 28);
                setup.setCrashReportSource("Android");
                Libbox.setup(setup);
                failure = "Конфигурация VPN не поддерживается";
                Libbox.checkConfig(config);
                failure = "Не удалось открыть VPN. Проверьте сеть и выбор приложений";
                platform = new Platform(this);
                server = new CommandServer(this, platform);
                try {
                    server.startOrReloadService(config, new OverrideOptions());
                    if (session != null) {
                        session.start(server);
                        servers = session;
                    }
                } finally {
                    Files.deleteIfExists(snapshot.toPath());
                }
            }
            main.post(() -> {
                if (!destroyed && latestStartId == startId) {
                    status(CONNECTED);
                    getSystemService(NotificationManager.class).notify(1, notification(CONNECTED));
                }
            });
        } catch (Exception | LinkageError e) {
            finishAttempt(startId, failure);
        }
    }

    static JSONObject tune(JSONObject outbound) throws Exception {
        outbound.put("tag", "proxy");
        if ("vless".equals(outbound.optString("type")) && !outbound.has("packet_encoding")) outbound.put("packet_encoding", "xudp");
        JSONObject transport = outbound.optJSONObject("transport");
        if (transport != null && "grpc".equals(transport.optString("type"))) {
            if (!transport.has("idle_timeout")) transport.put("idle_timeout", "5s");
            if (!transport.has("ping_timeout")) transport.put("ping_timeout", "5s");
        }
        return outbound;
    }

    static String config(JSONArray outbounds) throws Exception {
        JSONObject tls = new JSONObject().put("enabled", true).put("server_name", "dns.quad9.net");
        JSONObject bootstrap = new JSONObject().put("type", "https").put("tag", "bootstrap")
                .put("server", "9.9.9.9").put("tls", tls);
        JSONObject tunneled = new JSONObject().put("type", "https").put("tag", "vpn-dns")
                .put("server", "9.9.9.9").put("tls", tls).put("detour", "proxy");
        JSONObject dns = new JSONObject().put("servers", new JSONArray().put(bootstrap).put(tunneled))
                .put("final", "vpn-dns").put("strategy", "ipv4_only");
        JSONObject tun = new JSONObject().put("type", "tun").put("tag", "tun-in")
                .put("address", new JSONArray().put("172.19.0.1/30").put("fdfe:dcba:9876::1/126"))
                .put("dns_address", new JSONArray().put("172.19.0.2").put("fdfe:dcba:9876::2"))
                .put("stack", "gvisor").put("mtu", 1400).put("auto_route", true);
        JSONObject route = new JSONObject().put("final", "proxy").put("auto_detect_interface", true)
                .put("default_domain_resolver", "bootstrap").put("rules",
                        new JSONArray().put(new JSONObject().put("port", 53).put("action", "hijack-dns")));
        return new JSONObject().put("log", new JSONObject().put("disabled", true)).put("dns", dns)
                .put("inbounds", new JSONArray().put(tun)).put("outbounds", outbounds)
                .put("route", route).toString();
    }

    private void closeEngine() {
        ServerSession session = servers;
        servers = null;
        if (session != null) session.close();
        if (server != null) {
            try { server.closeService(); } catch (Exception ignored) {}
            server.close();
            server = null;
        }
        if (platform != null) {
            try { platform.close(); } catch (Exception ignored) {}
            platform = null;
        }
    }

    private void stop(int startId, String message) {
        status(STOPPING);
        ENGINE.execute(() -> finishAttempt(startId, message));
    }

    private void finishAttempt(int startId, String message) {
        closeEngine();
        main.post(() -> {
            if (destroyed || latestStartId != startId) return;
            if (active == this) active = null;
            status(message);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelfResult(startId);
        });
    }

    @Override public void onRevoke() {
        main.post(() -> {
            if (!destroyed) stop(latestStartId, "Разрешение на VPN отозвано");
        });
    }

    @Override public void onDestroy() {
        destroyed = true;
        if (active == this) {
            active = null;
            status(STOPPED);
        }
        ENGINE.execute(this::closeEngine);
        super.onDestroy();
    }

    @Override public void serviceStop() {
        main.post(() -> {
            if (!destroyed) stop(latestStartId, STOPPED);
        });
    }
    @Override public void serviceReload() throws Exception { throw new UnsupportedOperationException(); }
    @Override public SystemProxyStatus getSystemProxyStatus() { return new SystemProxyStatus(); }
    @Override public void setSystemProxyEnabled(boolean enabled) throws Exception { throw new UnsupportedOperationException(); }
    @Override public void triggerNativeCrash() throws Exception { throw new UnsupportedOperationException(); }
    @Override public void writeDebugMessage(String message) {}
    @Override public int connectSSHAgent() { return -1; }
}
