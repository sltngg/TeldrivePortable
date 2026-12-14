# Teldrive Portable (Android, Java)

Arsitektur: **Teldrive jalan di HP, PostgreSQL tetap di VPS** (remote). PostgreSQL lokal nanti = APK terpisah (lihat `docs/future-postgres-apk/`).

Status: sudah di-build jadi APK dan jalan di perangkat pengguna. Fitur rclone (di bawah) sudah ter-build jadi APK 0.3.0 (librclone.so cross-compile pure-Go Android arm64) tapi belum teruji di perangkat. Lihat `docs/STATUS.md`.

## Build lewat GitHub
1. Upload isi folder ini ke repo GitHub (termasuk `.github/`).
2. Actions -> "Build APK" -> Run workflow. APK ada di Artifacts.
3. Actions -> "Build Teldrive (Android arm64)" (eksperimen) -> hasil `libteldrive.so` ditaruh di `app/src/main/jniLibs/arm64-v8a/`, commit, build APK lagi.
4. Actions -> "Build Rclone (Android arm64)" -> hasil `librclone.so` ditaruh di folder yang sama, commit, build APK lagi. Tanpa file ini toggle rclone akan error jelas di dashboard, Teldrive tetap jalan.

## Build lokal (Windows)
`gradlew.bat assembleDebug` -> `app\build\outputs\apk\debug\app-debug.apk`

## Mode read-only (default aktif)
Proxy lokal (`ReadOnlyProxy`) di port publik (mis. 8080) hanya meneruskan GET/HEAD/OPTIONS ke Teldrive yang
mendengarkan di port lain (mis. 18080). Upload/rename/hapus diblokir (403). Teldrive dijalankan dengan
`--jobs-run-workers=false` supaya job latar tidak berebut dengan Teldrive di VPS. Jalur `/api/v1/auth*` dan
`/api/v1/events*` dikecualikan agar login/refresh tetap jalan (path ini tebakan; permintaan lain yang diblokir
dicatat di log sebagai "diblokir (read-only): METHOD path"). Login dan refresh sesi tetap menulis ke database.
Ganti mode di Switch pada dashboard, berlaku setelah Hentikan lalu Mulai.

## Service rclone (opsional, default mati)
Toggle "Service rclone" di dashboard menjalankan rclone (fork `tgdrive/rclone`, backend `teldrive`) sebagai
SATU proses `serve http` di loopback `127.0.0.1:8081` untuk memutar video di app lain (mpv/nPlayer, GET+range/seek).
Explorer di app memakai RC API rclone yang menempel di proses yang sama (`127.0.0.1:5572`, basic auth acak
tersimpan terenkripsi) — jadi tetap satu proses, hemat RAM/baterai, tanpa WebDAV.
Backend rclone berbicara ke API Teldrive lokal, jadi butuh API key: buat di Teldrive **Settings -> API keys**,
lalu isi di Konfigurasi app (tersimpan terenkripsi Keystore). Rclone start setelah Teldrive sehat dan berhenti
sebelum Teldrive; kalau rclone gagal, Teldrive tetap jalan dan errornya tampil di dashboard/log.
Explorer (gaya Drive Explorer/Root Explorer, tema Neon/Sunset/Matrix/Terang): multi-tab (+kunci tab yang
terbuka lagi di folder yang sama), split panel dua folder (pindah/salin antar panel), cari di seluruh remote,
urutkan, multi-select (tahan lama), pindah/salin clipboard, rename + rename batch (samping nomor episode,
cari & ganti regex, awalan/akhiran — dengan preview dan Urungkan), hapus, folder baru, upload, unduh ke HP,
bagikan URL, info. Operasi ubah file diblokir selama mode read-only app aktif — matikan dulu di dashboard
kalau mau mengubah file.
Hapus semua cache: tombol di dashboard (dengan ukuran cache) dan di drawer Explorer; konfigurasi/API key aman.
Catatan: server HTTP loopback tanpa auth bisa diakses app lain di HP yang sama (hanya baca/putar);
RC Explorer dilindungi auth acak karena bisa mengubah/menghapus file.
Hemat baterai: wakelock hanya dipegang selama transisi start/stop (bukan selama service jalan), health-check
60 detik sekali, buffer rclone kecil (8M), heap Go dibatasi (GOMEMLIMIT). Konsekuensinya saat idle + layar mati
CPU boleh tidur dan server ikut jeda sampai HP bangun; saat streaming player (mpv/nPlayer) memegang wakelock-nya sendiri.

## Pemakaian
Isi PostgreSQL URL VPS, signing-key, dan data-key yang SAMA dengan Teldrive di VPS (supaya data dan sesi cocok), lalu Start.
Jangan jalankan Teldrive VPS dan HP bersamaan pada database yang sama kecuali memang disengaja.

## Struktur
`MainActivity` (dashboard, config terenkripsi Keystore), `TeldriveService` (foreground service), `TeldriveManager`, `RcloneManager`, `ExplorerActivity`, `Bins`, `ProcUtil`, `Diagnostics`, `HttpProbe`, `LogBuffer`, `ConfigStore`, `WebActivity`.

## Stream Mode
Tombol "🎬 Stream Mode" di dashboard (atau drawer Explorer): Drive Player terintegrasi dengan tampilan PWA
(koleksi per folder seperti Anime/Film, grid poster, chip Koleksi/Favorit/Nonton/Tamat, badge 0/12).
File/episode dari rclone langsung (putar internal atau mpv/nPlayer dari HTTP 8081, tanpa akun Google),
sedangkan data judul/tontonan/favorit diambil & disinkronkan dari Worker Drive Player (isi alamat Worker +
kunci akses STREAM_KEY di ⚙️; folder rclone dicocokkan ke database lewat nama folder). Info judul bisa dicari
ke TMDB lewat Worker /meta-search atau diisi sendiri. Export/import database JSON (format drive-player-db)
tetap ada di 🗄️/⚙️.
