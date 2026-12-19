package com.ccm.vpn.next;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// Only dial the configured edge. The child still owns the TLS handshake, SNI and certificate checks.
final class NodeTransport implements Closeable {
    private final String host;
    private final String credentials = "ccm:" + UUID.randomUUID();
    private final String authorization = "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.US_ASCII));
    private final ServerSocket listener;
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(0, 256, 30, TimeUnit.SECONDS, new SynchronousQueue<>());
    private volatile String lastFailure;

    NodeTransport(String host) throws IOException {
        this.host = host;
        listener = new ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"));
        new Thread(this::accept, "ccmvpn-edge").start();
    }

    String proxyUrl() { return "http://" + credentials + "@127.0.0.1:" + listener.getLocalPort(); }
    String failure() { return lastFailure; }

    private void accept() {
        while (!listener.isClosed()) {
            try {
                Socket local = listener.accept();
                sockets.add(local);
                try { pool.execute(() -> forward(local)); }
                catch (RejectedExecutionException busy) { drop(local); }
            } catch (IOException e) {
                if (!listener.isClosed()) lastFailure = "节点监听失败: " + e.getMessage();
                return;
            }
        }
    }

    static boolean authorized(InputStream in, String host, String authorization) throws IOException {
        StringBuilder line = new StringBuilder();
        boolean first = true, allowed = false;
        for (int i = 0; i < 4096; i++) {
            int ch = in.read();
            if (ch < 0) return false;
            if (ch != '\n') { line.append((char) ch); continue; }
            String value = line.toString().trim();
            line.setLength(0);
            if (first) {
                if (!value.equalsIgnoreCase("CONNECT " + host + ":443 HTTP/1.1")) return false;
                first = false;
            } else if (value.isEmpty()) return allowed;
            else if (value.regionMatches(true, 0, "Proxy-Authorization:", 0, 20)) {
                allowed = authorization.equals(value.substring(20).trim());
            }
        }
        return false;
    }

    private Socket dial() throws IOException {
        IOException failure = new IOException("节点 DNS 没有可用地址");
        for (InetAddress ip : InetAddress.getAllByName(host)) {
            Socket edge = new Socket(Proxy.NO_PROXY);
            sockets.add(edge);
            try {
                if (listener.isClosed()) throw new IOException("已断开");
                edge.setTcpNoDelay(true);
                edge.setReceiveBufferSize(262144);
                edge.setSendBufferSize(262144);
                edge.connect(new InetSocketAddress(ip, 443), 3000);
                return edge;
            } catch (IOException e) { drop(edge); failure = e; }
        }
        throw failure;
    }

    private void forward(Socket local) {
        Socket remote = null;
        try {
            local.setSoTimeout(3000);
            local.setTcpNoDelay(true);
            local.setReceiveBufferSize(262144);
            local.setSendBufferSize(262144);
            if (!authorized(local.getInputStream(), host, authorization)) return;
            local.setSoTimeout(0);
            try { remote = dial(); }
            catch (IOException e) {
                lastFailure = "节点 DNS 或拨号失败: " + e.getMessage();
                local.getOutputStream().write("HTTP/1.1 502 Bad Gateway\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                return;
            }
            lastFailure = null;
            Socket edge = remote;
            local.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            pool.execute(() -> pump(local, edge));
            pump(edge, local);
        } catch (IOException | RejectedExecutionException ignored) {
        } finally {
            drop(local);
            if (remote != null) drop(remote);
        }
    }

    private void pump(Socket source, Socket target) {
        try {
            byte[] buffer = new byte[131072];
            InputStream input = source.getInputStream();
            java.io.OutputStream output = target.getOutputStream();
            int n;
            while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n);
        } catch (IOException ignored) {
        } finally { drop(source); drop(target); }
    }

    private void drop(Socket socket) {
        sockets.remove(socket);
        try { socket.close(); } catch (IOException ignored) {}
    }

    @Override public void close() {
        try { listener.close(); } catch (IOException ignored) {}
        pool.shutdownNow();
        for (Socket socket : sockets) drop(socket);
    }
}
