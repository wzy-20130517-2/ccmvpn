package com.ccm.vpn.next;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

final class TcpRelay {
    private final ExecutorService workers;
    private final SpeedCounter counter;

    TcpRelay(ExecutorService workers, SpeedCounter counter) {
        this.workers = workers;
        this.counter = counter;
    }

    void relay(Socket client, Socket upstream) throws IOException {
        relay(client, upstream, client.getInputStream(), null);
    }

    void relay(Socket client, Socket upstream, InputStream clientInput,
               EdgeHealth.Download download) throws IOException {
        Future<?> upload = workers.submit(() -> {
            try {
                transfer(clientInput, upstream, true);
            } catch (IOException e) {
                try { upstream.close(); } finally { client.close(); }
                throw e;
            }
            return null;
        });
        SocketChannel channel = upstream.getChannel();
        if (channel == null) {
            transfer(upstream.getInputStream(), client, false);
        } else {
            byte[] bytes = new byte[65536];
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            OutputStream output = client.getOutputStream();
            while (true) {
                long start = System.nanoTime();
                int n = channel.read(buffer);
                if (n < 0) break;
                if (download != null && n > 0) download.received(start, System.nanoTime(), n);
                output.write(bytes, 0, n);
                if (counter != null) counter.addDown(n);
                buffer.clear();
            }
            client.shutdownOutput();
        }
        try {
            upload.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            throw new IOException(e.getCause());
        }
    }

    private void transfer(InputStream in, Socket target, boolean up) throws IOException {
        SocketChannel channel = target.getChannel();
        OutputStream out = channel == null ? target.getOutputStream() : null;
        byte[] buf = new byte[65536];
        ByteBuffer buffer = ByteBuffer.wrap(buf);
        int n;
        while ((n = in.read(buf)) != -1) {
            if (channel == null) out.write(buf, 0, n);
            else {
                buffer.clear();
                buffer.limit(n);
                while (buffer.hasRemaining()) channel.write(buffer);
            }
            if (counter != null) {
                if (up) counter.addUp(n); else counter.addDown(n);
            }
        }
        // 收到 FIN 只表示这个方向发送完毕，反向可能仍有未读响应。
        target.shutdownOutput();
    }
}
