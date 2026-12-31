package dev.vivitune.android;

import java.util.Collections;
import java.util.Set;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

public final class AndroidTest {
    public static void main(String[] args) throws Exception {
        assert MainActivity.matchesApp("Почта", "com.example.Mail", "поч");
        assert MainActivity.matchesApp("Почта", "com.example.Mail", "example.mail");
        assert MainActivity.matchesApp("Почта", "com.example.Mail", "");
        assert !MainActivity.matchesApp("Почта", "com.example.Mail", "games");
        assert MainActivity.validProfile("https://example.org/sub?token=test");
        assert MainActivity.validProfile("http://127.0.0.1:8080/sub");
        for(String invalid : new String[]{"", "example.org", "https://", "https:///no-host", "https://example.org:65536",
                "https://example.org\nhttps://second.org", "javascript:alert(1)", "file:///test"})
            assert !MainActivity.validProfile(invalid) : invalid;
        int side = 480;
        byte[] image = new byte[side * side];
        assert QrActivity.decode(image,side,side)==null;
        for(String link : new String[]{"https://example.org/sub?token=test",
                "vless://bbaac488-abc2-4001-bffd-000000000001@example.org:443?security=tls&type=ws#name"}){
            BitMatrix qr = new QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, side, side);
            for(int y=0;y<side;y++)for(int x=0;x<side;x++)
                image[x * side + side - 1 - y] = (byte)(qr.get(x,y)?0:255);
            assert link.equals(QrActivity.decode(image,side,side));
        }
        assert VpnTile.tileName("🇪🇪 ⭐️ ✨ Эстония").equals("🇪🇪 Эстония");
        assert VpnTile.tileName("🇮🇹 📱 ⚡ LTE - Италия #2").equals("🇮🇹 LTE - Италия #2");
        assert VpnTile.tileName("vless://secret").equals("Сервер");
        assert VpnTile.speed(0, 0, 1000).equals("↓0 ↑0 Б/с");
        assert VpnTile.speed(999, 55, 1000).equals("↓999 ↑55 Б/с");
        assert VpnTile.speed(1000, 250, 1000).equals("↓1 ↑0,3 КБ/с");
        assert VpnTile.speed(2400000, 2000000, 2000).equals("↓1,2 ↑1 МБ/с");
        assert VpnTile.speed(0, 500000, 500).equals("↓0 ↑1 МБ/с");
        Set<String> defaults = Collections.emptySet(), toggle = Collections.singleton("key");
        for (String name : new String[]{"Mobile 1", "🇵🇱 📱 Мобильный #1", "LTE2", "мОбИлЬнАЯ", "de-lte", "Мобильные #7"}) {
            assert ServerScan.mobile(name) : name;
            assert !ServerScan.eligible(name, "key", defaults) : name;
            assert ServerScan.eligible(name, "key", toggle) : name;
            assert !ServerScan.eligible(name, "other", toggle) : name;
        }
        for (String name : new String[]{"Frankfurt", "Alternative", "Filter", "Automobile", "Немобильный"}) {
            assert !ServerScan.mobile(name) : name;
            assert ServerScan.eligible(name, "key", defaults) : name;
            assert !ServerScan.eligible(name, "key", toggle) : name;
        }
    }
}
