# Langkah berikutnya
Sudah terbukti: APK ter-build dan jalan di perangkat pengguna (2026-12-15).

Rclone (explorer + streaming ke mpv/nPlayer):
1. Jalankan workflow "Build Rclone (Android arm64)" (default tgdrive/rclone v1.76.1). Kirim log jika gagal (versi Go, cgo/NDK).
2. Taruh `librclone.so` hasil artifact di `app/src/main/jniLibs/arm64-v8a/`, commit, build APK lagi, install.
3. Di Teldrive buat API key (Settings -> API keys), isi di Konfigurasi app, aktifkan toggle "Service rclone", Hentikan lalu Mulai.
4. Cek status Rclone = Berjalan, buka Explorer, putar video ke mpv/nPlayer (URL HTTP 8081); tes rename/copy/cut/hapus dengan mode read-only MATI. Kirim log jika gagal.

Lalu: backup config.
PostgreSQL lokal: APK terpisah, rencana di `docs/future-postgres-apk/`.
