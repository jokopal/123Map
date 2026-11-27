# Spike R-2: GeoPDF (georeferensi dan render) — hasil dan keputusan

Tanggal: 2026-11-27 · Task 8 (T1 fondasi) · Kode spike: `spikes/geopdf/` (throwaway, tidak di-include di `settings.gradle.kts` utama)

## Keputusan (dibaca rencana T3: impor I-04 dan overlay M-04)

| Area | Jalur yang dipilih | Status |
|---|---|---|
| Membaca georeferensi (ISO 32000 `/VP`→`/Measure`, OGC BP `/LGIDict`) | **Parser PDF minimal milik sendiri, Kotlin murni** (`PdfFile.kt` + `GeoPdf.kt`, ±780 baris, tanpa dependensi, hanya `java.nio` + `java.util.zip`) | **Terbukti di JVM**: semua 11 file sintetis (12 frame georef, `both.pdf` punya dua) + 1 GeoPDF USGS nyata lulus ≤ 1 px dibanding `gdalinfo`. Sudah dikompilasi untuk Android (minSdk 26, lint tanpa `NewApi`), **belum dijalankan di ART** |
| Render halaman | **`android.graphics.pdf.PdfRenderer`** (PDFium bawaan platform), render **per tile 512×512** dari piramida zoom, satu thread render | **Belum diukur di perangkat.** Batas memori dihitung analitis (di bawah) dan dicek dengan proxy PDFium desktop. Pengukuran di perangkat adalah **gerbang T3 G1** |
| Integrasi ke peta | **Disarankan jalur A** (hanya bila GDAL lolos gerbang T2; bila GDAL gagal di ART/bionic, jalur A **tidak tersedia** dan **jalur B menjadi jalur utama**; bila hanya ukuran yang melewati anggaran, GDAL tetap ada untuk raster sehingga jalur A tetap bisa dipakai): saat impor, render tile → GDAL (MEM → warp → MBTiles, semua driver ada di build R-1) → overlay memakai jalur MBTiles yang sama dengan M-03/M-04. Jalur B (render langsung + MapLibre `ImageSource` per tile) jadi cadangan | Usulan desain, **belum dibuktikan** (gerbang T3 G5) |
| PdfBox-Android | **Tidak dipakai** | Dicoba lewat proxy Apache PDFBox 2.0.32 di JVM: nilai sama persis, tetapi 140–400× lebih lambat di file nyata dan menambah ±4,4 MB jar |

**Keputusan bersyarat:** GeoPDF dibaca dengan **`PdfRenderer` + parser georeferensi sendiri**. Syarat R-1b untuk sisi georeferensi sudah terpenuhi di JVM: **ISO32000 dan OGC_BP lulus**. Sisi render dan eksekusi di ART baru berupa desain + perhitungan, jadi keputusan ini berlaku **dengan syarat gerbang T3 G1–G4 lulus** (lihat bagian akhir). Kalau G1 gagal (PdfRenderer melewati 256 MB atau terlalu lambat), jalur cadangannya: untuk GeoPDF yang isinya satu raster (keluaran GDAL, peta scan), ambil stream gambar langsung dengan parser ini lalu dekode per wilayah dengan `BitmapRegionDecoder` (JPEG/PNG), tanpa PDFium. GeoPDF vektor (US Topo) tetap butuh PDFium.

## Apa yang dibuktikan di mana

Host build tidak punya emulator atau adb. Sesuai keputusan controller:

