# Spike R-1: GDAL + PROJ untuk Android — hasil dan keputusan

Tanggal: 2026-11-27 · Task 7 (T1 fondasi) · Kode spike: `spikes/gdal/` (throwaway, tidak di-include di `settings.gradle.kts` utama)

## Keputusan (dibaca rencana T2/T3)

| Area | Jalur yang dipilih | Syarat |
|---|---|---|
| Format vektor (SHP, GPKG, KML, GeoJSON, GPX, CSV) dan raster (GTiff, MBTiles, PNG/JPEG) | **GDAL** (OGR/GDAL via binding SWIG Java, satu `.so` per ABI) | Lihat "gerbang pertama T2" di bawah |
| Proyeksi | **PROJ via NDK** (sudah ditautkan statis di `.so` yang sama, karena GDAL memang wajib memakai PROJ) | proj4j tidak dipakai. Menambahkannya hanya akan menduplikasi fungsi. **Bersyarat**: syarat K-03 di baris berikut juga harus lulus |
| Geoid / tinggi ortometrik (K-03: EGM96/EGM2008, plus bisa memuat file geoid lokal) | **PROJ dibangun dengan libtiff (`ENABLE_TIFF=ON`)** dan grid GeoTIFF PROJ-data: EGM96 dibundel, EGM2008 diunduh sesuai permintaan (lihat "Data grid geoid") | **Belum dibuktikan dan belum diukur.** Spike ini membangun PROJ dengan `ENABLE_TIFF=OFF`, jadi build saat ini **tidak bisa** membaca grid geoid GeoTIFF dan belum memenuhi K-03 |

**Keputusan bersyarat:** GDAL + PROJ via NDK dipilih **dengan syarat** kedua butir gerbang pertama T2 di bawah lulus, termasuk build PROJ+libtiff untuk Android yang menerapkan grid geoid dengan benar. Sebelum itu lulus, K-03 belum ditutup oleh jalur mana pun.

Alasan singkat:
- Ukuran masuk anggaran. Kenaikan APK +15,2 MB (arm64-v8a) dan +15,6 MB (x86_64). Perkiraan APK aplikasi per ABI jadi sekitar 39–40 MB, di bawah anggaran 60 MB/ABI (spesifikasi bagian 10). Sisa ruang sekitar 20 MB. Dengan grid geoid EGM96 dibundel (+2,71 MB) totalnya sekitar 42–43 MB. Kode libtiff untuk PROJ belum diukur.
- Build-nya ternyata tidak rumit. Satu skrip bash + CMake, sekitar 105 detik per ABI dari nol (16 core), tanpa patch berarti (hanya satu baris, lihat "Flag dan patch").
- Semua komponen berlisensi permisif (MIT, public domain, zlib, BSD-like), jadi kompatibel GPL-3.0-or-later dan bisa dibangun dari sumber untuk F-Droid.
- Pemeriksaan fungsional lulus (shp = 3 fitur, tif 64×48, transformasi selisih ≪ 1 mm dari `gdaltransform`), **tetapi di linux-x86_64 (logika GDAL/PROJ saja), bukan di Android** (lihat bagian "Apa yang dibuktikan di mana").

**Gerbang pertama T2 (wajib sebelum membangun fitur di atas GDAL/PROJ):**
1. Jalankan `GdalInstrumentedTest` (sudah ada di `spikes/gdal/app`, sudah dikompilasi) di perangkat arm64 nyata atau emulator x86_64, misalnya runner CI dengan emulator.
2. **K-03:** bangun ulang PROJ dengan `ENABLE_TIFF=ON` untuk Android. Pakai satu libtiff eksternal yang dipakai bersama oleh PROJ dan GDAL (`GDAL_USE_TIFF_INTERNAL=OFF`), supaya tidak ada dua salinan simbol libtiff. Lalu ukur kenaikan `.so`, dan buktikan di perangkat/emulator bahwa grid geoid diterapkan dengan benar. Contoh: tinggi elipsoid 0 m di (lat -6,2, lon 106,8), dari EPSG:4979 ke EPSG:4326+5773 (EGM96), harus memberi H = **-18,0758 m**. Dengan `us_nga_egm08_25.tif` (EPSG:4326+3855) hasilnya **-17,8259 m**. Toleransi 1 mm. Nilai acuan dihitung dengan `cs2cs` di `ghcr.io/osgeo/gdal:ubuntu-small-3.11.4` memakai grid yang sama (lihat "Data grid geoid").

**Fallback, dipisah menurut mode kegagalan:**

