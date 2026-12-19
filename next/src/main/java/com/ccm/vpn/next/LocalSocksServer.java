package com.ccm.vpn.next;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class LocalSocksServer {
    private final int listenPort;
    private final String upstreamHost;
    private final int upstreamPort;
    private final SpeedCounter counter;
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private volatile ServerSocket server;

    public LocalSocksServer(int listenPort, String upstreamHost, int upstreamPort, SpeedCounter counter) {
        this.listenPort = listenPort; this.upstreamHost = upstreamHost; this.upstreamPort = upstreamPort; this.counter = counter;
    }
    public void start(Runnable onFailure) throws IOException {
        ServerSocket listener = new ServerSocket();
        server = listener;
        listener.setReuseAddress(true);
        listener.bind(new InetSocketAddress("127.0.0.1", listenPort));
        workers.execute(() -> {
            while (!listener.isClosed()) {
                try {
                    Socket client = listener.accept();
                    try { workers.execute(() -> handle(client)); }
                    catch (java.util.concurrent.RejectedExecutionException stopped) { client.close(); return; }
                } catch (IOException e) {
                    if (server != null) onFailure.run();
                    return;
                }
            }
        });
    }
    private void handle(Socket client) {
        try (Socket c = client; Socket up = new Socket()) {
            c.setTcpNoDelay(true); up.setTcpNoDelay(true); up.connect(new InetSocketAddress(upstreamHost, upstreamPort), 10000);
            relay(c, up);
        } catch (Exception ignored) { }
    }
    private void relay(Socket left, Socket right) throws IOException {
        Thread a = new Thread(() -> copy(left, right, true)); Thread b = new Thread(() -> copy(right, left, false)); a.start(); b.start();
        try { a.join(); b.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
    private void copy(Socket source, Socket destination, boolean up) {
        try (InputStream in = source.getInputStream(); OutputStream out = destination.getOutputStream()) {
            byte[] buf = new byte[64 * 1024]; int n;
            while ((n = in.read(buf)) >= 0) { if (n == 0) continue; out.write(buf, 0, n); if (up) counter.addUp(n); else counter.addDown(n); }
            out.flush();
        } catch (IOException ignored) { }
    }
    public void stop() {
        ServerSocket s = server; server = null; if (s != null) try { s.close(); } catch (IOException ignored) {}
        workers.shutdownNow();
    }
}
