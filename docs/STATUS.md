# STATUS (jujur)

## Terbukti
- Seluruh Java lolos tahap parse `javac`. Itu saja.
- Pengguna melaporkan (2026-12-15) APK sudah berhasil di-build dan jalan di perangkatnya. Detail cakupan ujinya belum dicatat di sini.

## Terbukti di perangkat (log pengguna, 2026-12-13)
Teldrive 241c380 jalan di S23 Ultra (Android 17), flag `serve --config --http-address` valid, /health/ready 200,
koneksi ke PostgreSQL VPS dan API /me, /files, /storage/stats 200.

## Terbukti di sandbox (bukan di perangkat)
`ReadOnlyProxy` diuji di JVM terhadap backend tiruan: GET/HEAD/Range lewat, DELETE/POST/PUT diblokir, path traversal
(`..`, `%2e`) ditolak, keep-alive, unggah 5 MB ke jalur auth utuh, download 50 MB.

## TIDAK terbukti
- Build Gradle/APK, compile Teldrive 2.0.17 untuk Android arm64, koneksi ke PostgreSQL VPS, flag CLI Teldrive
  (`serve --config {CONFIG} --http-address {LISTEN}` = tebakan; tombol Diagnostik menjalankan `teldrive serve --help`),
  path health `/health/ready`, status Telegram (UI: "belum diperiksa").

## Hambatan
1. **Go di Android**: resolver DNS murni-Go tidak menemukan `/etc/resolv.conf`; build GOOS=android (cgo+NDK) atau patch resolver. Penting karena DB VPS dan Telegram dipakai lewat nama host.
2. **PostgreSQL VPS harus bisa dijangkau dari HP dengan aman**: jangan buka 5432 tanpa proteksi. Pakai `sslmode=require` + `pg_hba.conf` hostssl + firewall, atau VPN/Tailscale/SSH tunnel. Windows VPS: `listen_addresses` dan rule firewall.
3. **Latensi**: setiap operasi metadata lewat internet; streaming/seek tetap bergantung Telegram, DB hanya metadata.
4. **Proses dibunuh Android**: foreground service, pengecualian baterai, uji di S23 Ultra.
5. **Lisensi Teldrive**: cek LICENSE/NOTICE sebelum membagikan APK berisi binary.
6. **Sesi Telegram v2**: pastikan lokasi penyimpanannya (DB vs file) agar login tidak hilang.
8. **Read-only**: daftar jalur yang boleh ditulis (`/api/v1/auth`, `/api/v1/events`) belum diverifikasi terhadap API Teldrive asli;
   cek log "diblokir (read-only)". `--jobs-run-workers=false` belum dites efeknya pada UI. Port Teldrive internal (port publik + 10000)
   masih bisa diakses aplikasi lain di HP lewat loopback tanpa filter (tetap butuh login).
9. Tampilan baru (Ui.java, tema, edge-to-edge) belum pernah di-build/dilihat di perangkat.
10. **Rclone** (toggle service, `RcloneManager`, `ExplorerActivity`, workflow build-rclone-android): `librclone.so` sudah ter-cross-compile lokal dari tgdrive/rclone v1.76.1 (pure-Go, CGO_ENABLED=0, Android arm64) dan APK 0.6.3 sudah terpaket (binary terkompresi di APK + rclone ramping hanya backend teldrive/local, ~33 MB dari 84 MB) + ter-sign debug. Belum dilihat di perangkat. Yang harus dibuktikan: binary bisa dieksekusi di Android, backend `teldrive` menerima `api_host` loopback + API key dari Settings -> API keys, Explorer gaya Drive Explorer (multi-tab/kunci/split/cari/rename batch/upload/unduh/tema, operasi RC diblokir saat read-only) benar, hapus semua cache jalan, ikon neon tampil, Stream Mode ala Drive Player (tampilan PWA, data judul/tontonan/favorit sinkron dari Worker, episode dari rclone, export/import database) jalan, konten tidak nabrak status bar, dan streaming/seek video jalan di mpv/nPlayer lewat HTTP 8081, dan idle drain baterai setelah optimasi (wakelock transisi saja, satu proses rclone, buffer 8M) memang turun.
