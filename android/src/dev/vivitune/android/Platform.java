package dev.vivitune.android;

import android.content.SharedPreferences;
import android.net.*;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.system.OsConstants;
import io.nekohasekai.libbox.*;
import io.nekohasekai.libbox.NetworkInterface;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.*;

final class Platform implements PlatformInterface, AutoCloseable {
    private final TunnelService service;
    private final ConnectivityManager connectivity;
    private ParcelFileDescriptor tun;
    private volatile ConnectivityManager.NetworkCallback monitor;
    private HandlerThread monitorThread;

    Platform(TunnelService service) {
        this.service = service;
        connectivity = service.getSystemService(ConnectivityManager.class);
    }

    @Override public boolean usePlatformAutoDetectInterfaceControl() { return true; }

    @Override public void autoDetectInterfaceControl(int fd) throws Exception {
        if (!service.protect(fd)) throw new IOException("Android отклонил защиту сокета VPN");
    }

    @Override public synchronized int openTun(TunOptions options) throws Exception {
        if (tun != null) throw new IOException("VPN уже открыт");
        VpnService.Builder builder = service.new Builder().setSession("ViviTune").setMtu(options.getMTU());
        addAddresses(builder, options.getInet4Address());
        addAddresses(builder, options.getInet6Address());
        builder.addRoute("0.0.0.0", 0);
        builder.addRoute("::", 0);
        StringIterator dns = options.getDNSServerAddress();
        while (dns.hasNext()) builder.addDnsServer(dns.next());

        SharedPreferences prefs = service.getSharedPreferences("vpn", 0);
        if (prefs.getBoolean("selected", false)) {
            Set<String> packages = prefs.getStringSet("packages", Collections.emptySet());
            if (packages.isEmpty()) throw new IOException("Выберите хотя бы одно приложение");
            for (String name : packages) builder.addAllowedApplication(name);
        }
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false);
        tun = builder.establish();
        if (tun == null) throw new IOException("Android отозвал разрешение VPN");
        // libbox duplicates this descriptor. Keep the Java-owned original until shutdown.
        return tun.getFd();
    }

    private static void addAddresses(VpnService.Builder builder, RoutePrefixIterator addresses) {
        while (addresses.hasNext()) {
            RoutePrefix prefix = addresses.next();
            builder.addAddress(prefix.address(), prefix.prefix());
        }
    }

    @Override public synchronized void startDefaultInterfaceMonitor(InterfaceUpdateListener listener) {
        if (monitor != null) throw new IllegalStateException("Network monitor already started");
        NetworkRequest request = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build();
        monitorThread = new HandlerThread("ViviTune-network");
        monitorThread.start();
        Handler handler = new Handler(monitorThread.getLooper());
        monitor = new ConnectivityManager.NetworkCallback() {
            private Network current;
            private boolean metered;

            @Override public void onAvailable(Network network) { current = network; }

            @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                if (network.equals(current)) {
                    metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
                }
            }

            @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
                if (this != monitor || !network.equals(current)) return;
                String name = properties.getInterfaceName();
                if (name == null) return;
                try {
                    java.net.NetworkInterface iface = java.net.NetworkInterface.getByName(name);
                    if (iface != null) listener.updateDefaultInterface(name, iface.getIndex(), metered, false);
                } catch (SocketException e) {
                    android.util.Log.w("ViviTune", "Network interface disappeared", e);
                }
            }

            @Override public void onLost(Network network) {
                if (this != monitor || !network.equals(current)) return;
                current = null;
                listener.updateDefaultInterface("", -1, false, false);
            }
        };
        try {
            if (Build.VERSION.SDK_INT >= 31) connectivity.registerBestMatchingNetworkCallback(request, monitor, handler);
            else connectivity.requestNetwork(request, monitor, handler);
        } catch (RuntimeException e) {
            monitor = null;
            monitorThread.quitSafely();
            monitorThread = null;
            throw e;
        }
    }

    @Override public synchronized void closeDefaultInterfaceMonitor(InterfaceUpdateListener ignored) {
        if (monitor == null) return;
        ConnectivityManager.NetworkCallback callback = monitor;
        monitor = null;
        try {
            connectivity.unregisterNetworkCallback(callback);
        } finally {
            monitorThread.quitSafely();
            monitorThread = null;
        }
    }

    @Override public synchronized void close() throws IOException {
        try {
            closeDefaultInterfaceMonitor(null);
        } finally {
            if (tun != null) {
                tun.close();
                tun = null;
            }
        }
    }

    @Override public NetworkInterfaceIterator getInterfaces() throws Exception {
        List<NetworkInterface> result = new ArrayList<>();
        for (Network network : connectivity.getAllNetworks()) {
            LinkProperties link = connectivity.getLinkProperties(network);
            NetworkCapabilities caps = connectivity.getNetworkCapabilities(network);
            if (link == null || link.getInterfaceName() == null || caps == null ||
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
            java.net.NetworkInterface iface = java.net.NetworkInterface.getByName(link.getInterfaceName());
            if (iface == null) continue;
            NetworkInterface item = new NetworkInterface();
            item.setName(iface.getName());
            item.setIndex(iface.getIndex());
            item.setMTU(iface.getMTU());
            List<String> addresses = new ArrayList<>(), dns = new ArrayList<>(), gateways = new ArrayList<>();
            for (LinkAddress address : link.getLinkAddresses()) {
                String host = InetAddress.getByAddress(address.getAddress().getAddress()).getHostAddress();
                addresses.add(host + "/" + address.getPrefixLength());
            }
            for (InetAddress server : link.getDnsServers()) dns.add(server.getHostAddress());
            for (RouteInfo route : link.getRoutes()) {
                InetAddress gateway = route.getGateway();
                if (route.isDefaultRoute() && gateway != null && !gateway.isAnyLocalAddress()) gateways.add(gateway.getHostAddress());
            }
            item.setAddresses(strings(addresses));
            item.setDNSServer(strings(dns));
            item.setGateway(strings(gateways));
            item.setFlags(OsConstants.IFF_UP | OsConstants.IFF_RUNNING);
            int type = Libbox.InterfaceTypeOther;
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) type = Libbox.InterfaceTypeWIFI;
            else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) type = Libbox.InterfaceTypeCellular;
            else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) type = Libbox.InterfaceTypeEthernet;
            item.setType(type);
            item.setMetered(!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
            result.add(item);
        }
        Iterator<NetworkInterface> iter = result.iterator();
        return new NetworkInterfaceIterator() {
            public boolean hasNext() { return iter.hasNext(); }
            public NetworkInterface next() { return iter.next(); }
        };
    }

    private static StringIterator strings(List<String> list) {
        Iterator<String> iter = list.iterator();
        return new StringIterator() {
            public boolean hasNext() { return iter.hasNext(); }
            public String next() { return iter.next(); }
            public int len() { return list.size(); }
        };
    }

    @Override public ConnectionOwner findConnectionOwner(int protocol, String src, int sport, String dst, int dport) throws Exception {
        ConnectionOwner owner;
        if (Build.VERSION.SDK_INT >= 29) {
            int uid = connectivity.getConnectionOwnerUid(protocol, new InetSocketAddress(src, sport), new InetSocketAddress(dst, dport));
            if (uid < 0) throw new IOException("Connection owner unavailable");
            owner = new ConnectionOwner();
            owner.setUserId(uid);
        } else {
            owner = Libbox.findConnectionOwner(protocol, src, sport, dst, dport);
        }
        String[] packages = service.getPackageManager().getPackagesForUid(owner.getUserId());
        if (packages != null && packages.length > 0) {
            owner.setUserName(packages[0]);
            owner.setAndroidPackageNames(strings(Arrays.asList(packages)));
        }
        return owner;
    }

    @Override public boolean underNetworkExtension() { return false; }
    @Override public boolean underAppStore() { return false; } // Direct APK distribution via GitHub.
    @Override public boolean includeAllNetworks() { return false; }
    @Override public WIFIState readWIFIState() { return null; }
    @Override public LocalDNSTransport localDNSTransport() { return null; }
    @Override public void clearDNSCache() {}
    @Override public void registerMyInterface(String name) {}
    @Override public void sendNotification(Notification notification) {}
    @Override public void cancelNotification(String id, int type) {}
    @Override public void startNeighborMonitor(NeighborUpdateListener listener) { throw new UnsupportedOperationException(); }
    @Override public void closeNeighborMonitor(NeighborUpdateListener listener) {}
    @Override public boolean usePlatformShell() { return false; }
    @Override public void checkPlatformShell() { throw new UnsupportedOperationException(); }
    @Override public ShellSession openShellSession(PlatformUser user, String command, StringIterator env, String term, int rows, int cols) { throw new UnsupportedOperationException(); }
    @Override public PlatformUser lookupUser(String name) { throw new UnsupportedOperationException(); }
    @Override public String lookupSFTPServer() { throw new UnsupportedOperationException(); }
    @Override public String readSystemSSHHostKey() { throw new UnsupportedOperationException(); }
    @Override public String tailscaleHostname() { return Build.MODEL; }
    @Override public boolean usePlatformBridge() { return false; }
    @Override public BridgeSession createBridge(BridgeOptions options) { throw new UnsupportedOperationException(); }
}
