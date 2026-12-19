package com.ccm.vpn.next;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class LocalSocksServer {
    private final int listenPort;
    private final InetSocketAddress upstream;
    private final SpeedCounter counter;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(0, 256, 30, TimeUnit.SECONDS, new SynchronousQueue<>());
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private volatile ServerSocket server;

    public LocalSocksServer(int listenPort, int upstreamPort, SpeedCounter counter) {
        this.listenPort = listenPort;
        this.upstream = new InetSocketAddress("127.0.0.1", upstreamPort);
        this.counter = counter;
    }

    public int start(Runnable onFailure) throws IOException {
        ServerSocket listener = new ServerSocket();
        server = listener;
        listener.setReuseAddress(true);
        listener.bind(new InetSocketAddress("127.0.0.1", listenPort));
        new Thread(() -> {
            while (!listener.isClosed()) {
                try {
                    Socket client = listener.accept();
                    sockets.add(client);
                    try { workers.execute(() -> handle(client)); }
                    catch (RejectedExecutionException busy) { drop(client); }
                } catch (IOException e) {
                    if (!listener.isClosed()) onFailure.run();
                    return;
                }
            }
        }, "ccmvpn-socks").start();
        return listener.getLocalPort();
    }

    private void handle(Socket c) {
        try {
            c.setTcpNoDelay(true);
            c.setReceiveBufferSize(262144);
            c.setSendBufferSize(262144);
            c.setSoTimeout(5000);
            DataInputStream in = new DataInputStream(c.getInputStream());
            if (in.readUnsignedByte() != 5) return;
            int count = in.readUnsignedByte();
            if (count == 0) return;
            byte[] greeting = new byte[count + 2];
            greeting[0] = 5;
            greeting[1] = (byte) count;
            in.readFully(greeting, 2, count);
            c.setSoTimeout(0);
            // 只重试方法协商，客户端提前发送的 CONNECT 和业务数据仍留在输入流中。
            for (int attempt = 0; attempt < 2 && !server.isClosed(); attempt++) {
                Socket up = new Socket();
                sockets.add(up);
                try {
                    if (server.isClosed()) return;
                    byte[] reply = new byte[2];
                    try {
                        up.setTcpNoDelay(true);
                        up.setReceiveBufferSize(262144);
                        up.setSendBufferSize(262144);
                        up.connect(upstream, 500);
                        up.getOutputStream().write(greeting);
                        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(6500);
                        DataInputStream response = new DataInputStream(up.getInputStream());
                        for (int i = 0; i < reply.length; i++) {
                            long remaining = deadline - System.nanoTime();
                            if (remaining <= 0) throw new SocketTimeoutException();
                            up.setSoTimeout((int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)));
                            reply[i] = response.readByte();
                        }
                    } catch (SocketTimeoutException | EOFException | SocketException e) {
                        if (attempt == 0) continue;
                        throw e;
                    }
                    up.setSoTimeout(0);
                    c.getOutputStream().write(reply);
                    if (reply[0] != 5 || reply[1] == (byte) 255) return;
                    relay(c, up);
                    return;
                } finally { drop(up); }
            }
        } catch (IOException | RejectedExecutionException ignored) {
        } finally { drop(c); }
    }

    private void relay(Socket left, Socket right) throws IOException {
        workers.execute(() -> {
            try {
                copy(left, right, true);
                right.shutdownOutput();
            } catch (IOException e) { drop(right); }
        });
        copy(right, left, false);
    }

    private void copy(Socket source, Socket destination, boolean up) throws IOException {
        InputStream in = source.getInputStream();
        OutputStream out = destination.getOutputStream();
        byte[] buf = new byte[131072];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
            if (counter != null) {
                if (up) counter.addUp(n); else counter.addDown(n);
            }
        }
    }

    private void drop(Socket socket) {
        sockets.remove(socket);
        try { socket.close(); } catch (IOException ignored) {}
    }

    public void stop() {
        if (server != null) try { server.close(); } catch (IOException ignored) {}
        workers.shutdownNow();
        for (Socket socket : sockets) drop(socket);
    }
}