| Bukti | Tempat | Hasil |
|---|---|---|
| Data uji deterministik ISO32000 + OGC_BP + 9 varian | `ghcr.io/osgeo/gdal:ubuntu-small-3.10.3` | Lulus. **GDAL 3.11 sudah menghapus penulisan OGC_BP**, jadi data dibuat dengan 3.10.3 (rilis terakhir yang masih bisa menulis OGC_BP) |
| Kebenaran acuan `gdalinfo` | `ghcr.io/osgeo/gdal:ubuntu-full-3.11.4` (PDFium). Image `ubuntu-small` **tidak bisa membaca** PDF (tanpa Poppler/PDFium) | Disimpan sebagai `*.gdalinfo.json/.txt` di samping tiap PDF |
| Parser vs `gdalinfo`, 4 sudut + neatline + EPSG | Unit test JVM (`GeoPdfVsGdalinfoTest`) di image `123map-android-build` (JDK 17) | **Lulus semua**, lihat tabel |
| Parser vs Apache PDFBox 2.0.32 (proxy PdfBox-Android) | Unit test JVM (`pdfboxReadsSameRawValues`) | GPTS dan CTM identik di semua file |
| Pemulihan xref rusak | Unit test JVM (`RobustnessTest`) | Lulus, termasuk file nyata 47 MB (xref stream + object stream) |
| Parser dikompilasi untuk Android | `spikes/geopdf/android` (AGP 8.11.1, Kotlin 2.2.0, minSdk 26), `assembleDebugAndroidTest` + `lintDebug` | Lulus. Lint tidak menemukan `NewApi` |
| Parser dijalankan di ART | — | **Belum dibuktikan** (G1) |
| Waktu dan memori render `PdfRenderer` | — | **Belum dibuktikan** (G1). Ada proxy: pypdfium2 (PDFium yang sama, build desktop) |

## Data uji

Semua dibuat ulang dengan `bash spikes/geopdf/run.sh testdata && bash spikes/geopdf/run.sh truth`.

- `base.tif`: perintah brief apa adanya, `gdal_create -of GTiff -outsize 1024 768 -bands 3 -burn 200 -a_srs EPSG:32750 -a_ullr 700000 9320000 710240 9312320` (piksel 10 m).
- Varian wajib: `iso.pdf` (`-co GEO_ENCODING=ISO32000`), `ogc.pdf` (`-co GEO_ENCODING=OGC_BP`).
- Varian ketahanan: `*_margin` (`MARGIN=36`, neatline ≠ halaman), `*_dpi300` (`DPI=300`, ukuran halaman bukan bilangan bulat: 245,76×184,32 pt), `both.pdf` (`GEO_ENCODING=BOTH`), `*_4326` (CRS geografis, area Bandung), `iso_nocompress` (tanpa FlateDecode).
- `a1_raster.pdf`: fixture render, raster 7016×9933 px (A1 pada 300 dpi) JPEG q75, 5 MB. Tidak di-commit, dibuat ulang oleh skrip.
- Semua PDF sintetis yang di-commit < 150 KB (terbesar `iso_nocompress.pdf`, 149 KB). `*.pdf` ditandai `binary` di `.gitattributes`, supaya offset xref tidak rusak oleh normalisasi EOL.
- **GeoPDF publik nyata (1 file, tidak di-commit):** USGS US Topo 7.5' "Boulder, CO" 2022, keluaran Esri ArcSOC 10.8.1, PDF 1.6, linearized, xref stream + object stream, ISO32000 dengan 3 viewport.
  - URL: `https://prd-tnm.s3.amazonaws.com/StagedProducts/Maps/USTopo/PDF/CO/CO_Boulder_20220325_TM_geo.pdf` (ditemukan dengan satu panggilan TNM Access API)
  - SHA-256: `95abc768ba182ed01e8053cd7fbc0a22c10aef1bc2e26379fd671eb622b10bfb`, 47 203 218 byte
  - Lisensi: karya pemerintah AS, domain publik (USGS meminta atribusi "USGS").
  - Unduh: `bash spikes/geopdf/run.sh fetch-real` (mengecek hash).

## Hasil parser vs `gdalinfo` (GDAL 3.11.4 + PDFium)

