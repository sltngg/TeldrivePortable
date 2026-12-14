package id.teldrive.portable;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Menjalankan binary Teldrive (Go, di-build untuk Android arm64) sebagai child process. */
final class TeldriveManager {
    private final Bins bins;
    private final ConfigStore cfg;
    private final File home;
    private final File configFile;
    private Process proc;

    TeldriveManager(Context c, Bins bins, ConfigStore cfg) {
        this.bins = bins;
        this.cfg = cfg;
        home = new File(c.getFilesDir(), "teldrive");
        configFile = new File(home, "config.toml");
    }

    /** Port tempat Teldrive sebenarnya mendengarkan. Mode read-only: port lain, proxy memakai port publik. */
    int backendPort() {
        int p = cfg.getPort();
        if (!cfg.isReadOnly()) return p;
        return p < 55000 ? p + 10000 : p - 10000;
    }

    String backendUrl() {
        return "http://127.0.0.1:" + backendPort();
    }

    synchronized boolean isAlive() {
        return proc != null && proc.isAlive();
    }

    synchronized String exitCode() {
        if (proc == null) return "-";
        try {
            return String.valueOf(proc.exitValue());
        } catch (IllegalThreadStateException e) {
            return "masih berjalan";
        }
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void writeConfig() throws IOException {
        String db = cfg.getDbUrl();
        String sk = cfg.getSigningKey();
        String dk = cfg.getDataKey();
        if (db.isEmpty() || sk.isEmpty() || dk.isEmpty()) {
            throw new IOException("PostgreSQL URL (VPS) / signing-key / data-key belum diisi");
        }
        home.mkdirs();
        String toml = "[database]\nurl = \"" + esc(db) + "\"\n\n"
                + "[security]\nsigning-key = \"" + esc(sk) + "\"\ndata-key = \"" + esc(dk) + "\"\n";
        try (FileOutputStream fo = new FileOutputStream(configFile)) {
            fo.write(toml.getBytes(StandardCharsets.UTF_8));
        }
        configFile.setReadable(false, false);
        configFile.setReadable(true, true);
        configFile.setWritable(false, false);
        configFile.setWritable(true, true);
    }

    synchronized void start() throws IOException {
        if (isAlive()) return;
        if (!bins.has("teldrive")) {
            throw new IOException("libteldrive.so tidak ada di jniLibs/arm64-v8a (lihat docs/NEXT_STEPS.md)");
        }
        writeConfig();
        List<String> cmd = new ArrayList<>();
        cmd.add(bins.path("teldrive").getPath());
        boolean ro = cfg.isReadOnly();
        String listen = ro ? "127.0.0.1:" + backendPort() : cfg.getListen();
        String args = cfg.getTdArgs()
                .replace("{CONFIG}", configFile.getPath())
                .replace("{LISTEN}", listen);
        // Read-only: matikan worker job latar supaya tidak berebut job dengan Teldrive di VPS.
        if (ro && !args.contains("--jobs-run-workers")) args += " --jobs-run-workers=false";
        for (String a : args.trim().split("\\s+")) {
            if (!a.isEmpty()) cmd.add(a);
        }
        LogBuffer.log("teldrive", "menjalankan: teldrive " + args.replace(configFile.getPath(), "<config>")
                + (ro ? "  [read-only]" : ""));
        proc = ProcUtil.builder(cmd, home, bins.env()).start();
        ProcUtil.pump("teldrive", proc, null);
    }

    synchronized void stop() {
        if (proc == null) return;
        LogBuffer.log("teldrive", "menghentikan proses (SIGTERM)");
        proc.destroy();
        try {
            if (!proc.waitFor(15, TimeUnit.SECONDS)) {
                LogBuffer.log("teldrive", "tidak berhenti, SIGKILL");
                proc.destroyForcibly();
                proc.waitFor(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        proc = null;
    }
}
