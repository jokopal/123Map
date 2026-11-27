# Spike R-1: GDAL + PROJ untuk Android — hasil dan keputusan

Tanggal: 2026-11-27 · Task 7 (T1 fondasi) · Kode spike: `spikes/gdal/` (throwaway, tidak di-include di `settings.gradle.kts` utama)

## Keputusan (dibaca rencana T2/T3)

| Area | Jalur yang dipilih | Syarat |
|---|---|---|
| Format vektor (SHP, GPKG, KML, GeoJSON, GPX, CSV) dan raster (GTiff, MBTiles, PNG/JPEG) | **GDAL** (OGR/GDAL via binding SWIG Java, satu `.so` per ABI) | Lihat "gerbang pertama T2" di bawah |
| Proyeksi | **PROJ via NDK** (sudah ditautkan statis di `.so` yang sama, karena GDAL memang wajib memakai PROJ) | proj4j tidak dipakai. Menambahkannya hanya akan menduplikasi fungsi |

Alasan singkat:
- Ukuran masuk anggaran. Kenaikan APK +15,2 MB (arm64-v8a) dan +15,6 MB (x86_64). Perkiraan APK aplikasi per ABI jadi sekitar 39–40 MB, di bawah anggaran 60 MB/ABI (spesifikasi bagian 10). Sisa ruang sekitar 20 MB.
- Build-nya ternyata tidak rumit. Satu skrip bash + CMake, sekitar 105 detik per ABI dari nol (16 core), tanpa patch berarti (hanya satu baris, lihat "Flag dan patch").
- Semua komponen berlisensi permisif (MIT, public domain, zlib, BSD-like), jadi kompatibel GPL-3.0-or-later dan bisa dibangun dari sumber untuk F-Droid.
- Pemeriksaan fungsional lulus (shp = 3 fitur, tif 64×48, transformasi selisih ≪ 1 mm dari `gdaltransform`), **tetapi di linux-x86_64, bukan di Android** (lihat bagian "Apa yang dibuktikan di mana").

**Gerbang pertama T2 (wajib sebelum membangun fitur di atas GDAL):** jalankan `GdalInstrumentedTest` (sudah ada di `spikes/gdal/app`, sudah dikompilasi) di perangkat arm64 nyata atau emulator x86_64 (misalnya runner CI dengan emulator). Kalau gagal dan tidak bisa diperbaiki dalam 1 hari, pindah ke jalur R-1b: format vektor umum memakai Kotlin/Java murni + proj4j, dan GDAL hanya untuk raster.

## Apa yang dibuktikan di mana

Host build tidak punya emulator atau adb. Sesuai keputusan controller, "instrumented test di emulator x86_64" diganti dengan langkah berikut.

| Bukti | Tempat | Hasil |
|---|---|---|
| Cross-compile PROJ + GDAL + JNI untuk `arm64-v8a`, `x86_64` (dan bonus `armeabi-v7a`) | Container `123map-gdal-spike` (NDK r27c, API 26) | Lulus. Ditautkan dengan `-Wl,--no-undefined` terhadap stub API 26 (semua simbol terselesaikan saat link). NEEDED hanya `libc.so libm.so libdl.so` (tanpa `libc++_shared`). Hanya 2042 simbol `Java_*` yang diekspor. Segmen LOAD rata 16 KB (siap untuk perangkat dengan page 16 KB) |
| `.so` + `gdal.jar` + `proj.db` dikemas ke APK, ditambah APK instrumented test | Container, Gradle (AGP 8.11.1) | Lulus (`assembleRelease`, `assembleDebugAndroidTest`) |
| 3 pemeriksaan fungsional + keberadaan driver | **linux-x86_64 JVM** di container. Konfigurasi GDAL/PROJ sama persis (versi, driver, flag, patch, binding SWIG Java). Kelas Java uji yang sama (`SpikeChecks.java`) dipakai oleh instrumented test Android | **Lulus**, lihat keluaran di bawah |
| Pemeriksaan yang sama dijalankan di runtime Android (bionic) | — | **Belum dibuktikan** |

Keluaran `spikes/gdal/run.sh host-check`:

```
GDAL 3.11.4, PROJ 9.6.1
GDAL raster drivers: 18, OGR drivers: 13
required drivers present: GTiff, GPKG, ESRI Shapefile, KML, GeoJSON, GPX, CSV, MBTiles, SQLite, MVT, PNG, JPEG
test.shp feature count = 3
test.tif size = 64x48
EPSG:4326->32750 (lat -6.2, lon 106.8) = E -634315.920236 N 9303694.464737; |dE| 1.16e-10 m |dN| 3.73e-09 m
ALL CHECKS PASSED
```

