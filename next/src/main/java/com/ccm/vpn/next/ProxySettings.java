package com.ccm.vpn.next;

import android.content.Context;
import android.content.SharedPreferences;

public final class ProxySettings {
    private static final String PREFS = "connection";
    private final SharedPreferences prefs;

    public ProxySettings(Context context) { prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    public String host() { return prefs.getString("host", "socks.nexus-ai.kdns.fr"); }
    public int localPort() { return prefs.getInt("local_port", 1081); }
    public Mode mode() { try { return Mode.valueOf(prefs.getString("mode", Mode.GLOBAL.name())); } catch (Exception e) { return Mode.GLOBAL; } }
    public String apps() { return prefs.getString("apps", ""); }
    public void save(String host, int localPort, Mode mode, String apps) {
        prefs.edit().putString("host", host).putInt("local_port", localPort)
                .putString("mode", mode.name()).putString("apps", apps).apply();
    }
}
