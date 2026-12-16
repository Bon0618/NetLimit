package com.netlimit.app;

import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.service.quicksettings.TileService;

public class Tile extends TileService {
    private void show(boolean on) {
        android.service.quicksettings.Tile t = getQsTile();
        if (t == null) return;
        t.setState(on ? android.service.quicksettings.Tile.STATE_ACTIVE : android.service.quicksettings.Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29) t.setSubtitle(on ? LimitVpn.label(LimitVpn.prefs(this).getInt("down", 128)) : "꺼짐");
        t.updateTile();
    }
    @Override public void onStartListening() { show(LimitVpn.running != null); }
    @SuppressWarnings("deprecation")
    @Override public void onClick() {
        if (LimitVpn.running != null) { LimitVpn.stop(this); show(false); return; }
        if (VpnService.prepare(this) == null) { LimitVpn.start(this); show(true); return; }
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34)
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE));
        else startActivityAndCollapse(i);
    }
}