Nilai acuan dihitung di `ghcr.io/osgeo/gdal:ubuntu-small-3.11.4`: `echo "106.8 -6.2" | gdaltransform -s_srs EPSG:4326 -t_srs EPSG:32750 -output_xy` → `-634315.920236183 9303694.46473685`. Urutan masukan `gdaltransform` untuk EPSG:4326 adalah lon, lat. Catatan: 106,8° BT berada di zona UTM 48S (EPSG:32748), bukan 50S. Uji tetap sah sebagai pembanding numerik sesuai brief, karena easting negatif memang hasil yang benar di luar zona.

Data uji (`test.shp` berisi 3 poligon, `test.tif` 64×48 Byte EPSG:32748) dibuat oleh `spikes/gdal/scripts/make-testdata.sh` di image GDAL resmi. Data uji tidak di-commit.

## Ukuran (setelah strip, byte → MB desimal)

| | arm64-v8a | x86_64 | armeabi-v7a (bonus) |
|---|---|---|---|
| `libgdalalljni.so` stripped | 13 323 992 (13,32 MB) | 13 709 128 (13,71 MB) | 9 237 376 (9,24 MB) |
| `libgdalalljni.so` gzip -9 (perkiraan ukuran unduhan) | 5,46 MB | 5,70 MB | 4,93 MB |
| `proj.db` (sama untuk semua ABI) | 9 293 824 (9,29 MB), di APK terkompresi 1,78 MB | sama | sama |
| `gdal.jar` → dex | 0,33 MB (di APK 0,10 MB) | sama | sama |
| **Kenaikan APK, default** (`.so` disimpan tanpa kompresi dan page-aligned, `extractNativeLibs=false`) | **+15 222 433 (15,2 MB)** | **+15 607 566 (15,6 MB)** | ≈ +11,1 MB (perkiraan, tidak dikemas) |
| Kenaikan APK, `useLegacyPackaging=true` (`.so` terkompresi) | +7 367 925 (7,4 MB) | +7 615 690 (7,6 MB) | ≈ +6,8 MB (perkiraan) |

Kenaikan diukur sebagai APK split per ABI dari aplikasi spike dengan GDAL dikurangi APK dasar tanpa GDAL. Keduanya rilis unsigned tanpa R8.

Dibanding APK Task 5. APK Task 5 yang ada adalah `app-debug.apk` universal (4 ABI) berukuran 60 323 754 byte. Ukuran per ABI dihitung dari total dikurangi `lib/` milik tiga ABI lainnya:

| | arm64-v8a | x86_64 |
|---|---|---|
| APK Task 5 per ABI (perkiraan, debug) | 24,05 MB | 24,30 MB |
| + GDAL/PROJ (default) | **39,27 MB** | **39,91 MB** |
| + GDAL/PROJ (`.so` terkompresi) | 31,42 MB | 31,92 MB |
| Anggaran (spek bagian 10) | < 60 MB | < 60 MB |

Catatan ukuran di perangkat:
- `proj.db` harus disalin dari assets ke `filesDir` saat start pertama, karena SQLite butuh file nyata. Ini menambah 9,3 MB penyimpanan. Bisa dikurangi dengan memangkas otoritas yang tidak dipakai (ESRI/IGNF/dll.). Belum dicoba.
- Dengan `useLegacyPackaging=true`, `.so` diekstrak saat instal (+13 MB penyimpanan). Rekomendasi: pakai default (tanpa kompresi, di-mmap dari APK). F-Droid menyajikan APK langsung, jadi ukuran unduhan ≈ ukuran APK.
- `unstripped` sekitar 150 MB karena NDK menambahkan `-g`. Hanya versi stripped yang masuk APK.

## Waktu build

- Image `123map-gdal-spike` (turunan `123map-android-build` + NDK + alat host): sekitar 8 menit (unduhan NDK). Satu kali saja.
- Build bersih satu ABI (SQLite → expat → PROJ → GDAL + SWIG/JNI), 16 core: **105–106 detik** (GDAL 69–70 detik). linux-x86_64: sekitar 100 detik.
- Pengemasan 3 varian APK + APK test: sekitar 1 menit.
- Total waktu spike (dari nol sampai keputusan): sekitar 1 jam, jauh di bawah timebox.

## Versi, sumber, dan SHA-256

| Komponen | Versi | SHA-256 tarball |
|---|---|---|
| GDAL | 3.11.4 | `0fa36ee34d4451db586d2bf78ea0dbfa3b0dfae0516587f8130d21add0ac9dad` |
| PROJ | 9.6.1 (EPSG v12.012) | `493a8f801bfdaadf9dc50e5bc58e4fcc9186f1557accab3acccbd7e7ae423132` |
| SQLite amalgamation | 3.50.4 (3500400) | `1d3049dd0f830a025a53105fc79fd2ab9431aea99e137809d064d8ee8356b032` |
| Expat | 2.7.1 | `354552544b8f99012e5062f7d570ec77f14b412a3ff5c7d8d0dae62c0d217c30` |

