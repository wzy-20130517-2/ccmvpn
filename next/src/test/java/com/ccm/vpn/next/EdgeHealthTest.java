package com.ccm.vpn.next;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.Test;
import static org.junit.Assert.*;

public class EdgeHealthTest {
    private final EdgeHealth health = new EdgeHealth();
    private final InetAddress a = InetAddress.getByName("192.0.2.1");
    private final InetAddress b = InetAddress.getByName("192.0.2.2");
    private final InetAddress c = InetAddress.getByName("192.0.2.3");
    private final InetAddress[] dns = {a, b, c};

    public EdgeHealthTest() throws Exception {}

    @Test public void initialWinnerSurvivesDnsReorderingWithoutMutatingInput() {
        health.plan(dns).connected(c, false);
        assertArrayEquals(new InetAddress[]{c, a, b}, health.plan(dns).addresses);
        assertArrayEquals(new InetAddress[]{a, b, c}, dns);
        InetAddress[] changed = {b, c, a};
        assertArrayEquals(new InetAddress[]{c, b, a}, health.plan(changed).addresses);
        assertArrayEquals(new InetAddress[]{b, c, a}, changed);
    }

    @Test public void fasterBackupOnlyServesItsOwnConnection() {
        health.plan(dns).connected(a, false);
        for (int i = 0; i < 10; i++) {
            health.plan(dns).connected(b, false);
            assertEquals(a, health.plan(dns).addresses[0]);
        }
        health.plan(dns).connected(b, true);
        assertArrayEquals(new InetAddress[]{b, a, c}, health.plan(dns).addresses);
    }

    @Test public void missingAddressIsNeverReinsertedAndFailedPlanDoesNotCommit() {
        health.plan(dns).connected(b, false);
        assertEquals(0, health.plan(new InetAddress[0]).addresses.length);
        assertArrayEquals(new InetAddress[]{a, c}, health.plan(new InetAddress[]{a, c}).addresses);
        assertEquals(b, health.plan(dns).addresses[0]);
        EdgeHealth.Dial single = health.plan(new InetAddress[]{c});
        assertArrayEquals(new InetAddress[]{c}, single.addresses);
        single.connected(c, false);
        assertEquals(c, health.plan(dns).addresses[0]);
        assertEquals(a, new EdgeHealth().plan(dns).addresses[0]);
    }

    @Test(timeout = 5000) public void lateWinnerCannotUndoTwoNewerFailovers() throws Exception {
        health.plan(dns).connected(a, false);
        EdgeHealth.Dial late = health.plan(dns);
        CountDownLatch finish = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> old = pool.submit(() -> { finish.await(); late.connected(c, true); return null; });
            health.plan(dns).connected(b, true);
            assertEquals(b, health.plan(dns).addresses[0]);
            health.plan(dns).connected(a, true);
            finish.countDown();
            old.get();
            assertEquals(a, health.plan(dns).addresses[0]);
        } finally { pool.shutdownNow(); }
    }

    @Test(timeout = 10000) public void realDialRemembersFallbackAfterRefusal() throws Exception {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        InetAddress other = InetAddress.getByName("127.0.0.2");
        InetAddress[] candidates = {local, other};
        try (NodeTransport node = new NodeTransport("node.example");
             ServerSocket backup = new ServerSocket(0, 5, other)) {
            int port = backup.getLocalPort();
            try (ServerSocket primary = new ServerSocket(0, 5, local);
                 Socket initial = node.dial(new InetAddress[]{local}, primary.getLocalPort())) {
                assertEquals(local, initial.getInetAddress());
            }
            try (Socket fallback = node.dial(candidates, port)) {
                assertEquals(other, fallback.getInetAddress());
            }
            try (ServerSocket restored = new ServerSocket(port, 5, local);
                 Socket next = node.dial(candidates, port)) {
                assertEquals(other, next.getInetAddress());
            }
        }
    }
}
