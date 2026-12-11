package id.teldrive.portable;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

final class ProcUtil {
    static final class Result {
        int exit = -1;
        boolean timedOut;
        String output = "";
    }

    private ProcUtil() {}

    static ProcessBuilder builder(List<String> cmd, File dir, Map<String, String> env) {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        if (dir != null) {
            dir.mkdirs();
            pb.directory(dir);
        }
        if (env != null) pb.environment().putAll(env);
        pb.redirectErrorStream(true);
        return pb;
    }

    /** Menyalurkan output proses ke LogBuffer (dan sink bila ada). */
    static Thread pump(final String tag, final Process p, final StringBuilder sink) {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    LogBuffer.log(tag, line);
                    if (sink != null) {
                        synchronized (sink) {
                            sink.append(line).append('\n');
                        }
                    }
                }
            } catch (IOException ignored) {
                // stream ditutup saat proses berakhir
            }
        }, "pump-" + tag);
        t.setDaemon(true);
        t.start();
        return t;
    }

    static Result run(String tag, List<String> cmd, File dir, Map<String, String> env, long timeoutMs) {
        Result r = new Result();
        StringBuilder sb = new StringBuilder();
        try {
            Process p = builder(cmd, dir, env).start();
            Thread t = pump(tag, p, sb);
            if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                r.timedOut = true;
                r.exit = -1;
                LogBuffer.log(tag, "timeout setelah " + timeoutMs + " ms");
            } else {
                r.exit = p.exitValue();
            }
            t.join(2000);
        } catch (IOException e) {
            LogBuffer.log(tag, "gagal menjalankan: " + e.getMessage());
            sb.append(e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (sb) {
            r.output = sb.toString();
        }
        return r;
    }
}