URL dan hash ada di `spikes/gdal/versions.env` dan diverifikasi oleh `scripts/fetch.sh`. Alat yang dipakai: NDK r27c (27.2.12479018, clang 18.0.3), CMake 3.22.1, Ninja 1.10.1, SWIG 4.0.2, Ant 1.10.12, sqlite3 CLI 3.37.2 (hanya untuk membangkitkan `proj.db`), GCC 11.4 (build host), JDK 17 (Temurin). Image acuan: `ghcr.io/osgeo/gdal:ubuntu-small-3.11.4` (PROJ 9.6.1).

## Flag dan patch

Umum (semua komponen, semua target): `-G Ninja -DCMAKE_BUILD_TYPE=MinSizeRel -DCMAKE_POSITION_INDEPENDENT_CODE=ON`, `C/CXX_FLAGS=-ffunction-sections -fdata-sections`.
Android: `-DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake -DANDROID_ABI=<abi> -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`. Untuk JNI: `JAVA_INCLUDE_PATH(2)` diarahkan ke `jni.h` milik sysroot NDK, `JAVA_JVM_LIBRARY=NotNeeded`.

- **SQLite**: CMakeLists kecil (`spikes/gdal/cmake/sqlite`), statis, `SQLITE_THREADSAFE=1 SQLITE_ENABLE_RTREE=1 SQLITE_ENABLE_COLUMN_METADATA=1 SQLITE_DEFAULT_FOREIGN_KEYS=1 SQLITE_DQS=0`.
- **Expat**: `-DEXPAT_SHARED_LIBS=OFF`, tools/examples/tests/docs dimatikan.
- **PROJ**: `-DBUILD_SHARED_LIBS=OFF -DENABLE_CURL=OFF -DENABLE_TIFF=OFF -DBUILD_APPS=OFF -DBUILD_TESTING=OFF -DEMBED_RESOURCE_FILES=OFF -DEXE_SQLITE3=/usr/bin/sqlite3`.
- **GDAL**: `-DBUILD_SHARED_LIBS=OFF -DGDAL_OBJECT_LIBRARIES_POSITION_INDEPENDENT_CODE=ON -DPROJ_DIR=<prefix>/lib/cmake/proj -DGDAL_USE_EXTERNAL_LIBS=OFF -DGDAL_USE_INTERNAL_LIBS=ON -DGDAL_USE_SQLITE3=ON -DGDAL_USE_EXPAT=ON -DGDAL_USE_LERC_INTERNAL=OFF -DGDAL_USE_QHULL_INTERNAL=OFF -DGDAL_USE_OPENCAD_INTERNAL=OFF -DGDAL_BUILD_OPTIONAL_DRIVERS=OFF -DOGR_BUILD_OPTIONAL_DRIVERS=OFF`, lalu driver yang dinyalakan: `GDAL_ENABLE_DRIVER_{GTIFF,VRT,PNG,JPEG,MBTILES}=ON`, `OGR_ENABLE_DRIVER_{SHAPE,GEOJSON,KML,GPX,CSV,SQLITE,GPKG,MVT}=ON`. MEM selalu ada. **PDF tidak ada.** Pustaka internal GDAL yang dipakai: zlib, libtiff, libgeotiff, libjpeg, libpng, json-c. Bindings: `-DBUILD_JAVA_BINDINGS=ON -DGDAL_JAVA_GENERATE_JAVADOC=OFF -DENABLE_GNM=OFF`, Python/C# off, `BUILD_APPS=OFF`.
  Link: `CMAKE_SHARED_LINKER_FLAGS="-Wl,--gc-sections -Wl,--exclude-libs,ALL"`. Simbol arsip statis disembunyikan, sehingga gc-sections bisa membuang kode yang tidak dijangkau wrapper SWIG. `CMAKE_{C,CXX}_STANDARD_LIBRARIES="<prefix>/lib/libsqlite3.a -lm"` mencegah masalah urutan link arsip statis.
- **Patch (satu baris, idempoten, di `scripts/build.sh`)**: `gdal.cmake` hanya menambahkan `swig/` bila `BUILD_SHARED_LIBS=ON`. Guard itu diganti `if (TRUE)` supaya binding Java bisa ditautkan ke libgdal statis. Hasilnya satu `.so` per ABI, satu salinan libc++ statis, dan dead-code stripping. Alternatif tanpa patch (libgdal.so + libgdalalljni.so + libc++_shared.so) tidak diukur. Kemungkinan lebih besar karena seluruh API C GDAL ikut diekspor.
- `KML` memakai driver OGR KML berbasis expat (baca/tulis). LIBKML tidak dibangun (butuh libkml + boost + minizip, tidak "mudah").

