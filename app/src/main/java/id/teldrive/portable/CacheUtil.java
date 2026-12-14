package id.teldrive.portable;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Hitung & hapus semua cache aplikasi (internal, eksternal, code cache). */
final class CacheUtil {
    private CacheUtil() {
    }

    private static List<File> dirs(Context c) {
        List<File> out = new ArrayList<>();
        if (c.getCacheDir() != null) out.add(c.getCacheDir());
        if (c.getExternalCacheDir() != null) out.add(c.getExternalCacheDir());
        if (c.getCodeCacheDir() != null) out.add(c.getCodeCacheDir());
        return out;
    }

    static long sizeBytes(Context c) {
        long total = 0;
        for (File d : dirs(c)) total += sizeOf(d);
        return total;
    }

    private static long sizeOf(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long total = 0;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) total += sizeOf(k);
        }
        return total;
    }

    /** Hapus isi semua direktori cache; kembalikan byte yang terbebas. */
    static long clearAll(Context c) {
        long before = sizeBytes(c);
        for (File d : dirs(c)) {
            File[] kids = d.listFiles();
            if (kids != null) {
                for (File k : kids) deleteTree(k);
            }
        }
        long after = sizeBytes(c);
        LogBuffer.log("cache", "cache dibersihkan: " + human(before - after)
                + " (sisa " + human(after) + ")");
        return Math.max(0, before - after);
    }

    private static void deleteTree(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteTree(k);
            }
        }
        // File yang sedang dipakai proses (mis. rclone jalan) bisa gagal
        // dihapus; itu wajar dan akan bersih di kesempatan berikutnya.
        f.delete();
    }

    static String human(long size) {
        if (size < 1024) return size + " B";
        String[] units = {"KB", "MB", "GB", "TB"};
        double v = size;
        int u = -1;
        while (v >= 1024 && u < units.length - 1) {
            v /= 1024;
            u++;
        }
        return String.format(Locale.US, "%.1f %s", v, units[u]);
    }
}
