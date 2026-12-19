package com.ccm.vpn.next;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public final class Socks5 {
    private Socks5() {}

    static void checkConnect(InputStream in, OutputStream out) throws IOException {
        out.write(new byte[]{5, 1, 0});
        out.flush();
        if (readU8(in) != 5 || readU8(in) != 0) throw new IOException("节点不接受 SOCKS5 免认证握手");
        byte[] domain = "cloudflare.com".getBytes(StandardCharsets.US_ASCII);
        byte[] request = new byte[domain.length + 7];
        request[0] = 5; request[1] = 1; request[3] = 3; request[4] = (byte)domain.length;
        System.arraycopy(domain, 0, request, 5, domain.length);
        request[request.length - 2] = 1;
        request[request.length - 1] = (byte)187;
        out.write(request);
        out.flush();
        byte[] reply = readFully(in, 4);
        if (reply[0] != 5 || reply[2] != 0) throw new IOException("SOCKS5 出口响应无效");
        if (reply[1] != 0) throw new IOException("节点连接 cloudflare.com:443 失败，SOCKS5 错误码 " + (reply[1] & 255));
        skipAddress(in, reply[3] & 255);
        skipFully(in, 2);
    }

    public static InetSocketAddress readRequest(InputStream in, OutputStream out) throws IOException {
        int version = readU8(in);
        if (version != 5) throw new IOException("SOCKS version " + version);
        byte[] offered = readFully(in, readU8(in));
        boolean noAuth = false;
        for (byte method : offered) if ((method & 0xff) == 0) noAuth = true;
        out.write(new byte[]{5, (byte) (noAuth ? 0 : 0xff)}); out.flush();
        if (!noAuth) throw new IOException("SOCKS5 authentication is not supported");
        if (readU8(in) != 5) throw new IOException("SOCKS request version");
        int command = readU8(in); readU8(in); int atyp = readU8(in);
        if (command != 1) {
            skipAddress(in, atyp);
            skipFully(in, 2); reply(out, 7, 0);
            throw new IOException("SOCKS command is not CONNECT");
        }
        String host;
        if (atyp == 1) host = InetAddress.getByAddress(readFully(in, 4)).getHostAddress();
        else if (atyp == 3) host = new String(readFully(in, readU8(in)), StandardCharsets.US_ASCII);
        else if (atyp == 4) host = InetAddress.getByAddress(readFully(in, 16)).getHostAddress();
        else { reply(out, 8, 0); throw new IOException("SOCKS address type"); }
        int port = (readU8(in) << 8) | readU8(in);
        return new InetSocketAddress(host, port);
    }

    public static void reply(OutputStream out, int code, int port) throws IOException {
        out.write(new byte[]{5, (byte) code, 0, 1, 0, 0, 0, 0, (byte)(port >> 8), (byte)port});
        out.flush();
    }

    public static void replySuccess(OutputStream out, Socket socket) throws IOException {
        InetSocketAddress local = (InetSocketAddress) socket.getRemoteSocketAddress();
        byte[] address = local.getAddress().getAddress();
        int atyp = address.length == 16 ? 4 : 1;
        out.write(new byte[]{5, 0, 0, (byte)atyp}); out.write(address);
        out.write((byte)(local.getPort() >> 8)); out.write((byte)local.getPort()); out.flush();
    }

    private static void skipAddress(InputStream in, int atyp) throws IOException {
        if (atyp == 1) skipFully(in, 4);
        else if (atyp == 3) skipFully(in, readU8(in));
        else if (atyp == 4) skipFully(in, 16);
        else throw new IOException("SOCKS address type");
    }
    private static void skipFully(InputStream in, int bytes) throws IOException {
        while (bytes > 0) { long n = in.skip(bytes); if (n > 0) bytes -= (int)n; else if (in.read() < 0) throw new EOFException(); else bytes--; }
    }
    private static int readU8(InputStream in) throws IOException { int v = in.read(); if (v < 0) throw new EOFException(); return v; }
    private static byte[] readFully(InputStream in, int length) throws IOException {
        if (length < 0 || length > 255) throw new IOException("invalid SOCKS length");
        byte[] b = new byte[length]; int at = 0;
        while (at < length) { int n = in.read(b, at, length - at); if (n < 0) throw new EOFException(); at += n; }
        return b;
    }
}
