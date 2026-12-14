package id.teldrive.portable;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Klien RC API rclone (loopback, basic auth acak dari ConfigStore) untuk
 * Explorer: listing dan operasi file (rename/copy/cut/hapus/mkdir) lewat
 * backend teldrive. Semua method blocking — panggil dari thread latar.
 * Path di sini relatif terhadap root remote, tanpa slash di awal
 * ("" = root, "Film/2024" = folder).
 */
final class RcClient {
    static final class Entry {
        final String name;
        final String path; // relatif root, tanpa slash awal
        final boolean dir;
        final long size;
        final String modTime;

        Entry(String name, String path, boolean dir, long size, String modTime) {
            this.name = name;
            this.path = path;
            this.dir = dir;
            this.size = size;
            this.modTime = modTime;
        }
    }

    private final ConfigStore cfg;

    RcClient(ConfigStore cfg) {
        this.cfg = cfg;
    }

    List<Entry> list(String dir) throws Exception {
        JSONObject req = new JSONObject();
        req.put("fs", "teldrive:");
        req.put("remote", dir);
        JSONObject opt = new JSONObject();
        opt.put("noModTime", false);
        req.put("opt", opt);
        JSONArray arr = call("operations/list", req).optJSONArray("list");
        List<Entry> out = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String name = o.optString("Name");
                String path = o.optString("Path");
                if (path.isEmpty()) path = dir.isEmpty() ? name : dir + "/" + name;
                out.add(new Entry(name, path, o.optBoolean("IsDir"),
                        o.optLong("Size", -1), o.optString("ModTime")));
            }
        }
        return out;
    }

    /** Cari nama file/folder di seluruh remote (rekursif, dibatasi hasil). */
    List<Entry> search(String query, int limit) throws Exception {
        JSONObject req = new JSONObject();
        req.put("fs", "teldrive:");
        req.put("remote", "");
        JSONObject opt = new JSONObject();
        opt.put("recurse", true);
        opt.put("noModTime", false);
        req.put("opt", opt);
        JSONArray arr = call("operations/list", req).optJSONArray("list");
        String q = query.toLowerCase(java.util.Locale.US);
        List<Entry> out = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length() && out.size() < limit; i++) {
                JSONObject o = arr.getJSONObject(i);
                String name = o.optString("Name");
                if (!name.toLowerCase(java.util.Locale.US).contains(q)) continue;
                out.add(new Entry(name, o.optString("Path"), o.optBoolean("IsDir"),
                        o.optLong("Size", -1), o.optString("ModTime")));
            }
        }
        return out;
    }

    /** Upload satu file ke folder tujuan lewat RC operations/uploadfile. */
    void upload(String dir, String name, java.io.InputStream in) throws Exception {
        String boundary = "----teldrive" + System.nanoTime();
        String url = cfg.rcloneRcUrl() + "/operations/uploadfile?fs="
                + java.net.URLEncoder.encode("teldrive:", "UTF-8")
                + "&remote=" + java.net.URLEncoder.encode(dir, "UTF-8");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(10_000);
        c.setReadTimeout(30 * 60_000);
        c.setDoOutput(true);
        c.setChunkedStreamingMode(64 * 1024);
        String auth = cfg.getRcUser() + ":" + cfg.getRcPass();
        c.setRequestProperty("Authorization",
                "Basic " + Base64.encodeToString(auth.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        try (OutputStream os = c.getOutputStream()) {
            String head = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\""
                    + name.replace("\"", "") + "\"\r\n"
                    + "Content-Type: application/octet-stream\r\n\r\n";
            os.write(head.getBytes(StandardCharsets.UTF_8));
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            os.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        String text = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
        if (code >= 400) {
            throw new IOException("upload " + name + " gagal (" + code + "): " + text);
        }
    }

    void mkdir(String path) throws Exception {
        call("operations/mkdir", fsRemote(path));
    }

    /** Hapus file, atau folder beserta isinya (purge). */
    void delete(Entry e) throws Exception {
        call(e.dir ? "operations/purge" : "operations/deletefile", fsRemote(e.path));
    }

    /** Rename/pindah file atau folder ke path tujuan lengkap. */
    void move(Entry e, String dstPath) throws Exception {
        if (e.dir) {
            JSONObject req = new JSONObject();
            req.put("srcFs", "teldrive:" + e.path);
            req.put("dstFs", "teldrive:" + dstPath);
            req.put("deleteEmptySrcDirs", true);
            req.put("createEmptySrcDirs", true);
            call("sync/move", req);
            // Folder sumber kosong yang tertinggal dibersihkan; abaikan gagal.
            try {
                call("operations/purge", fsRemote(e.path));
            } catch (Exception ignored) {
            }
        } else {
            call("operations/movefile", srcDst(e.path, dstPath));
        }
    }

    /** Salin file atau folder ke path tujuan lengkap. */
    void copy(Entry e, String dstPath) throws Exception {
        if (e.dir) {
            JSONObject req = new JSONObject();
            req.put("srcFs", "teldrive:" + e.path);
            req.put("dstFs", "teldrive:" + dstPath);
            req.put("createEmptySrcDirs", true);
            call("sync/copy", req);
        } else {
            call("operations/copyfile", srcDst(e.path, dstPath));
        }
    }

    private JSONObject fsRemote(String path) throws Exception {
        JSONObject req = new JSONObject();
        req.put("fs", "teldrive:");
        req.put("remote", path);
        return req;
    }

    private JSONObject srcDst(String src, String dst) throws Exception {
        JSONObject req = new JSONObject();
        req.put("srcFs", "teldrive:");
        req.put("srcRemote", src);
        req.put("dstFs", "teldrive:");
        req.put("dstRemote", dst);
        return req;
    }

    private JSONObject call(String op, JSONObject req) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(cfg.rcloneRcUrl() + "/" + op).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(10_000);
        // Copy folder besar bisa lama; beri waktu longgar.
        c.setReadTimeout(10 * 60_000);
        c.setDoOutput(true);
        String auth = cfg.getRcUser() + ":" + cfg.getRcPass();
        c.setRequestProperty("Authorization",
                "Basic " + Base64.encodeToString(auth.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        c.setRequestProperty("Content-Type", "application/json");
        byte[] body = req.toString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = c.getOutputStream()) {
            os.write(body);
        }
        int code = c.getResponseCode();
        String text = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
        if (code >= 400) {
            String msg = text;
            try {
                msg = new JSONObject(text).optString("error", text);
            } catch (Exception ignored) {
            }
            throw new IOException("rclone RC " + op + " gagal (" + code + "): " + msg);
        }
        return text.trim().isEmpty() ? new JSONObject() : new JSONObject(text);
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }
}
