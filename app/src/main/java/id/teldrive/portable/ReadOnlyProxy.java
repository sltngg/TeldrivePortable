package id.teldrive.portable;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Reverse proxy loopback yang hanya meneruskan request baca (GET/HEAD/OPTIONS).
 * Method lain diblokir (403), kecuali path autentikasi/event yang diperlukan agar login tetap jalan.
 * Teldrive sebenarnya mendengarkan di targetPort; UI/WebView/Chrome/mpv memakai listenPort.
 * Tanpa dependensi Android supaya bisa diuji di JVM biasa.
 */
final class ReadOnlyProxy {
    /** Path yang boleh memakai method non-baca (login/refresh sesi, tiket event). Perlu diverifikasi di perangkat. */
    private static final String[] WRITE_ALLOW_PREFIXES = {"/api/v1/auth", "/api/v1/events"};
    private static final int MAX_HEAD = 64 * 1024;
    private static final int MAX_DRAIN = 1 << 20;

    private final int listenPort;
    private final int targetPort;
    private final Consumer<String> log;
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "ro-proxy");
        t.setDaemon(true);
        return t;
    });
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, Boolean> reported = new ConcurrentHashMap<>();
    private volatile ServerSocket server;
    private volatile boolean running;

    ReadOnlyProxy(int listenPort, int targetPort, Consumer<String> log) {
        this.listenPort = listenPort;
        this.targetPort = targetPort;
        this.log = log;
    }

    void start() throws IOException {
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), listenPort), 64);
        server = s;
        running = true;
        pool.execute(this::acceptLoop);
        log.accept("proxy read-only aktif: 127.0.0.1:" + listenPort + " -> " + targetPort);
    }

    boolean isRunning() {
        ServerSocket s = server;
        return running && s != null && !s.isClosed();
    }

    void stop() {
        running = false;
        closeQuietly(server);
        for (Socket s : open) closeQuietly(s);
        open.clear();
        pool.shutdownNow();
    }

    private void acceptLoop() {
        while (running) {
            try {
                final Socket c = server.accept();
                open.add(c);
                pool.execute(() -> handle(c));
            } catch (IOException e) {
                if (running) log.accept("accept gagal: " + e.getMessage());
                return;
            } catch (RuntimeException e) {
                return; // pool sudah ditutup
            }
        }
    }

    private void handle(Socket client) {
        Socket up = null;
        try {
            up = new Socket();
            up.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), targetPort), 3000);
            open.add(up);
            final Socket upF = up;
            client.setTcpNoDelay(true);
            up.setTcpNoDelay(true);
            InputStream cin = new BufferedInputStream(client.getInputStream(), 16 * 1024);
            OutputStream cout = client.getOutputStream();
            OutputStream uout = up.getOutputStream();
            final Object lock = new Object();
            pool.execute(() -> pipeDown(upF, client, lock));

            while (running) {
                byte[] head = readHead(cin);
                if (head == null) break;
                Req r = Req.parse(head);
                if (r == null) {
                    writeSync(cout, lock, simple(400, "Bad Request", "{\"error\":\"bad request\"}"));
                    break;
                }
                if (!allowed(r)) {
                    reportBlocked(r);
                    if (r.contentLength > 0 && r.contentLength <= MAX_DRAIN) skipFully(cin, r.contentLength);
                    writeSync(cout, lock, simple(403, "Forbidden", "{\"error\":\"read-only mode\"}"));
                    lingerClose(client);
                    return;
                }
                uout.write(head);
                if (r.contentLength > 0) copyFixed(cin, uout, r.contentLength);
                uout.flush();
            }
        } catch (IOException ignored) {
            // koneksi ditutup salah satu sisi
        } finally {
            closeQuietly(up);
            closeQuietly(client);
            if (up != null) open.remove(up);
            open.remove(client);
        }
    }

    private static void pipeDown(Socket up, Socket client, Object lock) {
        byte[] buf = new byte[32 * 1024];
        try {
            InputStream in = up.getInputStream();
            OutputStream out = client.getOutputStream();
            int n;
            while ((n = in.read(buf)) >= 0) {
                synchronized (lock) {
                    out.write(buf, 0, n);
                    out.flush();
                }
            }
        } catch (IOException ignored) {
            // selesai
        } finally {
            closeQuietly(client);
            closeQuietly(up);
        }
    }

    // ---- kebijakan ----
    static boolean allowed(Req r) {
        if (r.chunked || r.upgrade) return false;
        String m = r.method;
        if (m.equals("GET") || m.equals("HEAD") || m.equals("OPTIONS")) return true;
        String lower = r.path().toLowerCase(Locale.ROOT);
        if (!lower.startsWith("/") || lower.contains("..") || lower.contains("%2e")
                || lower.contains("%2f") || lower.contains("%5c") || lower.contains("//") || lower.contains("\\")) {
            return false;
        }
        for (String p : WRITE_ALLOW_PREFIXES) {
            if (lower.equals(p) || lower.startsWith(p + "/")) return true;
        }
        return false;
    }

    private void reportBlocked(Req r) {
        String key = r.method + " " + r.path();
        if (key.length() > 120) key = key.substring(0, 120);
        if (reported.size() < 200 && reported.putIfAbsent(key, Boolean.TRUE) == null) {
            log.accept("diblokir (read-only): " + key);
        }
    }

    // ---- parsing & IO ----
    static final class Req {
        String method;
        String target;
        long contentLength = -1;
        boolean chunked;
        boolean upgrade;

        String path() {
            int q = target.indexOf('?');
            return q >= 0 ? target.substring(0, q) : target;
        }

        static Req parse(byte[] head) {
            String text = new String(head, StandardCharsets.ISO_8859_1);
            String[] lines = text.split("\r\n");
            if (lines.length == 0) return null;
            String[] first = lines[0].split(" ");
            if (first.length != 3 || !first[2].startsWith("HTTP/")) return null;
            Req r = new Req();
            r.method = first[0].toUpperCase(Locale.ROOT);
            r.target = first[1];
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i];
                if (line.isEmpty()) break;
                int c = line.indexOf(':');
                if (c <= 0) return null;
                String name = line.substring(0, c).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(c + 1).trim();
                switch (name) {
                    case "content-length":
                        long v;
                        try {
                            v = Long.parseLong(value);
                        } catch (NumberFormatException e) {
                            return null;
                        }
                        if (v < 0 || (r.contentLength >= 0 && r.contentLength != v)) return null;
                        r.contentLength = v;
                        break;
                    case "transfer-encoding":
                        r.chunked = true;
                        break;
                    case "upgrade":
                        r.upgrade = true;
                        break;
                    default:
                        break;
                }
            }
            return r;
        }
    }

    /** Membaca header sampai CRLFCRLF. null bila EOF sebelum ada byte. */
    private static byte[] readHead(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(1024);
        int state = 0;
        int b;
        while ((b = in.read()) >= 0) {
            bo.write(b);
            if (bo.size() > MAX_HEAD) throw new IOException("header terlalu besar");
            if (b == '\r') {
                state = (state == 2) ? 3 : 1;
            } else if (b == '\n') {
                if (state == 1) {
                    state = 2;
                } else if (state == 3) {
                    return bo.toByteArray();
                } else {
                    state = 0;
                }
            } else {
                state = 0;
            }
        }
        if (bo.size() == 0) return null;
        throw new IOException("EOF di tengah header");
    }

    private static void copyFixed(InputStream in, OutputStream out, long n) throws IOException {
        byte[] buf = new byte[32 * 1024];
        long left = n;
        while (left > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (r < 0) throw new IOException("EOF di tengah body");
            out.write(buf, 0, r);
            left -= r;
        }
    }

    private static void skipFully(InputStream in, long n) throws IOException {
        byte[] buf = new byte[8 * 1024];
        long left = n;
        while (left > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (r < 0) return;
            left -= r;
        }
    }

    private static byte[] simple(int code, String text, String body) {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + code + " " + text + "\r\nContent-Type: application/json\r\nContent-Length: "
                + b.length + "\r\nConnection: close\r\n\r\n";
        byte[] h = head.getBytes(StandardCharsets.ISO_8859_1);
        byte[] all = new byte[h.length + b.length];
        System.arraycopy(h, 0, all, 0, h.length);
        System.arraycopy(b, 0, all, h.length, b.length);
        return all;
    }

    private static void writeSync(OutputStream out, Object lock, byte[] data) throws IOException {
        synchronized (lock) {
            out.write(data);
            out.flush();
        }
    }

    /** Tutup halus: kirim FIN lalu buang sisa kiriman klien (maks ~1 dtk) agar respons 403 tidak hilang oleh RST. */
    private static void lingerClose(Socket s) {
        try {
            s.shutdownOutput();
            s.setSoTimeout(300);
            long end = System.nanoTime() + 1_000_000_000L;
            byte[] b = new byte[4096];
            InputStream in = s.getInputStream();
            while (System.nanoTime() < end && in.read(b) >= 0) {
                // buang
            }
        } catch (IOException ignored) {
            // sudah ditutup
        }
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (IOException ignored) {
            // abaikan
        }
    }
}
