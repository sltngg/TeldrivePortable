# Langkah berikutnya
1. Push ke GitHub, jalankan "Build APK". Kirim log jika gagal.
2. Jalankan "Build Teldrive (Android arm64)". Kirim log jika gagal (versi Go, UI embed, cgo).
3. Taruh `libteldrive.so` di jniLibs, build ulang, install di S23 Ultra, jalankan Diagnostik, kirim log.
4. Isi URL DB VPS + key, Start, cek Web UI dan login Telegram.
5. Lalu: file manager native, Range/mpv-android, backup config.
PostgreSQL lokal: APK terpisah, rencana di `docs/future-postgres-apk/`.