## Lisensi (semua harus kompatibel GPL-3.0-or-later dan bisa dibangun dari sumber)

| Komponen | Lisensi | Catatan |
|---|---|---|
| GDAL 3.11.4 | MIT/X11 | Bagian yang ikut ditautkan: libtiff (lisensi libtiff, gaya BSD), libgeotiff (MIT/public domain), libjpeg (IJG), libpng (lisensi libpng), zlib (zlib), json-c (MIT), shapelib (MIT/LGPL ganda, dipakai sebagai MIT), cpl_minizip (zlib). Driver yang punya lisensi khusus di `LICENSE.TXT` (PDF/PDFium, MRF, qhull, FlatGeobuf, HDF, GRIB, PCRaster) **tidak** ikut dibangun |
| Kode wrapper hasil SWIG | Ikut lisensi GDAL | Lisensi SWIG (GPL) tidak berlaku untuk keluarannya |
| PROJ 9.6.1 | MIT | nlohmann/json yang di-bundle: MIT |
| `proj.db` (data EPSG) | Syarat penggunaan EPSG Dataset (boleh didistribusikan ulang dengan atribusi) | Didistribusikan Debian di main bersama PROJ. Atribusi EPSG perlu dicatat di `NOTICE` saat T2 |
| SQLite 3.50.4 | Public domain | |
| Expat 2.7.1 | MIT | |
| libc++ NDK (statis) | Apache-2.0 dengan LLVM exception | |
| Alat build (CMake, SWIG, Ant, NDK) | BSD/GPL/Apache | Hanya dipakai saat build. Tidak ada biner proprietary di APK |

Semua bisa dibangun dari sumber. Tidak ada Google Play Services dan tidak ada SDK proprietary.

## Catatan untuk F-Droid

- Server build F-Droid tidak menjalankan Docker. `scripts/build.sh` hanya butuh bash + CMake + Ninja + SWIG + Ant + sqlite3 + NDK r27c, jadi bisa dipanggil dari resep F-Droid (`ndk: r27c`, paket apt tambahan).
- F-Droid lebih menyukai sumber berbentuk git (srclibs/submodule) daripada tarball. Untuk T2: GDAL `v3.11.4`, PROJ `9.6.1`, libexpat `R_2_7_1` sebagai submodule. SQLite tetap amalgamation dengan hash terkunci, atau memakai mirror git resmi.
- Build reproducible (byte-identik) belum diperiksa.

## Belum dibuktikan / sisa risiko

1. **Eksekusi di Android.** Belum ada satu pun panggilan GDAL yang dijalankan di bionic. Yang sudah terbukti: link `--no-undefined` lulus, dependensi minimal, dan logika yang sama lulus di linux-x86_64. Ini gerbang pertama T2.
2. Akses `proj.db` dari `filesDir` dan `osr.SetPROJSearchPath` di Android (kodenya sudah ada di test, belum dijalankan).
3. Grid PROJ berformat GeoTIFF (geoid EGM96/EGM2008 dan grid datum) **tidak** didukung karena `ENABLE_TIFF=OFF`. Untuk geoid perlu libtiff eksternal (dipakai bersama oleh PROJ dan GDAL). Perkiraan tambahan kecil (< 1 MB), belum diukur.
4. Ukuran APK `armeabi-v7a` hanya perkiraan (`.so` sudah dibangun, tetapi belum dikemas).
5. Kinerja (GeoTIFF besar, 10.000 fitur), memori, dan thread-safety binding Java belum diuji.
6. GeoPDF di luar cakupan (R-2, terpisah). Driver PDF sengaja tidak dibangun.
7. Ukuran dasar Task 5 diambil dari APK debug universal. APK rilis dengan R8 akan lebih kecil, jadi angka total di atas konservatif.

## Cara mengulang

```bash
# dari root repo (Git Bash / POSIX shell, Docker Desktop berjalan)
bash spikes/gdal/run.sh all      # image, fetch, testdata, build 4 target, host-check, apk
# atau per langkah: image | fetch | testdata | build <android-arm64-v8a|android-x86_64|android-armeabi-v7a|host-x86_64> | host-check | apk
```

Hasil (biner, APK, ukuran) masuk ke `spikes/gdal/out/` dan pohon build ke volume Docker `gdal-spike-work`. Keduanya tidak di-commit.
