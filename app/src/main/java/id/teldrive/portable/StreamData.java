package id.teldrive.portable;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Data Stream Mode yang sama persis dengan Drive Player PWA + Worker:
 * meta (info judul per folder), watchname (blok episode eb:judul#tahun),
 * progress (ringkasan per folder), watch (status lama), favorites.
 * Salinan lokal di SharedPreferences, sinkron per-baris ke Worker
 * (GET/POST /sync?key=STREAM_KEY), export/import JSON format
 * drive-player-db v1. Folder rclone dicocokkan ke meta lewat nama
 * (penunjuk n:<nama> dan field fn), karena ID Drive tidak ada di rclone.
 */
final class StreamData {
    private final SharedPreferences prefs;
    private final ConfigStore cfg;

    StreamData(Context c, ConfigStore cfg) {
        prefs = c.getSharedPreferences("stream", Context.MODE_PRIVATE);
        this.cfg = cfg;
    }

    // ---------- peta lokal ----------
    JSONObject map(String key) {
        try {
            return new JSONObject(prefs.getString(key, "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void saveMap(String key, JSONObject m) {
        prefs.edit().putString(key, m.toString()).apply();
    }

    JSONObject meta() { return map("meta"); }
    JSONObject watchname() { return map("watchname"); }
    JSONObject progress() { return map("progress"); }
    JSONObject watch() { return map("watch"); }

    JSONArray favorites() {
        try {
            return new JSONArray(prefs.getString("favorites", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    // ---------- meta per folder (cocokkan lewat nama) ----------
    static String norm(String n) {
        return n == null ? "" : n.trim().toLowerCase(Locale.US);
    }

    private JSONObject resolve(JSONObject map, JSONObject e) {
        if (e == null || e.optBoolean("del")) return null;
        if (e.has("to")) {
            JSONObject t = map.optJSONObject(e.optString("to"));
            return (t == null || t.optBoolean("del") || t.has("to")) ? null : t;
        }
        return e.optBoolean("off") ? null : e;
    }

    /** Meta judul untuk folder rclone bernama folderName (path sebagai id lokal). */
    JSONObject metaFor(String path, String folderName) {
        JSONObject map = meta();
        JSONObject byPath = map.optJSONObject(path);
        if (byPath != null && byPath.has("title")) {
            return byPath.optBoolean("off") || byPath.optBoolean("del") ? null : byPath;
        }
        if (folderName != null && folderName.trim().length() >= 3) {
            JSONObject r = resolve(map, map.optJSONObject("n:" + norm(folderName)));
            if (r != null) return r;
            // cocokkan field fn (nama folder asal di Drive)
            Iterator<String> it = map.keys();
            while (it.hasNext()) {
                JSONObject e = map.optJSONObject(it.next());
                if (e != null && e.has("title") && !e.optBoolean("off") && !e.optBoolean("del")
                        && norm(e.optString("fn")).equals(norm(folderName))) {
                    return e;
                }
            }
        }
        return null;
    }

    void setMeta(String path, String folderName, JSONObject m) {
        try {
            JSONObject map = meta();
            m.put("fn", folderName);
            m.put("ts", System.currentTimeMillis());
            map.put(path, m);
            if (folderName.trim().length() >= 3) {
                JSONObject ptr = new JSONObject();
                ptr.put("to", path);
                ptr.put("ts", m.optLong("ts"));
                map.put("n:" + norm(folderName), ptr);
                syncPut("folder", "n:" + norm(folderName), ptr);
            }
            saveMap("meta", map);
            syncPut("meta", path, m);
        } catch (Exception ignored) {
        }
    }

    // ---------- favorit ----------
    boolean isFavorite(String path, String folderName) {
        JSONArray fav = favorites();
        for (int i = 0; i < fav.length(); i++) {
            JSONObject f = fav.optJSONObject(i);
            if (f != null && (path.equals(f.optString("id"))
                    || norm(folderName).equals(norm(f.optString("name"))))) {
                return true;
            }
        }
        return false;
    }

    void toggleFavorite(String path, String folderName) {
        try {
            JSONArray fav = favorites();
            JSONArray out = new JSONArray();
            boolean found = false;
            for (int i = 0; i < fav.length(); i++) {
                JSONObject f = fav.optJSONObject(i);
                if (f != null && (path.equals(f.optString("id"))
                        || norm(folderName).equals(norm(f.optString("name"))))) {
                    found = true;
                    syncPut("favorites", f.optString("id"), null);
                } else if (f != null) {
                    out.put(f);
                }
            }
            if (!found) {
                JSONObject f = new JSONObject();
                f.put("id", path);
                f.put("name", folderName);
                out.put(f);
                syncPut("favorites", path, folderName);
            }
            prefs.edit().putString("favorites", out.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    // ---------- blok episode (watchname) ----------
    static String titleKey(JSONObject meta, String fallbackName) {
        if (meta != null && meta.has("tk")) return meta.optString("tk");
        String title = meta != null ? meta.optString("title") : fallbackName;
        String year = meta != null ? meta.optString("year") : "";
        return title.trim().toLowerCase(Locale.US) + "#" + year;
    }

    /** status: "finished" | "watching" | null untuk season/episode. */
    String epStatus(String tk, int season, int ep) {
        JSONObject block = watchname().optJSONObject(ebKey(tk, season, ep));
        if (block == null) return null;
        Map<Integer, String> decoded = decodeBlock(block);
        return decoded.get(ep);
    }

    void setEpStatus(String tk, int season, int ep, String status) {
        try {
            JSONObject map = watchname();
            String key = ebKey(tk, season, ep);
            Map<Integer, String> decoded = decodeBlock(map.optJSONObject(key));
            if (status == null) decoded.remove(ep);
            else decoded.put(ep, status);
            JSONObject encoded = encodeBlock(decoded);
            if (encoded == null) map.remove(key);
            else map.put(key, encoded);
            saveMap("watchname", map);
            syncPut("watchname", key, encoded);
        } catch (Exception ignored) {
        }
    }

    private static String ebKey(String tk, int season, int ep) {
        return "eb:" + tk + "|" + season + "|" + (ep / 100);
    }

    private static Map<Integer, String> decodeBlock(JSONObject block) {
        Map<Integer, String> out = new TreeMap<>();
        if (block == null) return out;
        parseRanges(block.optString("w"), out, "watching");
        parseRanges(block.optString("f"), out, "finished");
        return out;
    }

    private static void parseRanges(String str, Map<Integer, String> out, String val) {
        if (str == null || str.isEmpty()) return;
        for (String p : str.split(",")) {
            String[] ab = p.split("-");
            try {
                int a = Integer.parseInt(ab[0]);
                int b = ab.length > 1 ? Integer.parseInt(ab[1]) : a;
                for (int i = a; i <= b && i < a + 1000; i++) out.put(i, val);
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private static JSONObject encodeBlock(Map<Integer, String> decoded) throws Exception {
        List<Integer> f = new ArrayList<>(), w = new ArrayList<>();
        for (Map.Entry<Integer, String> e : decoded.entrySet()) {
            if ("finished".equals(e.getValue())) f.add(e.getKey());
            else if ("watching".equals(e.getValue())) w.add(e.getKey());
        }
        if (f.isEmpty() && w.isEmpty()) return null;
        JSONObject r = new JSONObject();
        if (!f.isEmpty()) r.put("f", packRanges(f));
        if (!w.isEmpty()) r.put("w", packRanges(w));
        return r;
    }

    private static String packRanges(List<Integer> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); ) {
            int j = i;
            while (j + 1 < list.size() && list.get(j + 1) == list.get(j) + 1) j++;
            if (sb.length() > 0) sb.append(',');
            sb.append(j > i ? list.get(i) + "-" + list.get(j) : String.valueOf(list.get(i)));
            i = j + 1;
        }
        return sb.toString();
    }

    /** Ringkasan progress per folder (untuk tab Nonton/Tamat di perangkat lain). */
    void recordProgress(String path, String name, int total, int watched, int partial) {
        try {
            JSONObject map = progress();
            JSONObject e = new JSONObject();
            e.put("n", name);
            e.put("t", total);
            e.put("w", watched);
            e.put("p", partial);
            e.put("ts", System.currentTimeMillis());
            map.put(path, e);
            saveMap("progress", map);
            syncPut("progress", path, e);
        } catch (Exception ignored) {
        }
    }

    // ---------- sinkron Worker ----------
    private JSONObject dirty() {
        return map("dirty");
    }

    void syncPut(String type, String key, Object value) {
        try {
            JSONObject d = dirty();
            if (value == null) d.put(type + "|" + key, JSONObject.NULL);
            else if (value instanceof String) d.put(type + "|" + key, JSONObject.quote((String) value));
            else d.put(type + "|" + key, value.toString());
            saveMap("dirty", d);
        } catch (Exception ignored) {
        }
    }

    boolean hasWorker() {
        return !cfg.getStreamKey().isEmpty() && !cfg.getWorkerUrl().isEmpty();
    }

    /** Tarik perubahan dari Worker lalu kirim antrean lokal. Blocking. */
    String syncNow() throws Exception {
        if (!hasWorker()) return "Kunci akses belum diisi";
        flushDirty();
        long since = prefs.getLong("cursor", 0);
        int got = 0;
        for (int guard = 0; guard < 200; guard++) {
            String url = cfg.getWorkerUrl() + "/sync?key="
                    + URLEncoder.encode(cfg.getStreamKey(), "UTF-8")
                    + "&since=" + since + "&limit=2000";
            JSONObject res = new JSONObject(httpGet(url));
            JSONArray rows = res.optJSONArray("rows");
            if (rows != null && rows.length() > 0) {
                applyRows(rows);
                got += rows.length();
            }
            if (res.has("last")) since = res.optLong("last", since);
            prefs.edit().putLong("cursor", since).apply();
            if (!res.optBoolean("more")) break;
        }
        flushDirty();
        return "Sinkron selesai (" + got + " baris dari cloud)";
    }

    private void flushDirty() throws Exception {
        JSONObject d = dirty();
        if (d.length() == 0) return;
        List<String> keys = new ArrayList<>();
        Iterator<String> it = d.keys();
        while (it.hasNext()) keys.add(it.next());
        for (int i = 0; i < keys.size(); i += 300) {
            JSONArray rows = new JSONArray();
            List<String> part = keys.subList(i, Math.min(keys.size(), i + 300));
            for (String k : part) {
                int sep = k.indexOf('|');
                JSONObject row = new JSONObject();
                row.put("t", k.substring(0, sep));
                row.put("k", k.substring(sep + 1));
                Object v = d.opt(k);
                row.put("v", v == JSONObject.NULL ? JSONObject.NULL : v);
                rows.put(row);
            }
            JSONObject body = new JSONObject();
            body.put("key", cfg.getStreamKey());
            body.put("rows", rows);
            httpPost(cfg.getWorkerUrl() + "/sync", body.toString());
            for (String k : part) d.remove(k);
            saveMap("dirty", d);
        }
    }

    private void applyRows(JSONArray rows) {
        Map<String, List<JSONObject>> by = new LinkedHashMap<>();
        JSONObject d = dirty();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            if (d.has(r.optString("t") + "|" + r.optString("k"))) continue;
            by.computeIfAbsent(r.optString("t"), x -> new ArrayList<>()).add(r);
        }
        if (by.containsKey("favorites")) {
            try {
                JSONArray list = favorites();
                for (JSONObject r : by.get("favorites")) {
                    String id = r.optString("k");
                    Object v = parseVal(r);
                    JSONArray out = new JSONArray();
                    boolean found = false;
                    for (int j = 0; j < list.length(); j++) {
                        JSONObject f = list.optJSONObject(j);
                        if (f != null && id.equals(f.optString("id"))) {
                            found = true;
                            if (v != null) {
                                f.put("name", String.valueOf(v));
                                out.put(f);
                            }
                        } else if (f != null) {
                            out.put(f);
                        }
                    }
                    if (!found && v != null) {
                        JSONObject f = new JSONObject();
                        f.put("id", id);
                        f.put("name", String.valueOf(v));
                        out.put(f);
                    }
                    list = out;
                }
                prefs.edit().putString("favorites", list.toString()).apply();
            } catch (Exception ignored) {
            }
        }
        applyMap("watch", by.get("watch"));
        applyMap("watchname", by.get("watchname"));
        List<JSONObject> metaRows = new ArrayList<>();
        if (by.get("meta") != null) metaRows.addAll(by.get("meta"));
        if (by.get("folder") != null) metaRows.addAll(by.get("folder"));
        if (!metaRows.isEmpty()) applyMap("meta", metaRows);
        applyMap("progress", by.get("progress"));
    }

    private Object parseVal(JSONObject row) {
        if (row.isNull("v")) return null;
        String v = row.optString("v", null);
        if (v == null) return null;
        try {
            return new JSONObject(v);
        } catch (Exception e) {
            try {
                return new JSONArray(v);
            } catch (Exception e2) {
                // string JSON ter-quote atau teks biasa
                if (v.length() >= 2 && v.startsWith("\"")) {
                    try {
                        return new JSONArray("[" + v + "]").optString(0);
                    } catch (Exception ignored) {
                    }
                }
                return v;
            }
        }
    }

    private void applyMap(String storageKey, List<JSONObject> rows) {
        if (rows == null || rows.isEmpty()) return;
        try {
            JSONObject map = map(storageKey);
            for (JSONObject r : rows) {
                Object v = parseVal(r);
                if (v == null) map.remove(r.optString("k"));
                else map.put(r.optString("k"), v);
            }
            saveMap(storageKey, map);
        } catch (Exception ignored) {
        }
    }

    // ---------- export / import (format drive-player-db v1) ----------
    String exportJson() throws Exception {
        JSONObject out = new JSONObject();
        out.put("app", "drive-player-db");
        out.put("v", 1);
        out.put("at", new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                .format(new java.util.Date()));
        out.put("meta", meta());
        out.put("watchname", watchname());
        out.put("progress", progress());
        out.put("watch", watch());
        out.put("favorites", favorites());
        return out.toString();
    }

    /** Gabung data import (yang sudah ada tidak ditimpa kecuali lebih baru), lalu antrekan ke cloud. */
    String importJson(String text) throws Exception {
        JSONObject obj = new JSONObject(text);
        if (!"drive-player-db".equals(obj.optString("app"))) {
            throw new Exception("Bukan file ekspor Drive Player.");
        }
        int[] stat = {0, 0};
        saveMap("meta", mergeMap(meta(), obj.optJSONObject("meta"), true, stat));
        saveMap("progress", mergeMap(progress(), obj.optJSONObject("progress"), true, stat));
        saveMap("watch", mergeMap(watch(), obj.optJSONObject("watch"), false, stat));
        // watchname: gabung blok episode
        JSONObject wn = watchname();
        JSONObject incWn = obj.optJSONObject("watchname");
        if (incWn != null) {
            Iterator<String> it = incWn.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (!wn.has(k)) {
                    wn.put(k, incWn.opt(k));
                    stat[0]++;
                } else if (k.startsWith("eb:")) {
                    Map<Integer, String> merged = decodeBlock(wn.optJSONObject(k));
                    Map<Integer, String> inc = decodeBlock(incWn.optJSONObject(k));
                    boolean changed = false;
                    for (Map.Entry<Integer, String> e : inc.entrySet()) {
                        if (!merged.containsKey(e.getKey())) {
                            merged.put(e.getKey(), e.getValue());
                            changed = true;
                        }
                    }
                    if (changed) {
                        JSONObject enc = encodeBlock(merged);
                        if (enc == null) wn.remove(k);
                        else wn.put(k, enc);
                        stat[1]++;
                    }
                }
            }
        }
        saveMap("watchname", wn);
        JSONArray fav = favorites();
        java.util.Set<String> have = new java.util.HashSet<>();
        for (int i = 0; i < fav.length(); i++) {
            JSONObject f = fav.optJSONObject(i);
            if (f != null) have.add(f.optString("id"));
        }
        JSONArray incFav = obj.optJSONArray("favorites");
        if (incFav != null) {
            for (int i = 0; i < incFav.length(); i++) {
                JSONObject f = incFav.optJSONObject(i);
                if (f != null && !have.contains(f.optString("id"))) {
                    fav.put(f);
                    stat[0]++;
                }
            }
        }
        prefs.edit().putString("favorites", fav.toString()).apply();
        int pushed = pushAllLocal();
        return "Import selesai: " + stat[0] + " baris baru, " + stat[1]
                + " diperbarui, " + pushed + " diantrekan ke cloud.";
    }

    private JSONObject mergeMap(JSONObject cur, JSONObject inc, boolean newer, int[] stat)
            throws Exception {
        if (inc == null) return cur;
        Iterator<String> it = inc.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (!cur.has(k)) {
                cur.put(k, inc.opt(k));
                stat[0]++;
            } else if (newer && tsOf(inc.optJSONObject(k)) > tsOf(cur.optJSONObject(k))) {
                cur.put(k, inc.opt(k));
                stat[1]++;
            }
        }
        return cur;
    }

    private static long tsOf(JSONObject o) {
        if (o == null) return 0;
        return Math.max(o.optLong("ts", 0), o.optLong("t", 0));
    }

    int pushAllLocal() {
        int n = 0;
        JSONObject meta = meta();
        Iterator<String> it = meta.keys();
        while (it.hasNext()) {
            String k = it.next();
            syncPut(metaSyncType(k), k, meta.opt(k));
            n++;
        }
        n += pushMap("watchname", watchname());
        n += pushMap("progress", progress());
        n += pushMap("watch", watch());
        JSONArray fav = favorites();
        for (int i = 0; i < fav.length(); i++) {
            JSONObject f = fav.optJSONObject(i);
            if (f != null) {
                syncPut("favorites", f.optString("id"), f.optString("name"));
                n++;
            }
        }
        return n;
    }

    private int pushMap(String type, JSONObject map) {
        int n = 0;
        Iterator<String> it = map.keys();
        while (it.hasNext()) {
            String k = it.next();
            syncPut(type, k, map.opt(k));
            n++;
        }
        return n;
    }

    private static String metaSyncType(String k) {
        return k.length() > 1 && k.charAt(1) == ':' && "kanh".indexOf(k.charAt(0)) >= 0
                ? "folder" : "meta";
    }

    // ---------- HTTP ----------
    static String httpGet(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        int code = c.getResponseCode();
        String text = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
        if (code >= 400) throw new Exception("HTTP " + code + ": " + text);
        return text;
    }

    static String httpPost(String url, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        String text = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
        if (code >= 400) throw new Exception("HTTP " + code + ": " + text);
        return text;
    }

    private static String readAll(java.io.InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }
}