- **(a) Ukuran melewati anggaran (spesifikasi R-1b).** GDAL tetap dipakai untuk raster (GTiff, MBTiles, PNG/JPEG), dan PROJ ikut bersamanya karena GDAL memerlukannya. Format vektor umum dialihkan ke pembaca Kotlin/Java murni (SHP, GeoJSON, GPX, KML, CSV). Ukuran dipangkas lewat konfigurasi driver dan `proj.db`.
- **(b) Kegagalan runtime di ART/bionic (butir 1 gagal dan tidak bisa diperbaiki dalam 1 hari).** Tidak ada GDAL sama sekali. Penggantinya, semuanya Kotlin/Java: pembaca vektor Kotlin (SHP, GeoJSON, GPX, KML, CSV; GPKG lewat SQLite Android), pembaca MBTiles di atas SQLite, pembaca GeoTIFF, GeoPDF jalur B (render langsung, lihat `2026-geopdf.md`), pemetaan WKT ke proj4j (dengan batasan WKT1 ESRI: nama datum/proyeksi ESRI harus dipetakan manual, dan sebagian tidak didukung), serta geoid kustom (interpolasi bilinear di atas grid, lihat "Data grid geoid"). Dampak GeoPDF: jalur A menjadi tidak tersedia dan G4 berubah (lihat `2026-geopdf.md`).

**Jika hanya butir 2 (K-03) yang gagal:** keputusan GDAL + PROJ tetap berlaku. Geoid diimplementasikan lewat pembaca grid Kotlin (interpolasi bilinear), bukan lewat PROJ. GeographicLib-Java 2.1 tidak punya kelas `Geoid` (sudah diverifikasi: 13 kelas). Biayanya sama dengan fallback (lihat "Data grid geoid").

## Apa yang dibuktikan di mana

Host build tidak punya emulator atau adb. Sesuai keputusan controller, "instrumented test di emulator x86_64" diganti dengan langkah berikut.

| Bukti | Tempat | Hasil |
|---|---|---|
| Cross-compile PROJ + GDAL + JNI untuk `arm64-v8a`, `x86_64` (dan bonus `armeabi-v7a`) | Container `123map-gdal-spike` (NDK r27c, API 26) | Lulus. Ditautkan dengan `-Wl,--no-undefined` terhadap stub API 26 (semua simbol terselesaikan saat link). NEEDED hanya `libc.so libm.so libdl.so` (tanpa `libc++_shared`). Hanya 2042 simbol `Java_*` yang diekspor. Segmen LOAD rata 16 KB (siap untuk perangkat dengan page 16 KB) |
| `.so` + `gdal.jar` + `proj.db` dikemas ke APK, ditambah APK instrumented test | Container, Gradle (AGP 8.11.1) | Lulus (`assembleRelease`, `assembleDebugAndroidTest`) |
| 3 pemeriksaan fungsional + keberadaan driver | **linux-x86_64 JVM** di container. Versi, set driver, opsi CMake GDAL/PROJ, patch, dan binding SWIG Java sama. Kelas Java uji yang sama (`SpikeChecks.java`) dipakai oleh instrumented test Android. **Toolchain dan runtime berbeda**: GCC 11 + glibc + libstdc++ dinamis, bukan NDK clang + bionic + `c++_static`, dan tanpa `--no-undefined` | **Lulus**, tetapi hanya membuktikan **logika GDAL/PROJ** (versi dan driver yang sama). Ini **tidak** membuktikan konfigurasi toolchain/runtime Android |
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

## Data grid geoid (K-03)

Grid diambil dari CDN PROJ-data (`https://cdn.proj.org/`) dan diukur di container (`curl` + `ls -l`, 2026-11-27):

| File | Model | Ukuran | gzip -9 | Format | Lisensi (README `us_nga` PROJ-data) | SHA-256 |
|---|---|---|---|---|---|---|
| `us_nga_egm96_15.tif` | EGM96, grid 15′ (1440×721) | 2 710 815 B (**2,71 MB**) | 2,71 MB (sudah DEFLATE) | GeoTIFF Float32, DEFLATE | Public Domain (NGA) | `db493027562c9b004d7220fa881f5603adada4e1c5029b933fa7de4547b0e78d` |
| `us_nga_egm08_25.tif` | EGM2008, grid 2,5′ (8640×4321) | 80 585 622 B (**80,6 MB**) | 80,6 MB (sudah DEFLATE) | GeoTIFF Float32, DEFLATE | Public Domain (NGA, dibangkitkan dengan GeographicLib) | `4191d471eefebf24091b56dbc604353cb3b8cf8cc70e448bb9ae56a272bef17a` |

