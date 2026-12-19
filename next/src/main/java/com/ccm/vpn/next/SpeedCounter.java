package com.ccm.vpn.next;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

public final class SpeedCounter {
    private final AtomicLong up = new AtomicLong();
    private final AtomicLong down = new AtomicLong();

    public void addUp(long bytes) { up.addAndGet(bytes); }
    public void addDown(long bytes) { down.addAndGet(bytes); }
    public long uploaded() { return up.get(); }
    public long downloaded() { return down.get(); }

    static String format(long tx, long rx, double seconds) {
        return "↑ " + rate(tx / seconds) + "  ↓ " + rate(rx / seconds);
    }

    private static String rate(double bytes) {
        if (bytes < 1000) return Math.max(0, Math.round(bytes)) + " B/s";
        if (bytes < 1_000_000) return String.format(Locale.US, "%.1f KB/s", bytes / 1000);
        return String.format(Locale.US, "%.2f MB/s", bytes / 1_000_000);
    }
}
