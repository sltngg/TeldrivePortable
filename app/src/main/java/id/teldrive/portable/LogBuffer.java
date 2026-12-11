package id.teldrive.portable;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;

/** Log in-memory + file. JANGAN pernah mencatat secret/config di sini. */
final class LogBuffer {
    private static final int MAX_LINES = 1500;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private static File file;
    private static long version;

    private LogBuffer() {}

    static synchronized void init(Context c) {
        if (file != null) return;
        File d = new File(c.getFilesDir(), "logs");
        d.mkdirs();
        file = new File(d, "app.log");
        if (file.length() > 2_000_000L) file.delete();
    }

    static synchronized void log(String tag, String msg) {
        String line = FMT.format(new Date()) + " [" + tag + "] " + msg;
        Log.i("TeldrivePortable", line);
        LINES.addLast(line);
        while (LINES.size() > MAX_LINES) LINES.removeFirst();
        version++;
        if (file != null) {
            try (FileWriter w = new FileWriter(file, true)) {
                w.write(line);
                w.write('\n');
            } catch (IOException ignored) {
                // log file gagal ditulis: abaikan, buffer memori tetap ada
            }
        }
    }

    static synchronized long version() {
        return version;
    }

    static synchronized String tail(int n) {
        int skip = Math.max(0, LINES.size() - n);
        StringBuilder sb = new StringBuilder();
        Iterator<String> it = LINES.iterator();
        int i = 0;
        while (it.hasNext()) {
            String s = it.next();
            if (i++ >= skip) sb.append(s).append('\n');
        }
        return sb.toString();
    }
}