Δ sudut = selisih maksimum di 4 sudut raster `gdalinfo`, dalam piksel grid `gdalinfo` (memakai DPI dari file: 72/300 untuk sintetis, default 150 untuk file USGS). Kolom m/° adalah selisih dalam satuan CRS. Neatline = tiap verteks `NEATLINE` `gdalinfo` dibanding verteks parser terdekat. Toleransi: ≤ 1 px.

| File | Encoding | CRS | Δ sudut (px) | Δ sudut (m/°) | Δ neatline (px) | parse (ms) | Hasil |
|---|---|---|---|---|---|---|---|
| **iso.pdf** | **ISO32000** | EPSG:32750 | 1,2e-10 | 1,2e-09 | 0,041 | 3 | **LULUS** |
| **ogc.pdf** | **OGC_BP** | EPSG:32750 | 0 | 0 | 0 | 1 | **LULUS** |
| iso_margin.pdf | ISO32000 | EPSG:32750 | 1,3e-10 | 1,3e-09 | 0,041 | 0 | LULUS |
| ogc_margin.pdf | OGC_BP | EPSG:32750 | 0 | 0 | 0 | 5 | LULUS |
| iso_dpi300.pdf | ISO32000 | EPSG:32750 | 1,0e-10 | 1,0e-09 | 0,041 | 1 | LULUS |
| ogc_dpi300.pdf | OGC_BP | EPSG:32750 | 0 | 0 | 3,1e-05 | 1 | LULUS |
| both.pdf | ISO32000 | EPSG:32750 | 1,2e-10 | 1,2e-09 | 1,2e-10 | 1 | LULUS |
| both.pdf | OGC_BP | EPSG:32750 | 0 | 0 | 0 | 1 | LULUS |
| iso_4326.pdf | ISO32000 | EPSG:4326 | 5,7e-11 | 1,4e-14 ° | 5,7e-11 | 4 | LULUS |
| ogc_4326.pdf | OGC_BP | EPSG:4326 | 0 | 0 | 0 | 1 | LULUS |
| iso_nocompress.pdf | ISO32000 | EPSG:32750 | 2,9e-11 | 1,2e-09 | 0,010 | 1 | LULUS |
| a1_raster.pdf | ISO32000 | EPSG:32750 | 1,2e-09 | 2,4e-09 | 0,19 | 2 | LULUS |
| **CO_Boulder (USGS, nyata)** | **ISO32000** | WKT (NAD83 / UTM 13N) | **0,066** | **0,27 m** | 0,082 | 12 | **LULUS** |
| CO_Boulder, 2 inset ("Quadrangle Location", "Adjoining Sheet Diagram", World Mercator) | ISO32000 | WKT | — | — | — | — | terbaca, tidak dibandingkan (`gdalinfo` hanya melaporkan frame utama) |

Hasil mentah: `spikes/geopdf/results/parser-vs-gdalinfo.md`. Δ neatline ISO sintetis (≤ 0,19 px) berasal dari `gdalinfo`: `NEATLINE` GDAL dihitung dari GPTS lat/lon yang diproyeksikan ulang, sedangkan geotransform-nya dibulatkan. Δ 0,27 m di file USGS kemungkinan berasal dari perbedaan fit least-squares dan deret TM uji vs PROJ. Keduanya jauh di bawah 1 px.

Cara membandingkan ISO32000 di uji JVM: GPTS (lat/lon) diproyeksikan ke CRS file dengan Transverse Mercator (deret Krüger) yang dibaca dari WKT di file, lalu affine di-fit dari titik halaman. **Di aplikasi langkah ini memakai PROJ (OSR dari spike R-1)**, bukan `Tm.kt`.

### Temuan penting untuk implementasi T3

