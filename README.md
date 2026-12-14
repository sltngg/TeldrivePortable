# Teldrive Portable (Android, Java)

Arsitektur: **Teldrive jalan di HP, PostgreSQL tetap di VPS** (remote). PostgreSQL lokal nanti = APK terpisah (lihat `docs/future-postgres-apk/`).

Status: source ditulis ulang dari nol. **Belum pernah di-build jadi APK; belum ada binary Teldrive.** Lihat `docs/STATUS.md`.

## Build lewat GitHub
1. Upload isi folder ini ke repo GitHub (termasuk `.github/`).
2. Actions -> "Build APK" -> Run workflow. APK ada di Artifacts.
3. Actions -> "Build Teldrive (Android arm64)" (eksperimen) -> hasil `libteldrive.so` ditaruh di `app/src/main/jniLibs/arm64-v8a/`, commit, build APK lagi.

## Build lokal (Windows)
`gradlew.bat assembleDebug` -> `app\build\outputs\apk\debug\app-debug.apk`

## Mode read-only (default aktif)
Proxy lokal (`ReadOnlyProxy`) di port publik (mis. 8080) hanya meneruskan GET/HEAD/OPTIONS ke Teldrive yang
mendengarkan di port lain (mis. 18080). Upload/rename/hapus diblokir (403). Teldrive dijalankan dengan
`--jobs-run-workers=false` supaya job latar tidak berebut dengan Teldrive di VPS. Jalur `/api/v1/auth*` dan
`/api/v1/events*` dikecualikan agar login/refresh tetap jalan (path ini tebakan; permintaan lain yang diblokir
dicatat di log sebagai "diblokir (read-only): METHOD path"). Login dan refresh sesi tetap menulis ke database.
Ganti mode di Switch pada dashboard, berlaku setelah Hentikan lalu Mulai.

## Pemakaian
Isi PostgreSQL URL VPS, signing-key, dan data-key yang SAMA dengan Teldrive di VPS (supaya data dan sesi cocok), lalu Start.
Jangan jalankan Teldrive VPS dan HP bersamaan pada database yang sama kecuali memang disengaja.

## Struktur
`MainActivity` (dashboard, config terenkripsi Keystore), `TeldriveService` (foreground service), `TeldriveManager`, `Bins`, `ProcUtil`, `Diagnostics`, `HttpProbe`, `LogBuffer`, `ConfigStore`, `WebActivity`.
