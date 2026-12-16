package com.netlimit.app;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.*;
import android.os.*;
import android.service.quicksettings.TileService;
import android.widget.Toast;
import hev.htproxy.TProxyService;
import java.io.*;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.*;

public class LimitVpn extends VpnService {
    static final String STOP = "com.netlimit.app.STOP";
    static volatile LimitVpn running;
    private final Proxy proxy = new Proxy();
    private ParcelFileDescriptor tun;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("cfg", MODE_PRIVATE); }
    static void start(Context c) { c.startForegroundService(new Intent(c, LimitVpn.class)); }
    static void stop(Context c) {
        if (running != null) c.startService(new Intent(c, LimitVpn.class).setAction(STOP));
    }

    void applyRates() {
        SharedPreferences p = prefs(this);
        proxy.down.set(p.getInt("down", 128));
        proxy.up.set(p.getInt("up", 0));
        if (tun != null) getSystemService(NotificationManager.class).notify(1, notification());
    }
    long downBytes() { return proxy.down.total.get(); }
    long upBytes() { return proxy.up.total.get(); }

    static String label(int kbps) {
        if (kbps <= 0) return "무제한";
        if (kbps % 1024 == 0) return (kbps / 1024) + "Mbps";
        return kbps + "kbps";
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("run", "속도 제한 상태", NotificationManager.IMPORTANCE_LOW));
        SharedPreferences p = prefs(this);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent off = PendingIntent.getService(this, 1, new Intent(this, LimitVpn.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "run").setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("속도 제한 중")
            .setContentText("↓ " + label(p.getInt("down", 128)) + "   ↑ " + label(p.getInt("up", 0)))
            .setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "끄기", off).build()).build();
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && STOP.equals(i.getAction())) { shutdown(); return START_NOT_STICKY; }
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, notification());
        if (tun != null) { applyRates(); return START_STICKY; }
        try {
            applyRates();
            if (VpnService.prepare(this) != null) throw new IOException();
            int port = proxy.start();
            Builder b = new Builder().setSession("속도 제한").setMtu(1500)
                .addAddress("198.18.0.1", 32).addRoute("0.0.0.0", 0)
                .addAddress("fc00::1", 128).addRoute("::", 0);
            if (Build.VERSION.SDK_INT >= 29) b.setMetered(false);
            int dns = 0;
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            LinkProperties lp = cm.getLinkProperties(cm.getActiveNetwork());
            if (lp != null) for (InetAddress a : lp.getDnsServers())
                if (a instanceof Inet4Address && !a.isLoopbackAddress()) { b.addDnsServer(a); dns++; }
            if (dns == 0) b.addDnsServer("8.8.8.8");
            int picked = 0;
            for (String pkg : prefs(this).getStringSet("apps", Collections.emptySet())) {
                if (pkg.equals(getPackageName())) continue;
                try { b.addAllowedApplication(pkg); picked++; }
                catch (PackageManager.NameNotFoundException ignored) {}
            }
            if (picked == 0) b.addDisallowedApplication(getPackageName());
            tun = b.establish();
            if (tun == null) throw new IOException();
            File conf = new File(getCacheDir(), "tunnel.yml");
            try (FileWriter w = new FileWriter(conf)) {
                w.write("tunnel:\n  mtu: 1500\n  ipv4: 198.18.0.1\n  ipv6: 'fc00::1'\n"
                    + "socks5:\n  port: " + port + "\n  address: 127.0.0.1\n  udp: 'udp'\n"
                    + "misc:\n  connect-timeout: 30000\n  tcp-read-write-timeout: 600000\n"
                    + "  udp-read-write-timeout: 120000\n  log-file: /dev/null\n  log-level: error\n");
            }
            TProxyService.TProxyStartService(conf.getAbsolutePath(), tun.getFd());
            running = this;
            refreshTile();
        } catch (Exception e) {
            Toast.makeText(this, "VPN을 켜지 못했어요", Toast.LENGTH_LONG).show();
            shutdown();
        }
        return START_STICKY;
    }

    private void shutdown() {
        running = null;
        if (tun != null) {
            TProxyService.TProxyStopService();
            try { tun.close(); } catch (IOException ignored) {}
            tun = null;
        }
        proxy.stop();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        refreshTile();
    }

    private void refreshTile() {
        TileService.requestListeningState(this, new ComponentName(this, Tile.class));
    }

    @Override public void onRevoke() { shutdown(); }
    @Override public void onDestroy() { if (tun != null) shutdown(); super.onDestroy(); }
}
