package com.ccm.vpn.next;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import static org.junit.Assert.*;

public class TcpRelayTest {
    private static byte[] read(Socket socket, int size) throws IOException {
        byte[] bytes = new byte[size];
        new DataInputStream(socket.getInputStream()).readFully(bytes);
        return bytes;
    }

    @Test(timeout = 12000) public void failedAddressThenFullDuplexAndBufferedFirstPacket() throws Exception {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        InetAddress other = InetAddress.getByName("127.0.0.2");
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try (NodeTransport node = new NodeTransport("node.example");
             ServerSocket origin = new ServerSocket(0, 5, local);
             ServerSocket listener = new ServerSocket(0, 5, local);
             Socket client = new Socket(local, listener.getLocalPort());
             Socket incoming = listener.accept();
             Socket edge = node.dial(new InetAddress[]{other, local}, origin.getLocalPort());
             Socket peer = origin.accept()) {
            client.setSoTimeout(3000);
            peer.setSoTimeout(3000);
            assertEquals(local, edge.getInetAddress());
            String header = "CONNECT node.example:443 HTTP/1.1\r\nProxy-Authorization: Basic test\r\n\r\n";
            client.getOutputStream().write((header + "first").getBytes(StandardCharsets.US_ASCII));
            BufferedInputStream input = new BufferedInputStream(incoming.getInputStream(), 4096);
            assertTrue(NodeTransport.authorized(input, "node.example", "Basic test"));
            SpeedCounter counter = new SpeedCounter();
            TcpRelay relay = new TcpRelay(workers, counter);
            EdgeHealth.Download download = new EdgeHealth().new Download(edge.getInetAddress());
            Future<?> done = workers.submit(() -> { relay.relay(incoming, edge, input, download); return null; });
            assertArrayEquals("first".getBytes(StandardCharsets.US_ASCII), read(peer, 5));
            byte[] block = new byte[65537];
            Random random = new Random(42);
            for (int i = 0; i < 16; i++) {
                random.nextBytes(block);
                peer.getOutputStream().write(block);
                assertArrayEquals(block, read(client, block.length));
                client.getOutputStream().write(i);
                assertEquals(i, peer.getInputStream().read());
            }
            client.shutdownOutput();
            assertEquals(-1, peer.getInputStream().read());
            peer.getOutputStream().write(block);
            peer.shutdownOutput();
            assertArrayEquals(block, read(client, block.length));
            assertEquals(-1, client.getInputStream().read());
            done.get(3, TimeUnit.SECONDS);
            assertEquals(21, counter.uploaded());
            assertEquals(17L * block.length, counter.downloaded());
        } finally { workers.shutdownNow(); }
    }

    @Test(timeout = 8000) public void serverFinDoesNotTruncateOutstandingUpload() throws Exception {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        try (ServerSocket origin = new ServerSocket(0, 5, local)) {
            origin.setSoTimeout(3000);
            LocalSocksServer proxy = new LocalSocksServer(0, origin.getLocalPort(), new SpeedCounter());
            try (Socket client = new Socket(local, proxy.start(() -> {}))) {
                client.setSoTimeout(3000);
                client.getOutputStream().write(new byte[]{5,1,0});
                try (Socket peer = origin.accept()) {
                    peer.setSoTimeout(3000);
                    assertArrayEquals(new byte[]{5,1,0}, read(peer, 3));
                    peer.getOutputStream().write(new byte[]{5,0,42});
                    peer.shutdownOutput();
                    assertArrayEquals(new byte[]{5,0,42}, read(client, 3));
                    assertEquals(-1, client.getInputStream().read());
                    byte[] tail = new byte[8193];
                    new Random(53).nextBytes(tail);
                    client.getOutputStream().write(tail);
                    client.shutdownOutput();
                    assertArrayEquals(tail, read(peer, tail.length));
                    assertEquals(-1, peer.getInputStream().read());
                }
            } finally { proxy.stop(); }
        }
    }

    @Test(timeout = 4000) public void stoppedTransportCannotDial() throws Exception {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        try (NodeTransport node = new NodeTransport("node.example");
             ServerSocket origin = new ServerSocket(0, 5, local)) {
            assertThrows(IOException.class, () -> node.dial(new InetAddress[0], origin.getLocalPort()));
            node.close();
            assertThrows(IOException.class, () -> node.dial(new InetAddress[]{local}, origin.getLocalPort()));
        }
    }
}
