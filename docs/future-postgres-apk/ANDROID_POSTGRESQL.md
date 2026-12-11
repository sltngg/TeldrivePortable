> DITUNDA: dipindah ke APK terpisah. Tidak dipakai app ini.

# PostgreSQL lokal di Android arm64 (rencana Tahap 2)

Semua langkah di bawah BELUM dijalankan/diuji.

## Pendekatan
Cross-compile PostgreSQL dengan Android NDK (r26+, target `aarch64-linux-android26`), lalu bundel:

- `libpostgres.so`, `libinitdb.so`, `libpg_ctl.so`, `libpg_dump.so`, `libpg_restore.so`, `libpsql.so`, `libpq.so` -> `jniLibs/arm64-v8a/`
- `share/` + `lib/` (extension `pg_trgm.so`, `pgcrypto.so`, `plpgsql.so`, file `.control`/`.sql`) -> `assets/pg-runtime.zip` (root zip berisi `share/` dan `lib/`)

Konfigurasi build (di Linux/WSL, bukan Windows native):

```
./configure --host=aarch64-linux-android --prefix=/data/data/id.teldrive.portable/files/pg \
  --without-readline --without-zlib --without-icu --disable-nls
make -j && make install DESTDIR=$PWD/stage
make -C contrib/pg_trgm install DESTDIR=$PWD/stage && make -C contrib/pgcrypto install DESTDIR=$PWD/stage
```
(pgcrypto butuh OpenSSL atau build internal; `--with-ssl` memerlukan OpenSSL arm64 sendiri.)

## Yang diperkirakan gagal dan perlu patch
- `shmget`/SysV shared memory untuk interlock datadir -> patch `sysv_shmem.c` (lihat patch paket Termux).
- Fungsi libc yang tidak ada di Bionic (mis. `getpwuid` perilaku, `posix_fallocate` varian) -> perbaiki saat compile.
- `initdb` mencari `postgres` di direktori yang sama: `Bins.link()` membuat symlink `filesDir/bin/{postgres,initdb,pg_ctl,...}`.

## Bukti yang harus ada sebelum lanjut ke Tahap 3
1. `postgres --version` jalan lewat tombol Diagnostik.
2. `initdb` sukses, `pg_ctl start` sukses, port 5433 terbuka.
3. `CREATE EXTENSION pg_trgm, pgcrypto` sukses.
4. Tutup aplikasi, buka lagi, data masih ada.
