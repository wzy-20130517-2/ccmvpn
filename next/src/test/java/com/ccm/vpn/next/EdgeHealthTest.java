package com.ccm.vpn.next;

import java.net.InetAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import static org.junit.Assert.*;

public class EdgeHealthTest {
    private final EdgeHealth health = new EdgeHealth();
    private final InetAddress a = InetAddress.getByName("192.0.2.1");
    private final InetAddress b = InetAddress.getByName("192.0.2.2");
    private final InetAddress c = InetAddress.getByName("192.0.2.3");
    private final InetAddress[] dns = {a, b, c};

    public EdgeHealthTest() throws Exception {}

    private static long ms(long value) { return TimeUnit.MILLISECONDS.toNanos(value); }

    private void stalled(InetAddress address, long start) {
        EdgeHealth.Download stream = health.new Download(address);
        stream.received(ms(start), ms(start), 32768);
        stream.received(ms(start), ms(start + 2000), 32768);
        stream.received(ms(start + 2000), ms(start + 4000), 32768);
    }

    @Test public void repeatedStallsDemoteOnlyFutureDialsAndExpire() {
        EdgeHealth.Download stream = health.new Download(a);
        stream.received(0, ms(30), 65536);
        stream.received(ms(30), ms(2030), 32768);
        assertArrayEquals(dns, health.order(dns, ms(2030)));
        stream.received(ms(2030), ms(5543), 16384);
        assertArrayEquals(dns, health.order(dns, ms(5543)));
        stream.received(ms(5543), ms(5545), 16384);
        assertArrayEquals(new InetAddress[]{b, c, a}, health.order(dns, ms(5545)));
        assertArrayEquals(new InetAddress[]{a, b, c}, dns);
        assertArrayEquals(new InetAddress[]{a}, health.order(new InetAddress[]{a}, ms(6000)));
        assertArrayEquals(new InetAddress[]{c, b}, health.order(new InetAddress[]{c, b}, ms(6200)));
        assertEquals(b, health.order(dns, ms(50544))[0]);
        assertEquals(a, health.order(dns, ms(50545))[0]);
    }

    @Test public void chatIdleBackpressureAndIsolatedStallsAreNotFailures() {
        EdgeHealth.Download chat = health.new Download(a);
        EdgeHealth.Download slowLocal = health.new Download(b);
        EdgeHealth.Download idle = health.new Download(a);
        for (int i = 0; i < 6; i++) {
            chat.received(ms(2000L * i), ms(2000L * i + 1999), 512);
            slowLocal.received(ms(2500L * i), ms(2500L * i + 1), 65536);
            idle.received(ms(16000L * i), ms(16000L * (i + 1)), 65536);
        }
        EdgeHealth.Download one = health.new Download(a);
        one.received(0, 0, 65536);
        one.received(0, ms(2000), 65536);
        one.received(ms(24000), ms(24010), 65536);
        one.received(ms(24010), ms(26010), 65536);
        assertArrayEquals(dns, health.order(dns, ms(27000)));
        assertArrayEquals(dns, health.order(dns, ms(96000)));
    }

    @Test public void isolatedStallsOnSeparateConnectionsDoNotCombine() {
        for (int i = 0; i < 4; i++) {
            EdgeHealth.Download stream = health.new Download(a);
            stream.received(0, ms(10), 65536);
            stream.received(ms(10), ms(2010), 65536);
        }
        assertArrayEquals(dns, health.order(dns, ms(2200)));
    }

    @Test(timeout = 5000) public void concurrentUpdatesPreserveFallbackAndNewestTimestamp() throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(3);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> first = workers.submit(() -> { start.await(); stalled(a, 10000); return null; });
            Future<?> second = workers.submit(() -> { start.await(); stalled(b, 10000); return null; });
            Future<?> reader = workers.submit(() -> {
                start.await();
                for (int i = 0; i < 100; i++) assertEquals(3, health.order(dns, ms(14000)).length);
                return null;
            });
            start.countDown();
            first.get(); second.get(); reader.get();
            stalled(a, 0);
            assertArrayEquals(new InetAddress[]{c, a, b}, health.order(dns, ms(50000)));
            stalled(c, 46000);
            assertArrayEquals(dns, health.order(dns, ms(50001)));
        } finally {
            workers.shutdownNow();
        }
    }
}