Rekomendasi:
- **EGM96 dibundel** di assets. Ukurannya kecil, sehingga tinggi ortometrik tetap jalan offline sejak instal pertama.
- **EGM2008 diunduh sesuai permintaan** (dari `cdn.proj.org` atau mirror proyek), atau dimuat dari file lokal pengguna. Kemampuan memuat file lokal memang diminta K-03. Kalau dibundel, APK jadi sekitar 120 MB per ABI, jauh melewati anggaran 60 MB.
- Grid sudah terkompresi DEFLATE, jadi kompresi APK tidak membantu. Ukurannya masuk apa adanya. Grid juga harus berupa file nyata agar terbaca PROJ, jadi perlu disalin ke `filesDir` dengan cara yang sama seperti `proj.db`. Di perangkat, EGM96 menambah 2,7 MB lagi dan EGM2008 (kalau diunduh) 80,6 MB.

Dampak ke proyeksi APK (default / `.so` terkompresi), **belum termasuk** kenaikan kode libtiff yang belum diukur:

| | arm64-v8a | x86_64 |
|---|---|---|
| APK + GDAL/PROJ (dari tabel di atas) | 39,27 / 31,42 MB | 39,91 / 31,92 MB |
| + EGM96 dibundel (+2,71 MB) | **41,98 / 34,13 MB** | **42,62 / 34,63 MB** |
| Anggaran | < 60 MB | < 60 MB |

Ukuran kode libtiff untuk PROJ belum diukur. GDAL saat ini sudah membawa libtiff internal. Kalau PROJ dan GDAL berbagi satu libtiff eksternal, kenaikannya **diperkirakan** kecil (codec deflate/zlib sudah ada), tetapi itu belum dibuktikan. Pengukurannya masuk butir 2 gerbang T2.

Nilai acuan untuk gerbang T2 dihitung dengan grid yang sama di image GDAL resmi:
```
PROJ_DATA=/usr/local/share/proj:/build/geoid
echo "-6.2 106.8 0" | cs2cs -d 4 EPSG:4979 EPSG:4326+5773   ->  -6.2000 106.8000 -18.0758   (EGM96)
echo "-6.2 106.8 0" | cs2cs -d 4 EPSG:4979 EPSG:4326+3855   ->  -6.2000 106.8000 -17.8259   (EGM2008)
```

**Biaya tambahan jalur fallback R-1b.** proj4j hanya menangani transformasi horizontal. proj4j tidak punya dukungan grid vertikal dan tidak bisa menerapkan grid geoid GeoTIFF. GeographicLib-Java, yang sudah menjadi dependensi `core:geo`, hanya berisi geodesik dan tidak punya kelas `Geoid`. Jadi di bawah fallback, K-03 butuh implementasi geoid tersendiri: pembaca grid kecil di Kotlin, lalu interpolasi bilinear. Pembacanya bisa berupa pembaca GeoTIFF Float32 bertile dengan DEFLATE, atau grid yang dikonversi saat build ke format raw/PGM sederhana seperti format geoid GeographicLib. Tambahannya: validasi terhadap nilai acuan di atas dan dukungan file geoid lokal. Biaya ini harus dihitung saat membandingkan jalur GDAL/PROJ dengan R-1b.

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
| Grid geoid PROJ-data `us_nga_egm96_15.tif`, `us_nga_egm08_25.tif` (K-03, belum dikemas) | Public Domain (NGA), menurut README `us_nga` PROJ-data | Data, bukan kode. EGM96 dibundel, EGM2008 diunduh sesuai permintaan |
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
3. **K-03 (geoid) belum terpenuhi.** Grid PROJ berformat GeoTIFF (geoid EGM96/EGM2008 dan grid datum untuk K-05) **tidak** didukung karena `ENABLE_TIFF=OFF`. Untuk mendukungnya, PROJ harus dibangun dengan libtiff (`ENABLE_TIFF=ON`), sebaiknya satu libtiff eksternal yang dipakai bersama GDAL. Ukuran kodenya belum diukur dan penerapan gridnya belum dibuktikan. Ini butir 2 gerbang T2. Data grid: EGM96 2,71 MB (dibundel), EGM2008 80,6 MB (diunduh sesuai permintaan). Lihat "Data grid geoid".
4. Pemeriksaan di host hanya membuktikan logika GDAL/PROJ (versi dan driver sama). Toolchain dan runtime Android (NDK clang, bionic, `c++_static`) hanya dibuktikan sampai tahap link, belum sampai eksekusi.
5. Ukuran APK `armeabi-v7a` hanya perkiraan (`.so` sudah dibangun, tetapi belum dikemas).
6. Kinerja (GeoTIFF besar, 10.000 fitur), memori, dan thread-safety binding Java belum diuji.
7. GeoPDF di luar cakupan (R-2, terpisah). Driver PDF sengaja tidak dibangun.
8. **Dua salinan SQLite dalam satu proses.** GDAL menautkan SQLite miliknya sendiri secara statis, sementara Android punya SQLite platform. Dua salinan SQLite dalam satu proses kehilangan kunci advisory POSIX satu sama lain (sqlite.org/howtocorrupt.html bagian 2.2.1), sehingga ada risiko korupsi bila file yang sama dibuka oleh keduanya. **Syarat T2:** GPKG proyek yang aktif dibuka oleh tepat satu pustaka SQLite. Rekomendasi default: SQLite platform Android yang membuka GPKG proyek, dan OGR hanya membaca/menulis salinan atau file ekspor/impor. Alternatif: seluruh penyimpanan memakai SQLite milik GDAL.
9. Ukuran dasar Task 5 diambil dari APK debug universal. APK rilis dengan R8 akan lebih kecil, jadi angka total di atas konservatif.

