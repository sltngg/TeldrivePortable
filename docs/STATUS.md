# STATUS (jujur)

## Terbukti
- Seluruh Java lolos tahap parse `javac`. Itu saja.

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
