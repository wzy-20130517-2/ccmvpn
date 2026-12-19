package com.ccm.vpn.next;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import org.junit.Test;
import static org.junit.Assert.*;

public class LocalSocksServerTest {
    private static final byte[] HELLO = {5, 1, 0};
    private static final byte[] REQUEST = {5, 1, 0, 1, (byte)192, 0, 2, 1, 1, (byte)187, 42};

    private static byte[] read(Socket socket, int length) throws IOException {
        socket.setSoTimeout(2500);
        byte[] b = new byte[length];
        new DataInputStream(socket.getInputStream()).readFully(b);
        return b;
    }

    @Test(timeout = 9000) public void retriesOnlyGreetingAfterPartialEof() throws Exception {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        try (ServerSocket origin = new ServerSocket(0, 5, local)) {
            origin.setSoTimeout(2500);
            LocalSocksServer proxy = new LocalSocksServer(0, origin.getLocalPort(), null);
            try (Socket client = new Socket(local, proxy.start(() -> {}))) {
                client.getOutputStream().write(HELLO);
                client.getOutputStream().write(REQUEST);
                try (Socket first = origin.accept()) {
                    assertArrayEquals(HELLO, read(first, HELLO.length));
                    first.setSoTimeout(250);
                    assertThrows(SocketTimeoutException.class, () -> first.getInputStream().read());
                    first.getOutputStream().write(5);
                }
                try (Socket second = origin.accept()) {
                    assertArrayEquals(HELLO, read(second, HELLO.length));
                    second.getOutputStream().write(new byte[]{5,0});
                    assertArrayEquals(new byte[]{5,0}, read(client, 2));
                    assertArrayEquals(REQUEST, read(second, REQUEST.length));
                    second.getOutputStream().write(99);
                    assertEquals(99, read(client, 1)[0]);
                }
                assertEquals(-1, client.getInputStream().read());
                origin.setSoTimeout(350);
                assertThrows(SocketTimeoutException.class, origin::accept);
            } finally { proxy.stop(); }
        }
    }

    @Test(timeout = 14000) public void silentUpstreamRetriesOnceAndStopClosesPendingSockets() throws Exception {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        try (ServerSocket origin = new ServerSocket(0, 5, local)) {
            origin.setSoTimeout(9500);
            LocalSocksServer proxy = new LocalSocksServer(0, origin.getLocalPort(), new SpeedCounter());
            try (Socket client = new Socket(local, proxy.start(() -> {}))) {
                client.getOutputStream().write(HELLO);
                try (Socket first = origin.accept()) {
                    assertArrayEquals(HELLO, read(first, HELLO.length));
                    try (Socket second = origin.accept()) {
                        assertEquals(-1, first.getInputStream().read());
                        assertArrayEquals(HELLO, read(second, HELLO.length));
                        proxy.stop();
                        client.setSoTimeout(1500);
                        assertEquals(-1, client.getInputStream().read());
                        assertEquals(-1, second.getInputStream().read());
                    }
                }
            } finally { proxy.stop(); }
        }
    }

    @Test(timeout = 6000) public void rejectedMethodsAreNotRetried() throws Exception {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        try (ServerSocket origin = new ServerSocket(0, 5, local)) {
            origin.setSoTimeout(2000);
            LocalSocksServer proxy = new LocalSocksServer(0, origin.getLocalPort(), new SpeedCounter());
            try (Socket client = new Socket(local, proxy.start(() -> {}))) {
                client.getOutputStream().write(HELLO);
                try (Socket up = origin.accept()) {
                    assertArrayEquals(HELLO, read(up, HELLO.length));
                    up.getOutputStream().write(new byte[]{5,-1});
                    assertArrayEquals(new byte[]{5,-1}, read(client, 2));
                }
                assertEquals(-1, client.getInputStream().read());
                origin.setSoTimeout(350);
                assertThrows(SocketTimeoutException.class, origin::accept);
            } finally { proxy.stop(); }
        }
    }
}