1. **`/BBox` viewport tidak boleh dinormalisasi.** Esri menulis `[x1 yAtas x2 yBawah]`. Kalau dinormalisasi seperti rectangle PDF biasa, peta USGS jadi terbalik (Δ 4464 px). Pakai urutan apa adanya, seperti `ParseVP`/`ParseMeasure` GDAL.
2. **Banyak viewport per halaman.** US Topo punya 3 frame GEO: peta utama + 2 inset dengan CRS lain. Ambil yang terbesar (sama seperti GDAL). Inset boleh diabaikan di R1.
3. **`/LPTS` boleh sedikit di luar [0,1]** (file USGS: −0,0042 … 1,0042). Terapkan apa adanya.
4. **Angka bisa ditulis sebagai string.** `/CTM` OGC_BP (GDAL, TerraGo) memakai `(0.00025)`. Parser menerima keduanya.
5. **Nama viewport berupa text string UTF-16BE dengan BOM.** Sudah ditangani (`textString`).
6. **CRS di ISO32000 sering hanya WKT1 dialek ESRI, tanpa `/EPSG`** (file USGS: `"GCS North American 1983 UTM Zone 13N (Calculated)"`). Aplikasi harus mengimpor WKT dengan OSR (`importFromWkt`, morph ESRI) dari build GDAL/PROJ R-1. GPTS berada di datum GCS (di sini NAD83), jadi transformasi datum ke WGS84 (K-01) juga lewat PROJ.
7. `PdfRenderer.Page.getWidth()/getHeight()` mengembalikan **poin bilangan bulat**. Matematika piksel↔halaman harus memakai MediaBox/CropBox dari parser (double). Contoh: `iso_dpi300.pdf` lebarnya 245,76 pt. Pembulatan ke 245/246 pada 300 dpi menggeser sampai 3 px.
8. GDAL 3.11 menghapus penulisan OGC_BP (pembacaannya masih ada). Varian ini sudah usang, tetapi tetap wajib dibaca (R-1b) karena masih ada file lama (TerraGo, US Topo sebelum 2013).

## Pendekatan parser: kenapa milik sendiri, bukan PdfBox-Android

Yang didukung `PdfFile.kt`: tabel xref klasik, **xref stream (PDF 1.5) dengan predictor PNG**, **object stream**, update inkremental (`/Prev`), file hybrid (`/XRefStm`), file linearized, dan rekonstruksi dengan memindai seluruh file kalau xref rusak. Isi halaman dan gambar tidak pernah didekode. File terenkripsi ditolak dengan pesan jelas (`/Encrypt`, `PdfRenderer` juga tidak bisa membukanya). File dibaca lewat `FileChannel.map`, jadi file 47 MB tidak masuk heap.

| | Parser sendiri | Apache PDFBox 2.0.32 (proxy PdfBox-Android) |
|---|---|---|
| Nilai georef | acuan | identik (GPTS < 1e-12, CTM < 1e-9) |
| File USGS 47 MB: buka + ambil georef (JVM) | **7–12 ms** | 1 709–4 714 ms (`PDDocument.load` memparse seluruh struktur) |
| Rekonstruksi xref rusak, file 47 MB | 466 ms | (tidak diuji) |
| Ukuran tambahan | ±780 baris Kotlin, 0 dependensi | pdfbox 2,79 MB + fontbox 1,57 MB + commons-logging 0,06 MB (jar JVM). AAR PdfBox-Android tidak diukur |
| Lisensi | GPL-3.0-or-later (kode proyek) | Apache-2.0 (kompatibel GPL-3) |

Catatan proxy: PdfBox-Android (`com.tom_roush:pdfbox-android`) adalah port PDFBox 2.0.x. API COS-nya sama, hanya beda paket (`com.tom_roush.pdfbox.cos`), dan memakai `android.graphics` sebagai pengganti AWT. Angka waktu PDFBox di atas dari JVM desktop, bukan dari perangkat. Di perangkat kemungkinan lebih lambat.

Rekomendasi: **parser sendiri.** Lebih kecil, jauh lebih cepat, tidak membawa dependensi, dan hanya membaca bagian yang dibutuhkan.

## Render: strategi tile/zoom dan batas memori (analitis)

