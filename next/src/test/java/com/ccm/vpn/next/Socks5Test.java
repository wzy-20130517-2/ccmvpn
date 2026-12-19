package com.ccm.vpn.next;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

public class Socks5Test {
    @Test public void parsesDomainAndBuildsUpstreamReply() throws Exception {
        byte[] req = new byte[]{5,1,0, 5,1,0,3, 11,'e','x','a','m','p','l','e','.','c','o','m', 0,80};
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        InetSocketAddress target = Socks5.readRequest(new ByteArrayInputStream(req), reply);
        assertEquals("example.com", target.getHostString());
        assertEquals(80, target.getPort());
        assertArrayEquals(new byte[]{5,0}, reply.toByteArray());
    }
    @Test public void parsesIpv4Ipv6AndPreservesPorts() throws Exception {
        byte[] v4 = new byte[]{5,1,0,5,1,0,1,(byte)192,0,2,8,1,(byte)187};
        assertEquals(443, Socks5.readRequest(new ByteArrayInputStream(v4), new ByteArrayOutputStream()).getPort());
        byte[] v6 = new byte[3+4+16+2];v6[0]=5;v6[1]=1;v6[2]=0;v6[3]=5;v6[4]=1;v6[5]=0;v6[6]=4;v6[v6.length-2]=1;v6[v6.length-1]=(byte)187;
        InetSocketAddress ipv6 = Socks5.readRequest(new ByteArrayInputStream(v6), new ByteArrayOutputStream());
        assertTrue(ipv6.getHostString().contains(":"));assertEquals(443,ipv6.getPort());
    }
    @Test public void rejectsUnsupportedMethodsAndCommands() throws Exception {
        byte[] noAuth = new byte[]{5,1,2};ByteArrayOutputStream response = new ByteArrayOutputStream();
        try { Socks5.readRequest(new ByteArrayInputStream(noAuth), response); fail(); } catch (java.io.IOException expected) { assertArrayEquals(new byte[]{5,(byte)255},response.toByteArray()); }
        byte[] udp = new byte[]{5,1,0,5,3,0,1,127,0,0,1,0,53};
        try { Socks5.readRequest(new ByteArrayInputStream(udp),new ByteArrayOutputStream());fail(); } catch(java.io.IOException expected) { assertTrue(expected.getMessage().contains("CONNECT")); }
    }
    @Test public void rejectsInvalidAddressType() throws Exception {
        byte[] req = new byte[]{5,1,0,5,1,0,7};
        try { Socks5.readRequest(new ByteArrayInputStream(req),new ByteArrayOutputStream());fail(); } catch(java.io.IOException expected) { assertTrue(expected.getMessage().contains("address")); }
    }
}
