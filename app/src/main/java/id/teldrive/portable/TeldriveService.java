package id.teldrive.portable;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Foreground service yang menjalankan Teldrive lokal (PostgreSQL ada di VPS,
 * remote) dan, bila diaktifkan, rclone read-only untuk explorer/streaming.
 */
public class TeldriveService extends Service {
    static final String ACTION_START = "id.teldrive.portable.action.START";
    static final String ACTION_STOP = "id.teldrive.portable.action.STOP";
    private static final String CHANNEL = "teldrive_server";
    private static final int NOTIF_ID = 1;

    enum State { STOPPED, STARTING, RUNNING, STOPPING, ERROR }

    static volatile State tdState = State.STOPPED;
    static volatile State rcState = State.STOPPED;
    static volatile int httpCode = -1;
    static volatile boolean proxyActive = false;
    static volatile String lastError = "";
    static volatile String rcError = "";

    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService monitor = Executors.newSingleThreadScheduledExecutor();
    private ConfigStore cfg;
    private Bins bins;
    private TeldriveManager td;
    private RcloneManager rc;
    private ReadOnlyProxy proxy;
    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        LogBuffer.init(this);
        cfg = new ConfigStore(this);
        bins = new Bins(this);
        td = new TeldriveManager(this, bins, cfg);
        rc = new RcloneManager(this, bins, cfg);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Server Teldrive",
                NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        // Cek kesehatan 60 detik sekali saja demi baterai; cukup untuk deteksi mati.
        monitor.scheduleWithFixedDelay(this::monitorTick, 60, 60, TimeUnit.SECONDS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(a)) {
            acquireWakeLock();
            exec.execute(this::doStop);
            return START_NOT_STICKY;
        }
        startForegroundCompat("Memulai Teldrive...");
        acquireWakeLock();
        exec.execute(this::doStart);
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        monitor.shutdownNow();
        if (rc != null) rc.stop();
        stopProxy();
        if (td != null) td.stop();
        exec.shutdownNow();
        releaseWakeLock();
        super.onDestroy();
    }

    // ---- alur ----
    private void doStart() {
        if (tdState == State.RUNNING) {
            releaseWakeLock();
            return;
        }
        lastError = "";
        rcError = "";
        httpCode = -1;
        try {
            tdState = State.STARTING;
            bins.link();
            td.start();
            waitForHttp(td.backendUrl() + "/health/ready", 90_000);
            if (cfg.isReadOnly()) {
                proxy = new ReadOnlyProxy(cfg.getPort(), td.backendPort(), s -> LogBuffer.log("proxy", s));
                proxy.start();
                proxyActive = true;
                httpCode = HttpProbe.get(cfg.baseUrl() + "/health/ready");
            }
            tdState = State.RUNNING;
            LogBuffer.log("service", "Teldrive berjalan" + (cfg.isReadOnly() ? " (read-only)" : ""));
            startRclone();
            notifyText("Teldrive berjalan di " + cfg.getListen() + (cfg.isReadOnly() ? " (read-only)" : "")
                    + (rcState == State.RUNNING ? " + rclone " + cfg.rcloneHttpUrl() : ""));
            // Lepas wakelock: saat layar nyala CPU memang bangun, saat video
            // diputar player (mpv/nPlayer) memegang wakelock-nya sendiri.
            // Idle + layar mati CPU boleh tidur supaya baterai hemat.
            releaseWakeLock();
        } catch (Exception e) {
            lastError = e.getMessage();
            LogBuffer.log("service", "GAGAL: " + lastError);
            tdState = State.ERROR;
            rc.stop();
            rcState = State.STOPPED;
            stopProxy();
            td.stop();
            httpCode = -1;
            finishService();
        }
    }

    /** Rclone opsional: gagalnya tidak mematikan Teldrive, tapi dilaporkan jelas. */
    private void startRclone() {
        if (!cfg.isRcloneEnabled()) {
            rcState = State.STOPPED;
            return;
        }
        rcState = State.STARTING;
        try {
            // api_host ke backend internal, bukan proxy read-only: rclone butuh API
            // penuh untuk listing; server rclone-nya sendiri yang read-only.
            rc.start(td.backendUrl());
            rcState = State.RUNNING;
            LogBuffer.log("service", "rclone berjalan: HTTP " + cfg.rcloneHttpUrl() + " + RC Explorer)");
        } catch (Exception e) {
            rcError = e.getMessage() == null ? e.toString() : e.getMessage();
            rcState = State.ERROR;
            LogBuffer.log("service", "rclone GAGAL (Teldrive tetap jalan): " + rcError);
        }
    }

    private void doStop() {
        tdState = State.STOPPING;
        rcState = State.STOPPING;
        rc.stop();
        rcState = State.STOPPED;
        stopProxy();
        td.stop();
        tdState = State.STOPPED;
        httpCode = -1;
        LogBuffer.log("service", "dihentikan");
        finishService();
    }

    private void finishService() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        releaseWakeLock();
        stopSelf();
    }

    private void stopProxy() {
        if (proxy != null) {
            proxy.stop();
            proxy = null;
        }
        proxyActive = false;
    }

    private void waitForHttp(String url, long timeoutMs) throws IOException, InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (!td.isAlive()) {
                throw new IOException("proses teldrive berhenti (exit " + td.exitCode() + "); lihat log");
            }
            int code = HttpProbe.get(url);
            if (code > 0) {
                httpCode = code;
                return;
            }
            Thread.sleep(1000);
        }
        throw new IOException("HTTP server tidak merespons dalam " + (timeoutMs / 1000) + " detik");
    }

    private void monitorTick() {
        try {
            if (tdState == State.RUNNING) {
                httpCode = HttpProbe.get(cfg.baseUrl() + "/health/ready");
            }
            if (tdState == State.RUNNING && proxy != null && !proxy.isRunning()) {
                tdState = State.ERROR;
                lastError = "proxy read-only berhenti";
                LogBuffer.log("service", lastError);
            }
            if (tdState == State.RUNNING && rcState == State.RUNNING && !rc.isAlive()) {
                rcState = State.ERROR;
                rcError = "rclone berhenti tiba-tiba (" + rc.exitInfo() + ")";
                LogBuffer.log("service", rcError);
                notifyText("rclone berhenti: " + rcError);
            }
            if (tdState == State.RUNNING && !td.isAlive()) {
                tdState = State.ERROR;
                lastError = "teldrive berhenti tiba-tiba (exit " + td.exitCode() + ")";
                LogBuffer.log("service", lastError);
                rc.stop();
                rcState = State.STOPPED;
                notifyText("Teldrive berhenti: " + lastError);
            }
        } catch (Throwable t) {
            LogBuffer.log("service", "monitor error: " + t);
        }
    }

    // ---- notifikasi & wakelock ----
    private Notification buildNotification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, TeldriveService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Teldrive Portable")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                        "Stop", stop).build())
                .build();
    }

    private void startForegroundCompat(String text) {
        Notification n = buildNotification(text);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void notifyText(String text) {
        getSystemService(NotificationManager.class).notify(NOTIF_ID, buildNotification(text));
    }

    /**
     * Wakelock SEMENTARA (maks 3 menit) hanya selama transisi start/stop,
     * bukan selama service berjalan. Dulu dipegang terus sehingga CPU tidak
     * pernah tidur dan baterai terkuras saat idle layar mati. Sekarang:
     * layar nyala -> CPU bangun; streaming -> player memegang wakelock-nya;
     * idle layar mati -> CPU tidur, server ikut jeda sampai HP bangun.
     */
    private void acquireWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "teldrive:transisi");
            wakeLock.setReferenceCounted(false);
        }
        wakeLock.acquire(3 * 60 * 1000L);
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
    }
}
