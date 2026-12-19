package com.ccm.vpn.next;

import java.util.concurrent.atomic.AtomicLong;

public final class SpeedCounter {
    private final AtomicLong up = new AtomicLong();
    private final AtomicLong down = new AtomicLong();
    private volatile long lastAt = System.nanoTime();
    private volatile long lastUp;
    private volatile long lastDown;

    public void addUp(long bytes) { up.addAndGet(bytes); }
    public void addDown(long bytes) { down.addAndGet(bytes); }
    public synchronized String sample() {
        long now = System.nanoTime();
        double seconds = Math.max((now - lastAt) / 1_000_000_000d, 0.001d);
        long currentUp = up.get(), currentDown = down.get();
        String result = String.format(java.util.Locale.US, "↑ %.2f MB/s  ↓ %.2f MB/s",
                (currentUp - lastUp) / seconds / 1_000_000d,
                (currentDown - lastDown) / seconds / 1_000_000d);
        lastAt = now; lastUp = currentUp; lastDown = currentDown;
        return result;
    }
    public long uploaded() { return up.get(); }
    public long downloaded() { return down.get(); }
}
