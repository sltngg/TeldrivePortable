package id.teldrive.portable;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Menjalankan rclone (fork tgdrive/rclone, backend teldrive) sebagai SATU
 * proses serve http di loopback 127.0.0.1:8081 untuk memutar video di app
 * lain (mpv/nPlayer, GET + range/seek). Explorer di app memakai RC API
 * rclone yang menempel di proses yang sama (127.0.0.1:5572, auth acak dari
 * ConfigStore) untuk listing/rename/copy/cut/hapus — tanpa proses kedua.
 * Backend rclone berbicara ke API Teldrive lokal (api_host + api_key dari
 * Settings -> API keys), jadi Teldrive harus sudah berjalan sebelum ini.
 */
final class RcloneManager {
    private final Bins bins;
    private final ConfigStore cfg;
    private final File home;
    private final File cacheDir;
    private final File configFile;
    private Process proc;

    RcloneManager(Context c, Bins bins, ConfigStore cfg) {
        this.bins = bins;
        this.cfg = cfg;
        home = new File(c.getFilesDir(), "rclone");
        cacheDir = new File(c.getCacheDir(), "rclone");
        configFile = new File(home, "rclone.conf");
    }

    synchronized boolean isAlive() {
        return proc != null && proc.isAlive();
    }

    synchronized String exitInfo() {
        if (proc == null) return "-";
        try {
            return String.valueOf(proc.exitValue());
        } catch (IllegalThreadStateException e) {
            return "masih berjalan";
        }
    }

    private void writeConfig(String apiHost) throws IOException {
        String key = cfg.getRcloneApiKey().trim();
        if (key.isEmpty()) {
            throw new IOException("API key rclone belum diisi (buat di Teldrive: Settings -> API keys)");
        }
        if (key.matches(".*\\s.*")) {
            throw new IOException("API key rclone tidak boleh mengandung spasi/baris baru");
        }
        home.mkdirs();
        cacheDir.mkdirs();
        String conf = "[teldrive]\n"
                + "type = teldrive\n"
                + "api_host = " + apiHost + "\n"
                + "api_key = " + key + "\n";
        try (FileOutputStream fo = new FileOutputStream(configFile)) {
            fo.write(conf.getBytes(StandardCharsets.UTF_8));
        }
        configFile.setReadable(false, false);
        configFile.setReadable(true, true);
        configFile.setWritable(false, false);
        configFile.setWritable(true, true);
    }

    private Map<String, String> env() {
        Map<String, String> m = bins.env();
        m.put("HOME", home.getAbsolutePath());
        m.put("XDG_CONFIG_HOME", home.getAbsolutePath());
        m.put("XDG_CACHE_HOME", cacheDir.getAbsolutePath());
        m.put("RCLONE_CONFIG", configFile.getAbsolutePath());
        // Batasi heap Go supaya RAM idle tidak membengkak; streaming tetap
        // cukup karena buffer/chunk di bawah kecil.
        m.put("GOMEMLIMIT", "192MiB");
        m.put("GOGC", "50");
        return m;
    }

    private List<String> serveCmd() {
        List<String> cmd = new ArrayList<>();
        cmd.add(bins.path("rclone").getPath());
        cmd.add("serve");
        cmd.add("http");
        cmd.add("teldrive:");
        cmd.add("--config");
        cmd.add(configFile.getPath());
        cmd.add("--addr");
        cmd.add("127.0.0.1:" + ConfigStore.RCLONE_HTTP_PORT);
        // Server HTTP hanya untuk putar/unduh; ubah file lewat RC Explorer.
        cmd.add("--read-only");
        // RC API untuk Explorer (listing/rename/copy/dll), auth wajib.
        cmd.add("--rc");
        cmd.add("--rc-addr");
        cmd.add("127.0.0.1:" + ConfigStore.RCLONE_RC_PORT);
        cmd.add("--rc-user");
        cmd.add(cfg.getRcUser());
        cmd.add("--rc-pass");
        cmd.add(cfg.getRcPass());
        cmd.add("--no-modtime");
        cmd.add("--poll-interval");
        cmd.add("0");
        cmd.add("--dir-cache-time");
        cmd.add("10m");
        // Buffer/chunk kecil demi RAM & baterai; seek tetap terbantu range request.
        cmd.add("--buffer-size");
        cmd.add("8M");
        cmd.add("--vfs-read-chunk-size");
        cmd.add("8M");
        cmd.add("--vfs-cache-mode");
        cmd.add("off");
        return cmd;
    }

    /**
     * Start server HTTP dan tunggu sampai port-nya mendengarkan.
     * apiHost = URL backend Teldrive internal (bukan proxy read-only).
     */
    synchronized void start(String apiHost) throws IOException, InterruptedException {
        if (isAlive()) return;
        stopLocked();
        if (!bins.has("rclone")) {
            throw new IOException("librclone.so tidak ada di jniLibs/arm64-v8a "
                    + "(build lewat workflow \"Build Rclone (Android arm64)\")");
        }
        if (cfg.getPort() == ConfigStore.RCLONE_HTTP_PORT
                || cfg.getPort() == ConfigStore.RCLONE_RC_PORT) {
            throw new IOException("Port Teldrive bentrok dengan port rclone ("
                    + ConfigStore.RCLONE_HTTP_PORT + "/" + ConfigStore.RCLONE_RC_PORT + ")");
        }
        writeConfig(apiHost);
        LogBuffer.log("rclone", "menjalankan serve http " + cfg.rcloneHttpUrl()
                + " (read-only, api_host=" + apiHost + ")");
        proc = ProcUtil.builder(serveCmd(), home, env()).start();
        ProcUtil.pump("rclone", proc, null);
        waitListening();
    }

    private void waitListening() throws IOException, InterruptedException {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            if (!isAlive()) {
                String info = exitInfo();
                stopLocked();
                throw new IOException("proses rclone berhenti (exit " + info + "); lihat log");
            }
            if (HttpProbe.tcp("127.0.0.1", ConfigStore.RCLONE_HTTP_PORT)
                    && HttpProbe.tcp("127.0.0.1", ConfigStore.RCLONE_RC_PORT)) {
                return;
            }
            Thread.sleep(500);
        }
        stopLocked();
        throw new IOException("server rclone tidak mendengarkan dalam 30 detik; lihat log");
    }

    synchronized void stop() {
        stopLocked();
    }

    private void stopLocked() {
        if (proc == null) return;
        LogBuffer.log("rclone", "menghentikan serve http (SIGTERM)");
        proc.destroy();
        try {
            if (!proc.waitFor(10, TimeUnit.SECONDS)) {
                LogBuffer.log("rclone", "tidak berhenti, SIGKILL");
                proc.destroyForcibly();
                proc.waitFor(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        proc = null;
    }
}