**Halaman A1 pada 300 dpi efektif:** 594 × 841 mm = 23,386 × 33,110 in → **7016 × 9933 px = 69 689 928 px**. Dalam ARGB_8888 (4 B/px) = **278,8 MB (265,8 MiB)**. Satu bitmap halaman penuh saja sudah melewati target 256 MB, belum termasuk memori kerja PDFium. Proxy mengukur puncak +471 MiB (raster) dan +279 MiB (vektor). **Render halaman penuh pada 300 dpi dilarang.**

**Strategi:**
- Tile 512×512 ARGB_8888 = **1 MiB** per tile.
- Piramida per file: L0 = 300 dpi (14×20 = 280 tile), L1 = 150 dpi (7×10 = 70), L2 = 75 dpi (4×5 = 20), L3 = 37,5 dpi (2×3 = 6), ditambah **satu bitmap overview** dengan sisi panjang 2048 px (1448×2048 = 11,3 MiB) sebagai latar saat tile belum siap. Total piramida = 376 MiB, jadi **tidak boleh semuanya di RAM**: memakai cache LRU di memori + cache disk.
- Level dipilih supaya 1 px tile ≈ 1 px layar. Lebih dari 300 dpi: bitmap L0 di-upscale. Vektor boleh dirender sampai 600 dpi kalau diperlukan, tetap dengan tile 1 MiB.
- **Satu thread render.** `PdfRenderer` hanya mengizinkan satu halaman terbuka dan tidak thread-safe. Satu bitmap render dipakai ulang.
- Tile terlihat, kasus terburuk layar 1440×3200: (⌈1440/512⌉+1) × (⌈3200/512⌉+1) = 4 × 8 = **32 tile**. Dengan cincin prefetch 1 tile: 6 × 10 = 60 tile.
- Cache LRU memori dibatasi **64 tile = 64 MiB**. Tile yang dikeluarkan dari cache disimpan ke disk (cache aplikasi) supaya geser-balik tidak merender ulang.

**Anggaran memori subsistem GeoPDF:**

| Komponen | MiB |
|---|---|
| Cache LRU tile (64 × 1 MiB) | 64,0 |
| Bitmap overview 1448×2048 | 11,3 |
| Bitmap render yang sedang dipakai | 1,0 |
| Memori kerja PDFium per render tile (proxy, terburuk = raster) | 9,4 |
| **Fase tile (puncak saat pan/zoom)** | **85,7** |
| Fase buka file: overview 11,3 + PDFium saat render overview (proxy, terburuk = raster) 58,9 | 70,2 |
| Jumlah konservatif kalau semuanya bersamaan (tidak mungkin terjadi dengan satu thread render) | 144,6 |

Dengan satu thread render, puncak subsistem ≈ **86 MiB**. Kalau ditambah baseline aplikasi (MapLibre + Compose, **belum diukur**, diasumsikan ≤ 110 MiB), totalnya ≈ 196 MiB, **di bawah 256 MB**. Jumlah konservatif 144,6 + 110 = 254,6 MiB masih pas di batas. Peringatan: di jalur B, setiap tile yang diunggah ke MapLibre juga punya salinan tekstur GL. Ini salah satu alasan jalur A disarankan: saat runtime, yang ada hanya cache tile MapLibre biasa. Di jalur A, puncak memori saat impor ≈ 1 baris tile L0 (14 MiB) + `GDAL_CACHEMAX` (atur 64 MB) + PDFium 9,4 ≈ < 100 MiB.

### Proxy PDFium desktop (BUKAN `PdfRenderer`, hanya indikasi)

pypdfium2 4.30.0 (PDFium 6462), container `python:3.12-slim` di x86_64. Tile 512×512, 4 B/px, 36 tile dari grid 6×6 yang tersebar di halaman. Tiap skenario dijalankan di proses baru. "Δ puncak" = VmHWM dikurangi RSS setelah dokumen dibuka. Data mentah: `spikes/geopdf/results/render-proxy.txt`.

