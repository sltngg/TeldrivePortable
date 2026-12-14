package id.teldrive.portable;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Diagnostik: membuktikan apa yang benar-benar ada dan bisa dieksekusi di perangkat. */
final class Diagnostics {
    private Diagnostics() {}

    static void run(Context c) {
        LogBuffer.log("diag", "perangkat=" + Build.MODEL + " SDK=" + Build.VERSION.SDK_INT
                + " ABI=" + Arrays.toString(Build.SUPPORTED_ABIS));
        Bins b = new Bins(c);
        b.link();
        LogBuffer.log("diag", "nativeLibraryDir=" + b.nativeDir);
        for (String line : b.report().split("\n")) LogBuffer.log("diag", line);
        File[] files = b.nativeDir.listFiles();
        if (files != null) {
            for (File f : files) LogBuffer.log("diag", "  lib: " + f.getName() + " " + f.length() / 1024 + " KB");
        }
        probe(b, "teldrive", "version");
        probe(b, "teldrive", "serve", "--help");
        probe(b, "rclone", "version");
        LogBuffer.log("diag", "selesai");
    }

    private static void probe(Bins b, String name, String... args) {
        if (!b.has(name)) {
            LogBuffer.log("diag", name + ": dilewati (binary tidak ada)");
            return;
        }
        List<String> cmd = new ArrayList<>();
        cmd.add(b.path(name).getPath());
        cmd.addAll(Arrays.asList(args));
        ProcUtil.Result r = ProcUtil.run("diag:" + name, cmd, c(b), b.env(), 20_000);
        LogBuffer.log("diag", name + " " + String.join(" ", args) + " -> exit " + r.exit
                + (r.timedOut ? " (timeout)" : ""));
    }

    private static File c(Bins b) {
        return b.binDir;
    }
}
