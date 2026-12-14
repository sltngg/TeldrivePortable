Letakkan binary Android arm64 di sini, dinamai lib*.so (BUKAN .exe / tanpa ekstensi):

  libpostgres.so   libinitdb.so   libpg_ctl.so   libpg_dump.so
  libpg_restore.so libpsql.so     libteldrive.so   librclone.so
  (+ libpq.so dan dependensi lain yang dibutuhkan binary di atas)

Alasan: Android 10+ memblokir exec dari direktori data app; hanya nativeLibraryDir yang boleh.
Runtime PostgreSQL (share/, lib/ extension) dibundel sebagai app/src/main/assets/pg-runtime.zip.
Lihat docs/ANDROID_POSTGRESQL.md dan docs/NEXT_STEPS.md.
