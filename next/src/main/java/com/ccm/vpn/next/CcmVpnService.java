package com.ccm.vpn.next;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import org.amnezia.awg.hevtunnel.TProxyService;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public final class CcmVpnService extends VpnService {
    public static final String ACTION_START = "com.ccm.vpn.next.START";
    public static final String ACTION_STOP = "com.ccm.vpn.next.STOP";
    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_HOST = "host";
    public static final String EXTRA_LOCAL_PORT = "local_port";
    public static final String EXTRA_APPS = "apps";
    private static final String TAG = "CcmVpnNext";
    private static final int NOTIFICATION_ID = 41;
    private static final String NO_RATE = "↑ —  ↓ —";
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private Notification.Builder notification;
    private String lastRate;
    private ParcelFileDescriptor tun;
    private LocalSocksServer portServer;
    private SpeedCounter counter;
    private Process cloudflared;
    private NodeTransport transport;
    private Thread statThread;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile int active;
    private volatile Socket probe;
    private boolean hevStarted;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) { disconnect(); return START_NOT_STICKY; }
        if (intent != null && ACTION_START.equals(intent.getAction())) {
            if (active != 0) return START_NOT_STICKY;
            active = startId;
            Mode mode = Mode.valueOf(intent.getStringExtra(EXTRA_MODE));
            String host = intent.getStringExtra(EXTRA_HOST);
            int localPort = intent.getIntExtra(EXTRA_LOCAL_PORT, 1081);
            String apps = intent.getStringExtra(EXTRA_APPS);
            startForegroundCompat();
            worker.execute(() -> {
                if (active != startId) return;
                try { startAll(startId, mode, host, localPort, apps == null ? "" : apps); }
                catch (Exception | LinkageError e) {
                    if (active == startId) {
                        Log.e(TAG, "启动失败", e);
                        fail(startId, e.getMessage() == null ? e.toString() : e.getMessage());
                    }
                }
            });
        }
        return START_NOT_STICKY;
    }

    private void startAll(int id, Mode mode, String host, int localPort, String apps) throws Exception {
        if (host == null || !host.trim().matches("[A-Za-z0-9.-]+")) throw new IOException("远端 hostname 无效");
        if (localPort < 1024 || localPort > 65534) throw new IOException("本地端口范围无效");
        counter = new SpeedCounter();
        int tunnelPort = localPort + 1;
        startCloudflared(host, tunnelPort, id);
        verifyNode(id, tunnelPort);
        if (active != id) return;
        portServer = new LocalSocksServer(mode == Mode.PORT ? localPort : 0, tunnelPort,
                mode == Mode.PORT ? counter : null);
        int relayPort = portServer.start(() -> fail(id, "本地 SOCKS 监听失败"));
        if (mode != Mode.PORT) {
            Builder builder = new Builder().setSession("CCMVPN Next").setMtu(1400).addAddress("198.18.0.1", 32);
            if (mode == Mode.GLOBAL) builder.addRoute("0.0.0.0", 0).addDnsServer("198.18.0.2");
            if (mode == Mode.APPS) {
                Set<String> selected = new HashSet<>(Arrays.asList(apps.split("\\n")));
                selected.remove(""); selected.remove(getPackageName());
                if (selected.isEmpty()) throw new IOException("请至少选择一个应用");
                builder.addRoute("0.0.0.0", 0).addDnsServer("198.18.0.2");
                for (String pkg : selected) try { builder.addAllowedApplication(pkg); } catch (Exception e) { throw new IOException("应用不可用: " + pkg, e); }
            } else builder.addDisallowedApplication(getPackageName());
            tun = builder.establish(); if (tun == null) throw new IOException("系统拒绝建立 VPN");
            File config = writeHevConfig(relayPort);
            TProxyService.TProxyStartService(config.getAbsolutePath(), tun.getFd());
            hevStarted = true;
        }
        String description = mode == Mode.PORT ? "SOCKS5  ·  127.0.0.1:" + localPort : mode.title + "  ·  " + host;
        main.post(() -> {
            if (active != id) return;
            notification.setContentText(description);
            MainActivity.emitState(MainActivity.State.ONLINE, description);
            updateSpeed(id, NO_RATE);
        });
        Process process = cloudflared;
        statThread = new Thread(() -> {
            long[] prev = new long[]{0, 0}; long prevAt = System.nanoTime();
            while (active == id) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                if (active != id) return;
                if (!process.isAlive()) { fail(id, "cloudflared 已退出，退出码 " + process.exitValue()); return; }
                try {
                    long[] s = mode == Mode.PORT ? new long[]{counter.uploaded(), counter.downloaded()} : TProxyService.TProxyGetStats();
                    long now = System.nanoTime();
                    if (s == null || (mode != Mode.PORT && s.length != 4)) { publishSpeed(id, NO_RATE); continue; }
                    long tx = mode == Mode.PORT ? s[0] : s[1]; long rx = mode == Mode.PORT ? s[1] : s[3];
                    double dt = (now - prevAt) / 1_000_000_000d;
                    publishSpeed(id, SpeedCounter.format(tx - prev[0], rx - prev[1], dt));
                    prev[0] = tx; prev[1] = rx; prevAt = now;
                } catch (RuntimeException | LinkageError e) { publishSpeed(id, NO_RATE); }
            }
        }, "ccmvpn-stats");
        statThread.start();
    }

    private File writeHevConfig(int socksPort) throws IOException {
        File file = new File(getFilesDir(), "hev-tunnel.yml");
        File log = new File(getFilesDir(), "hev-tunnel.log");
        if (log.length() > 512 * 1024) try (FileOutputStream out = new FileOutputStream(log)) { out.getChannel().truncate(0); }
        String text = "tunnel:\n  mtu: 1400\n  ipv4: 198.18.0.1\nsocks5:\n  port: " + socksPort + "\n  address: 127.0.0.1\n  udp: 'tcp'\nmapdns:\n  address: 198.18.0.2\n  port: 53\n  network: 100.64.0.0\n  netmask: 255.192.0.0\n  cache-size: 10000\nmisc:\n  task-stack-size: 86016\n  tcp-buffer-size: 65536\n  max-session-count: 256\n  connect-timeout: 15000\n  tcp-read-write-timeout: 300000\n  udp-read-write-timeout: 60000\n  log-level: warn\n  log-file: " + log.getAbsolutePath() + "\n";
        try (FileOutputStream out = new FileOutputStream(file)) { out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        return file;
    }

    private void startCloudflared(String host, int localPort, int id) throws IOException, InterruptedException {
        File bin = new File(getApplicationInfo().nativeLibraryDir, "libcloudflared.so");
        if (!bin.isFile()) throw new IOException("APK 缺少 arm64 cloudflared");
        if (!bin.canExecute()) throw new IOException("cloudflared 所在目录不可执行: " + bin.getParent());
        File ca = new File(getFilesDir(), "roots.pem");
        try (InputStream in = getAssets().open("roots.pem"); FileOutputStream out = new FileOutputStream(ca)) {
            byte[] buffer = new byte[8192]; int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
        }
        if (active != id) throw new InterruptedException();
        transport = new NodeTransport(host);
        ProcessBuilder command = new ProcessBuilder(bin.getAbsolutePath(), "access", "tcp", "--hostname", host, "--url", "127.0.0.1:" + localPort)
                .redirectErrorStream(true).redirectOutput(new File(getFilesDir(), "cloudflared.log"));
        command.environment().put("SSL_CERT_FILE", ca.getAbsolutePath());
        command.environment().put("HTTPS_PROXY", transport.proxyUrl());
        command.environment().remove("NO_PROXY");
        command.environment().remove("no_proxy");
        cloudflared = command.start();
    }

    private void verifyNode(int id, int port) throws IOException, InterruptedException {
        long until = android.os.SystemClock.elapsedRealtime() + 15000;
        int attempts = 0;
        while (active == id && android.os.SystemClock.elapsedRealtime() < until) {
            if (!cloudflared.isAlive()) throw new IOException("cloudflared 已退出，退出码 " + cloudflared.exitValue());
            try (Socket socket = new Socket()) {
                probe = socket;
                if (active != id) return;
                try { socket.connect(new InetSocketAddress("127.0.0.1", port), 250); }
                catch (IOException notReady) { Thread.sleep(150); continue; }
                socket.setSoTimeout(++attempts == 1 ? 7000 : 9000);
                Socks5.checkConnect(socket.getInputStream(), socket.getOutputStream());
                if (!cloudflared.isAlive()) throw new IOException("隧道进程已退出，请检查本地端口");
                return;
            } catch (IOException e) {
                if (attempts == 1 && (e instanceof SocketTimeoutException || e instanceof java.io.EOFException
                        || e instanceof java.net.SocketException)) continue;
                String failure = transport.failure();
                if (failure != null) throw new IOException(failure, e);
                if (e instanceof SocketTimeoutException) throw new IOException("节点握手或出口连接超时", e);
                if (e instanceof java.io.EOFException) throw new IOException("节点在握手期间断开", e);
                throw e;
            } finally { probe = null; }
        }
        if (active == id) throw new IOException("隧道端口未就绪: " + port);
    }

    private void startForegroundCompat() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("ccmvpn", "CCMVPN", NotificationManager.IMPORTANCE_LOW));
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        lastRate = null;
        notification = new Notification.Builder(this, "ccmvpn")
                .setSmallIcon(R.drawable.ic_vpn_status).setContentIntent(pi)
                .setCategory(Notification.CATEGORY_SERVICE).setOngoing(true)
                .setOnlyAlertOnce(true).setShowWhen(false)
                .setContentTitle("CCMVPN Next").setContentText("正在验证节点");
        if (Build.VERSION.SDK_INT >= 31) notification.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        Notification n = notification.build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE); else startForeground(NOTIFICATION_ID, n);
    }

    private void publishSpeed(int id, String rate) {
        main.post(() -> updateSpeed(id, rate));
    }

    private void updateSpeed(int id, String rate) {
        if (active != id) return;
        if (!rate.equals(lastRate)) MainActivity.emitStats(rate);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            lastRate = null;
            return;
        }
        if (rate.equals(lastRate)) return;
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification.setContentTitle(rate).build());
        lastRate = rate;
    }

    private void fail(int id, String message) {
        new android.os.Handler(getMainLooper()).post(() -> {
            if (active != id) return;
            finishConnection();
            MainActivity.emitError(message);
        });
    }

    private void disconnect() {
        finishConnection();
        MainActivity.emitState(MainActivity.State.IDLE, "");
    }

    private void finishConnection() {
        active = 0;
        Socket socket = probe;
        if (socket != null) try { socket.close(); } catch (IOException ignored) {}
        worker.execute(this::release);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void release() {
        if (statThread != null) statThread.interrupt(); statThread = null;
        if (hevStarted) { TProxyService.TProxyStopService(); hevStarted = false; }
        if (tun != null) try { tun.close(); } catch (IOException ignored) {}
        tun = null;
        if (portServer != null) portServer.stop(); portServer = null;
        if (cloudflared != null) { cloudflared.destroy(); cloudflared = null; }
        if (transport != null) { transport.close(); transport = null; }
    }
    @Override public void onRevoke() {
        new android.os.Handler(getMainLooper()).post(() -> { if (active != 0) disconnect(); });
    }
    @Override public void onDestroy() {
        if (active != 0) {
            active = 0;
            Socket socket = probe;
            if (socket != null) try { socket.close(); } catch (IOException ignored) {}
            worker.execute(this::release);
            MainActivity.emitState(MainActivity.State.IDLE, "");
        }
        worker.shutdown();
        super.onDestroy();
    }
}
