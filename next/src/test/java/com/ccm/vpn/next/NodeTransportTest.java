package com.ccm.vpn.next;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

public class NodeTransportTest {
    private boolean allowed(String target, String auth) throws IOException {
        String request = "CONNECT " + target + " HTTP/1.1\r\nHost: node.example:443\r\nProxy-Authorization: " + auth + "\r\n\r\n";
        return NodeTransport.authorized(new ByteArrayInputStream(request.getBytes(StandardCharsets.US_ASCII)), "node.example", "Basic test");
    }

    @Test public void onlyAcceptsAuthenticatedNode() throws IOException {
        assertTrue(allowed("node.example:443", "Basic test"));
        assertFalse(allowed("other.example:443", "Basic test"));
        assertFalse(allowed("node.example:80", "Basic test"));
        assertFalse(allowed("node.example:443", ""));
    }

    @Test public void greetingIsNotEnough() {
        for (byte[] bad : new byte[][]{{5,0}, {5,0,5,5,0,1}, {5,0,5,0,0,1,0,0,0,0}}) {
            assertThrows(IOException.class, () -> Socks5.checkConnect(new ByteArrayInputStream(bad), new ByteArrayOutputStream()));
        }
    }

    @Test public void connectReadsWholeReply() throws IOException {
        ByteArrayInputStream in = new ByteArrayInputStream(new byte[]{5,0,5,0,0,1,0,0,0,0,0,0,42});
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Socks5.checkConnect(in, out);
        assertEquals(42, in.read());
        byte[] b = out.toByteArray();
        assertEquals(1, b[4]);
        assertEquals(3, b[6]);
        assertEquals("cloudflare.com", new String(b, 8, b[7], StandardCharsets.US_ASCII));
        assertEquals(443, (b[b.length-2] & 255) * 256 + (b[b.length-1] & 255));
    }

    @Test public void lowRatesStayVisible() {
        assertEquals("↑ 120 B/s  ↓ 2.4 KB/s", SpeedCounter.format(240, 4800, 2));
        assertEquals("↑ 0 B/s  ↓ 3.50 MB/s", SpeedCounter.format(-5, 3500000, 1));
    }
}