| File | Skenario | Waktu | Δ puncak RSS |
|---|---|---|---|
| a1_raster.pdf (A1, 300 dpi, raster JPEG) | overview 2048 px | 276 ms | 58,9 MiB |
| | tile @75 / @150 / @300 dpi | median 87 / 75 / 69 ms, maks 124 ms | 9,4 / 9,4 / 8,9 MiB |
| | halaman penuh @300 dpi (1 bitmap) | 718 ms | **471,0 MiB** |
| USGS Boulder (24×29 in, vektor + raster) | overview 2048 px | 490 ms | 17,4 MiB |
| | tile @75 / @150 / @300 dpi | median 27 / 11 / 4 ms, maks 37 ms | 4,1 / 3,8 / 3,8 MiB |
| | halaman penuh @300 dpi (1 bitmap) | 15 547 ms | **278,7 MiB** |

Yang bisa disimpulkan dari proxy: PDFium **tidak** mendekode seluruh gambar 70 Mpx untuk satu tile ter-clip (Δ < 10 MiB). Jadi strategi tile memang membatasi memori. Yang **tidak** bisa disimpulkan: angka absolut di ARM, versi PDFium AOSP, dan aturan heap Android. Sejak API 26 piksel Bitmap ada di heap native, tetapi tetap dihitung ke PSS proses.

Perkiraan waktu impor jalur A (desktop): A1 raster 280 tile × ~70 ms ≈ 20 s. US Topo 15×17 = 255 tile × 4–18 ms ≈ 1–5 s. Di perangkat kelas menengah mungkin 3–5× lebih lambat. Ini **perkiraan**, harus diukur di G1/G5.

## Lisensi

| Komponen | Lisensi | Dikirim di APK? |
|---|---|---|
| Parser (`spikes/geopdf/jvm/src/main`) | GPL-3.0-or-later (kode proyek) | ya (nanti di modul T3) |
| `android.graphics.pdf.PdfRenderer` / PDFium AOSP | API platform (PDFium: BSD-3-Clause / Apache-2.0) | tidak, bagian dari OS. Aman untuk F-Droid, tanpa Play Services |
| GDAL/PROJ (untuk CRS dan jalur A) | MIT / X11 | sudah diputuskan di R-1. Driver PDF GDAL **tetap tidak dibangun** |
| Apache PDFBox 2.0.32 | Apache-2.0 | tidak (hanya uji JVM) |
| PdfBox-Android | Apache-2.0 (kompatibel GPL-3) | tidak (tidak dipilih) |
| pypdfium2 / PDFium (proxy) | Apache-2.0 atau BSD-3 / BSD-3 | tidak (alat ukur) |
| Image `ghcr.io/osgeo/gdal` | MIT | tidak (alat data uji) |
| USGS US Topo | domain publik | tidak (data uji, tidak di-commit) |

## Yang belum dibuktikan dan gerbang T3

Varian yang belum diuji: GeoPDF dari **BIG** dan **ekspor Avenza** (disebut di R-2, tetapi sampelnya belum ada); file OGC_BP **nyata** (TerraGo, US Topo sebelum 2013), karena yang diuji hanya OGC_BP buatan GDAL; halaman `/Rotate 90`; CropBox ≠ MediaBox; `/Measure` yang dipasang di image XObject atau anotasi, bukan di `/VP` halaman (GDAL juga hanya membaca `/VP`, `/LGIDict`, dan sebagian kasus XObject); GeoPDF multi-halaman (parser menerima indeks halaman, uji hanya halaman 0); PDF terenkripsi (ditolak, sama seperti `PdfRenderer`); proyeksi OGC_BP selain `UT`/`GEOGRAPHIC` kalau tidak ada `/WKT` (perlu tabel kode OGC BP → string PROJ); dan layer PDF (Optional Content). `PdfRenderer` tidak bisa menyalakan/mematikan layer, jadi yang dirender adalah visibilitas default.

