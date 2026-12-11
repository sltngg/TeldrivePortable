# Teldrive Portable (Android, Java)

Arsitektur: **Teldrive jalan di HP, PostgreSQL tetap di VPS** (remote). PostgreSQL lokal nanti = APK terpisah (lihat `docs/future-postgres-apk/`).

Status: source ditulis ulang dari nol. **Belum pernah di-build jadi APK; belum ada binary Teldrive.** Lihat `docs/STATUS.md`.

## Build lewat GitHub
1. Upload isi folder ini ke repo GitHub (termasuk `.github/`).
2. Actions -> "Build APK" -> Run workflow. APK ada di Artifacts.
3. Actions -> "Build Teldrive (Android arm64)" (eksperimen) -> hasil `libteldrive.so` ditaruh di `app/src/main/jniLibs/arm64-v8a/`, commit, build APK lagi.

## Build lokal (Windows)
`gradlew.bat assembleDebug` -> `app\build\outputs\apk\debug\app-debug.apk`

## Pemakaian
Isi PostgreSQL URL VPS, signing-key, dan data-key yang SAMA dengan Teldrive di VPS (supaya data dan sesi cocok), lalu Start.
Jangan jalankan Teldrive VPS dan HP bersamaan pada database yang sama kecuali memang disengaja.

## Struktur
`MainActivity` (dashboard, config terenkripsi Keystore), `TeldriveService` (foreground service), `TeldriveManager`, `Bins`, `ProcUtil`, `Diagnostics`, `HttpProbe`, `LogBuffer`, `ConfigStore`, `WebActivity`.
