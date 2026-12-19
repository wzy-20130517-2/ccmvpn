package com.ccm.vpn.next;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

final class EdgeHealth {
    private static final long COOLDOWN = TimeUnit.SECONDS.toNanos(45);
    private final Map<InetAddress, Long> stalled = new HashMap<>();

    synchronized InetAddress[] order(InetAddress[] resolved, long now) {
        stalled.values().removeIf(at -> now - at >= COOLDOWN);
        if (resolved.length < 2 || stalled.isEmpty()) return resolved;
        InetAddress[] ordered = resolved.clone();
        Arrays.sort(ordered, Comparator.comparingInt(ip -> stalled.containsKey(ip) ? 1 : 0));
        return ordered;
    }

    private synchronized void mark(InetAddress address, long now) {
        Long previous = stalled.get(address);
        if (previous == null || now - previous > 0) stalled.put(address, now);
    }

    final class Download {
        private static final int BURST_BYTES = 32 * 1024;
        private final InetAddress address;
        private long burstStart;
        private int bytes;
        private long lastBurst;
        private boolean active;
        private boolean resumed;
        private long firstStall;
        private boolean seenStall;

        Download(InetAddress address) {
            this.address = address;
        }

        // Only time the upstream read. A blocked local write is not evidence against the edge.
        void received(long readStart, long now, int count) {
            long wait = now - readStart;
            long window = TimeUnit.MILLISECONDS.toNanos(800);
            if (bytes == 0 || now - burstStart >= window) {
                resumed = active && readStart - lastBurst <= window
                        && wait >= TimeUnit.MILLISECONDS.toNanos(1500)
                        && wait <= TimeUnit.SECONDS.toNanos(15);
                burstStart = now;
                bytes = 0;
            }
            bytes += count;
            if (bytes < BURST_BYTES) return;
            active = true;
            lastBurst = now;
            if (!resumed) return;
            resumed = false;
            if (seenStall && now - firstStall <= TimeUnit.SECONDS.toNanos(20)) {
                mark(address, now);
                seenStall = false;
            } else {
                firstStall = now;
                seenStall = true;
            }
        }
    }
}
