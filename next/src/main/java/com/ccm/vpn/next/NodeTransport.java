package com.ccm.vpn.next;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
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
    private final EdgeHealth health = new EdgeHealth();
    private final TcpRelay relay = new TcpRelay(pool, null);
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

    Socket dial(InetAddress[] resolved, int port) throws IOException {
        EdgeHealth.Dial plan = health.plan(resolved);
        InetAddress[] addresses = plan.addresses;
        SocketChannel first = null;
        boolean firstFailed = false;
        IOException failure = new IOException("节点 DNS 没有可用地址");
        ArrayList<SocketChannel> pending = new ArrayList<>();
        SocketChannel winner = null;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        long nextAt = 0;
        int next = 0;
        try {
            try (Selector selector = Selector.open()) {
                while (winner == null) {
                    if (listener.isClosed() || Thread.currentThread().isInterrupted()) throw new IOException("已断开");
                    long now = System.nanoTime();
                    if (now >= deadline) throw new SocketTimeoutException("节点 TCP 连接超时");
                    if (next < addresses.length && (pending.isEmpty() || now >= nextAt)) {
                        SocketChannel channel = SocketChannel.open();
                        if (next == 0) first = channel;
                        pending.add(channel);
                        sockets.add(channel.socket());
                        try {
                            if (listener.isClosed()) throw new IOException("已断开");
                            channel.configureBlocking(false);
                            channel.socket().setTcpNoDelay(true);
                            if (channel.connect(new InetSocketAddress(addresses[next], port))) {
                                winner = channel;
                                break;
                            }
                            channel.register(selector, SelectionKey.OP_CONNECT);
                            nextAt = now + TimeUnit.MILLISECONDS.toNanos(250);
                        } catch (IOException e) {
                            if (channel == first) firstFailed = true;
                            failure = e;
                            pending.remove(channel);
                            drop(channel.socket());
                            nextAt = 0;
                        }
                        next++;
                        continue;
                    }
                    if (pending.isEmpty()) throw failure;
                    long wake = next < addresses.length ? Math.min(deadline, nextAt) : deadline;
                    selector.select(Math.max(1, TimeUnit.NANOSECONDS.toMillis(wake - now)));
                    Iterator<SelectionKey> keys = selector.selectedKeys().iterator();
                    while (keys.hasNext()) {
                        SelectionKey key = keys.next();
                        keys.remove();
                        SocketChannel channel = (SocketChannel) key.channel();
                        try {
                            if (channel.finishConnect()) { winner = channel; break; }
                        } catch (IOException e) {
                            if (channel == first) firstFailed = true;
                            failure = e;
                            pending.remove(channel);
                            drop(channel.socket());
                            nextAt = 0;
                        }
                    }
                }
            }
            winner.configureBlocking(true);
            plan.connected(winner.socket().getInetAddress(), firstFailed);
            pending.remove(winner);
            return winner.socket();
        } finally {
            for (SocketChannel channel : pending) drop(channel.socket());
        }
    }

    private void forward(Socket local) {
        Socket remote = null;
        try {
            local.setSoTimeout(3000);
            local.setTcpNoDelay(true);
            BufferedInputStream input = new BufferedInputStream(local.getInputStream(), 4096);
            if (!authorized(input, host, authorization)) return;
            local.setSoTimeout(0);
            try { remote = dial(InetAddress.getAllByName(host), 443); }
            catch (IOException e) {
                lastFailure = "节点 DNS 或拨号失败: " + e.getMessage();
                local.getOutputStream().write("HTTP/1.1 502 Bad Gateway\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                return;
            }
            lastFailure = null;
            local.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            relay.relay(local, remote, input);
        } catch (IOException | RejectedExecutionException ignored) {
        } finally {
            drop(local);
            if (remote != null) drop(remote);
        }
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
