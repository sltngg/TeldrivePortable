package id.teldrive.portable;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;

import java.io.File;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lokasi binary native. Android 10+ memblokir exec dari filesDir, jadi semua
 * executable dikirim sebagai lib*.so di jniLibs/arm64-v8a dan dieksekusi dari
 * nativeLibraryDir (symlink di filesDir/bin -> lib*.so untuk nama yang rapi).
 */
final class Bins {
    static final Map<String, String> NAMES = new LinkedHashMap<>();

    static {
        NAMES.put("teldrive", "libteldrive.so");
        NAMES.put("rclone", "librclone.so");
    }

    final File nativeDir;
    final File binDir;
    private final File filesDir;
    private final File cacheDir;

    Bins(Context c) {
        nativeDir = new File(c.getApplicationInfo().nativeLibraryDir);
        filesDir = c.getFilesDir();
        cacheDir = c.getCacheDir();
        binDir = new File(filesDir, "bin");
    }

    void link() {
        binDir.mkdirs();
        for (Map.Entry<String, String> e : NAMES.entrySet()) {
            File target = new File(nativeDir, e.getValue());
            File link = new File(binDir, e.getKey());
            link.delete();
            if (!target.isFile()) continue;
            try {
                Os.symlink(target.getAbsolutePath(), link.getAbsolutePath());
            } catch (ErrnoException ex) {
                LogBuffer.log("bins", "symlink " + e.getKey() + " gagal: " + ex.getMessage());
            }
        }
    }

    boolean has(String name) {
        String lib = NAMES.get(name);
        return lib != null && new File(nativeDir, lib).isFile();
    }

    File path(String name) {
        return new File(binDir, name);
    }

    String report() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : NAMES.entrySet()) {
            File f = new File(nativeDir, e.getValue());
            sb.append(e.getKey()).append(": ")
                    .append(f.isFile() ? "ADA (" + f.length() / 1024 + " KB)" : "TIDAK ADA (" + e.getValue() + ")")
                    .append('\n');
        }
        return sb.toString();
    }

    /** Environment untuk semua child process. */
    Map<String, String> env() {
        Map<String, String> m = new HashMap<>();
        m.put("LD_LIBRARY_PATH", nativeDir.getAbsolutePath());
        m.put("HOME", new File(filesDir, "teldrive").getAbsolutePath());
        m.put("TMPDIR", cacheDir.getAbsolutePath());
        m.put("LANG", "C");
        m.put("SSL_CERT_DIR", "/system/etc/security/cacerts");
        // Proses Go (teldrive/rclone): GC lebih rajin + soft limit heap supaya
        // RAM idle tidak membengkak di HP. Rclone menimpa limit ini lebih kecil.
        m.put("GOGC", "50");
        m.put("GOMEMLIMIT", "512MiB");
        return m;
    }
}