## Cara mengulang

```bash
# dari root repo (Git Bash / POSIX shell, Docker Desktop berjalan)
bash spikes/gdal/run.sh all      # image, fetch, testdata, build 4 target, host-check, apk
# atau per langkah: image | fetch | testdata | build <android-arm64-v8a|android-x86_64|android-armeabi-v7a|host-x86_64> | host-check | apk
```

Hasil (biner, APK, ukuran) masuk ke `spikes/gdal/out/` dan pohon build ke volume Docker `gdal-spike-work`. Keduanya tidak di-commit.

## Gerbang T2: hasil 2026-11-28

| Butir | Hasil |
|---|---|
| **K-03 (PROJ + libtiff, geoid)** | **Lulus di linux-x86_64** dengan konfigurasi identik. Tinggi elipsoid 0 m di (lat −6,2; lon 106,8): EGM96 **H = −18,0758 m** (selisih 6,8·10⁻⁶ m), EGM2008 **H = −17,8259 m** (selisih 1,6·10⁻⁵ m). Toleransi 1 mm. |
| Satu libtiff untuk PROJ dan GDAL | Lulus. libtiff 4.7.0 dibangun statis (hanya DEFLATE, zlib sistem). PROJ `ENABLE_TIFF=ON`. GDAL `GDAL_USE_TIFF_INTERNAL=OFF`, `GDAL_USE_ZLIB_INTERNAL=OFF`. `build.ninja` tidak merujuk objek libtiff internal sama sekali. |
| Cross-compile Android | Lulus untuk `arm64-v8a` dan `x86_64`. NEEDED: `libz.so libdl.so libm.so libc.so`. Semuanya API NDK stabil; `libz.so` baru masuk karena zlib kini dari sistem. |
| Ukuran | `libgdalalljni.so` stripped: arm64 **13,26 MB** (sebelumnya 13,32), x86_64 **13,64 MB** (sebelumnya 13,71). Kenaikan APK +15,16 MB / +15,54 MB. **Perbandingan ini tidak setara:** libtiff eksternal hanya membawa DEFLATE, sedangkan build sebelumnya memakai libtiff internal GDAL dengan codec lebih banyak. Biaya libtiff untuk PROJ karena itu belum terukur. |
| **Risiko terbuka: codec TIFF** (koreksi 2026-11-29) | libtiff dibangun dengan `jpeg`, `lerc`, `lzma`, `zstd`, dan `webp` OFF. GeoTIFF citra sering memakai kompresi JPEG, dan build ini **diperkirakan tidak bisa membacanya** (belum diuji). Sebelum GDAL masuk produksi: nyalakan minimal JPEG, uji dengan GeoTIFF JPEG, lalu ukur ulang. |
| Asal hash tarball | SHA-256 libtiff di `versions.env` dihitung dari berkas yang diunduh. Hash itu mengunci versi, tetapi belum dicocokkan dengan sumber kedua. |
| APK uji instrumented | Dibangun ulang dan membawa `us_nga_egm96_15.tif`. `SpikeChecks` kini juga menjalankan uji geoid. |
| **Butir 1: `GdalInstrumentedTest` di perangkat** | **Belum dijalankan**, karena HP pemilik tidak tersambung saat build. Perintah ada di bawah. |

**Status keputusan:** GDAL + PROJ via NDK tetap dipilih. Logika K-03 tertutup, dan grid geoid dipakai lewat PROJ, bukan pembaca grid Kotlin. Yang tersisa sebelum GDAL masuk modul produksi: bukti di ART/bionic (butir 1) dan codec JPEG untuk libtiff.

Menjalankan butir 1 saat HP tersambung (dari root repo):

```
bash spikes/gdal/run.sh apk          # menyiapkan jniLibs/assets + APK androidTest
docker compose run --rm build ./gradlew --no-daemon -p spikes/gdal/app assembleDebug -PwithGdal=true
adb install -r spikes/gdal/app/build/outputs/apk/debug/gdal-spike-arm64-v8a-debug.apk
adb install -r spikes/gdal/out/apk/androidTest/gdal-spike-debug-androidTest.apk
adb shell am instrument -w app.map123.spike.gdal.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s GdalSpike
```