**Gerbang T3 (wajib sebelum membangun I-04/M-04 di atas keputusan ini):**

- **G1 — render di perangkat.** Jalankan `spikes/geopdf/android` (`GeoPdfOnDeviceTest`) di perangkat arm64 nyata dan emulator x86_64, minimal API 26 dan API 36:
  ```
  bash spikes/geopdf/run.sh testdata && bash spikes/geopdf/run.sh fetch-real && bash spikes/geopdf/run.sh android
  adb install -r spikes/geopdf/android/build/outputs/apk/debug/geopdf-harness-debug.apk
  adb install -r spikes/geopdf/android/build/outputs/apk/androidTest/debug/geopdf-harness-debug-androidTest.apk
  adb shell am instrument -w app.map123.spike.geopdf.test/androidx.test.runner.AndroidJUnitRunner
  adb logcat -s GeoPdfSpike
  ```
  Lulus kalau: parser jalan di ART (`a_parserOnArt`), VmHWM proses **< 256 MiB** di semua skenario tile dan overview, dan median render tile L0 ≤ 150 ms di perangkat kelas menengah. Kalau gagal, pakai jalur cadangan `BitmapRegionDecoder` untuk GeoPDF raster (lihat Keputusan), dan GeoPDF vektor didokumentasikan sebagai batasan.
- **G2 — kotak halaman.** Pastikan kotak mana (MediaBox atau CropBox), `/Rotate`, dan `/UserUnit` yang dirender/dipakai `PdfRenderer`, dan bahwa pemetaan piksel↔halaman memakai ukuran double dari parser. Uji dengan `iso_dpi300.pdf` (ukuran bukan bilangan bulat) dan satu file dengan CropBox ≠ MediaBox / `/Rotate 90` / `/UserUnit` ≠ 1. Lulus kalau ≤ 1 px.
- **G3 — variasi sumber.** Dapatkan dan uji minimal 1 GeoPDF BIG, 1 ekspor Avenza, dan 1 OGC_BP nyata (TerraGo). Masing-masing harus lulus ≤ 1 px vs `gdalinfo` (`run.sh truth` + `run.sh test` berlaku otomatis untuk PDF baru di `data/real/`), atau dicatat sebagai batasan yang diketahui (R-1b).
- **G4 — CRS di aplikasi.** Ganti `Tm.kt` dengan OSR/PROJ dari R-1: impor WKT ESRI dan EPSG, ubah GPTS dari datum GCS ke WGS84 (K-01). Bandingkan dengan sudut lat/lon `gdalinfo`. **Jika GDAL gagal di ART/bionic** (fallback R-1b butir b), G4 menjadi: petakan WKT ke proj4j (parameter proyeksi + datum), dengan batasan WKT1 ESRI (nama ESRI dipetakan manual, sebagian proyeksi/datum tidak didukung dan dicatat sebagai batasan), dan ubah GPTS ke WGS84 lewat proj4j. Jika hanya ukuran yang bermasalah, G4 tidak berubah.
- **G5 — prototipe jalur A.** Render tile → GDAL MEM dengan geotransform/SRS → `gdal.Warp` ke EPSG:3857 → MBTiles (driver GTiff/MEM/VRT/MBTiles/PNG/JPEG sudah ada di build R-1, tetapi `gdal.Warp` lewat binding Java di Android belum dicoba). Ukur waktu impor A1 di perangkat. Kalau terlalu lambat (> 2 menit), pakai jalur B.

## Cara menjalankan ulang

```
bash spikes/geopdf/run.sh all      # testdata, fetch-real, truth, test (JVM), render (proxy)
bash spikes/geopdf/run.sh android  # kompilasi harness on-device (butuh device untuk dijalankan)
```
Hasil uji JVM: `spikes/geopdf/jvm/build/geopdf-results.md` (salinannya di `spikes/geopdf/results/`).
