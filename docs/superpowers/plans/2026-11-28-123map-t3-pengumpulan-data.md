# T3: Pengumpulan data, ekspor, impor

Tanggal: 2026-11-28. Sumber: PRD 7.3 (C-01..C-09), 7.6 (I-01..I-08), 7.7 (E-01..E-05), 9.4 (model data), rencana T2c (penyimpanan).

## Pembagian
T3 dipecah menjadi tiga bagian supaya logika dan UI bisa dikerjakan paralel tanpa saling menimpa.

| Bagian | Isi | Modul |
|---|---|---|
| **T3a** (dokumen ini) | Logika pengumpulan data + ekspor, tanpa UI | `feature:collect`, `core:io`, tambahan di `core:storage` dan `core:model` |
| **T3b** | UI pengumpulan: layer aktif, aksi roda ✎, form atribut (C-05), render fitur di peta, tombol rata-rata/streaming/track, layar ekspor + Android Share (E-04) | `app`, `feature:map`, `core:designsystem` |
| **T3c** | Impor (I-01..I-07) dan overlay dari file vektor | modul baru, kemungkinan `core:io` |

## Keputusan T3a

### Model dan skema
- `Vertex.averagedEpochs: Int?` (null = satu epoch atau manual). `startTime` yang sudah ada dipakai sebagai waktu mulai rata-rata.
- Skema proyek naik ke **versi 2**: kolom `m123_vertices.averaged_epochs`. Migrasi 1→2 = `ALTER TABLE ... ADD COLUMN`.
- `FixQuality.rank` / `isAtLeast(min)` untuk filter "minimal kualitas": NONE < ESTIMATED/MANUAL < SINGLE < DGPS/PPS < RTK_FLOAT < RTK_FIX. SIMULATION setara RTK_FIX supaya simulator bisa menjalankan semua alur.
- Simpangan baku hasil rata-rata **tidak** disimpan (hanya ditampilkan saat rata-rata berjalan). Bisa ditambah lewat migrasi bila diminta.

### Operasi penyimpanan baru (`ProjectDb`)
Semua dalam satu transaksi, geometri dibangun ulang dari `m123_vertices`:
- `vertices(featureUuid)`
- `insertVertex(layer, feature, index, vertex)`: seq vertex sesudahnya (termasuk yang terhapus) digeser +1 supaya seq tetap unik.
- `updateVertex(layer, feature, vertexUuid, vertex)`: uuid, pemilik, dan urutan tetap.
- `restoreVertex(...)` dan `restoreFeature(...)`: kebalikan soft delete, dipakai undo.
- `writeCleanCopy(dest, layerUuids, includeTracks)`: salinan GPKG tanpa baris terhapus dan tanpa layer yang tidak dipilih, lalu `VACUUM`. Memakai jalur salin yang sama dengan backup (`snapshotTo`).

### `feature:collect`
- **`Vertices.fromGnss(PositionState, GnssContext, time)`** (C-07):
  - Tinggi ellipsoid dan ortometrik dikurangi tinggi antena.
  - `heightSource = RECEIVER` bila receiver memberi tinggi MSL.
  - `frame`/`epoch` diambil dari `GnssContext` (K-05).
  - `PositionState` belum membawa waktu fix, jadi waktu diberikan pemanggil (jam dinding).
- **`Vertices.manual(lat, lon, time)`** (C-04): `CoordinateSource.MANUAL`, `FixQuality.MANUAL`, tanpa metadata GNSS dan tanpa tinggi.
- **`PointAverager`** (C-02):
  - Target berupa jumlah epoch atau durasi. Durasi dihitung dari epoch pertama yang diterima.
  - Epoch tanpa posisi atau di bawah `minFix` dihitung sebagai "ditolak".
  - Hasilnya satu vertex:
    - lat/lon/tinggi = rata-rata;
    - fix = yang terburuk di antara epoch yang diterima;
    - satelit = paling sedikit;
    - akurasi dan DOP = rata-rata nilai receiver;
    - `averagedEpochs = n`.
  - Progres yang dilaporkan: jumlah epoch, fraksi menuju target, rata-rata posisi/tinggi, simpangan baku utara/timur/naik dalam meter.
- **`StreamingFilter`** (C-03, C-08): vertex pertama, lalu setiap ≥ N meter (geodesik) **atau** ≥ N ms, mana yang lebih dulu. Ada opsi minimal fix.
- **`CollectionSession`** (C-01..C-06):
  - Titik: `addPoint`.
  - Garis/poligon: `startFeature` → `addVertex` → `finishFeature`/`cancelFeature`. Hanya satu fitur terbuka.
  - Edit: `moveVertex` (vertex yang dipindah menjadi manual), `insertVertex`, `deleteVertex`, `deleteFeature`, `setAttribute`.
  - **Undo**: tumpukan maksimal 50 aksi. Setiap aksi tahu kebalikannya (hapus lunak / pulihkan / tulis ulang nilai lama), jadi undo juga langsung tersimpan.
- **`TrackRecorder`** + **`TrackRecordingService`** (C-08):
  - Foreground service tipe `location`, dengan channel notifikasi dan tombol "Berhenti".
  - Partial wake lock, batas 12 jam.
  - `START_REDELIVER_INTENT`: bila proses dimatikan sistem, track yang sama dilanjutkan (uuid disimpan di SharedPreferences).
  - Input GNSS abstrak: Application mengimplementasikan `TrackRecordingHost` (`trackPositions: Flow<PositionState>`, `trackProject()`, `trackGnssContext()`).
  - Status untuk UI: `TrackRecordingService.state`.

### `core:io` — ekspor (E-01, E-03)
- Pure Kotlin, tanpa GDAL dan tanpa dependensi baru.
- Hanya WGS84 (EPSG:4326). Baris terhapus tidak pernah ikut.
- Opsi: pilih layer, sertakan track, sertakan media.

| Format | Keluaran | Catatan |
|---|---|---|
| GeoJSON | 1 file per layer + `Tracks` | RFC 7946, ring luar berlawanan arah jarum jam. Garis/poligon membawa properti `vertices` (metadata per vertex) |
| CSV | 1 file per layer + `Tracks` | UTF-8 dengan BOM, CRLF. Titik: kolom lat/lon/tinggi + metadata. Garis/poligon: kolom `WKT` |
| GPX 1.1 | 1 file | Titik → `wpt`; garis/poligon (ring tertutup)/track → `trk`. `ele` = tinggi ortometrik. Metadata lain dan atribut ada di `extensions` (namespace `urn:123map:gpx:1`). Fix RTK ditulis `dgps` (GPX tidak punya RTK), nilai persisnya di ekstensi |
| KML 2.2 | 1 file | Folder per layer, Style dari warna layer (aabbggrr), atribut di ExtendedData |
| KMZ | 1 file | `doc.kml` + media di `files/`. Foto tampil di deskripsi |
| Shapefile | 1 zip per layer + `Tracks` | Isi: `.shp/.shx/.dbf/.prj/.cpg`. Ditulis sesuai deskripsi teknis ESRI 1998. Ring poligon searah jarum jam. Fitur belum lengkap = Null shape. Nama field DBF ≤ 10 karakter dan unik. Teks UTF-8 |
| GeoPackage | 1 file | `writeCleanCopy` |

- **Kolom bersama** di semua format:
  - `name`, `remarks`, `uuid`, `created`, lalu atribut.
  - Titik: `lat, lon, ellips_h, ortho_h, geoid_sep, height_src, antenna_h, fix, acc_h, acc_v, sats, hdop, pdop, speed, bearing, time, start_time, avg_epochs, source, frame, frm_epoch`.
  - Garis: `n_vertices`, `length_m`.
  - Poligon: `n_vertices`, `area_m2`, `perim_m` (geodesik).
- **Geometri ekspor 2D.** Tinggi ada di atribut/metadata. GPX memakai `ele`. Keputusan Z tertunda dari T2c ditutup dengan cara ini.
- **Fitur dengan geometri belum lengkap:**
  - ikut dengan geometri kosong di GeoJSON, CSV, SHP, dan GPKG;
  - dilewati di GPX dan KML.
- **Media:**
  - Nilai atribut media = path relatif terhadap folder `media/` proyek (awalan `media/` ditoleransi).
  - KMZ menyematkan media.
  - Format lain menulis `<proyek>_media.zip` di sebelahnya bila ada media yang dirujuk.

### Ditunda
- **Reproyeksi ke CRS lain (E-03, K-04):** menunggu PROJ/GDAL masuk aplikasi setelah gerbang perangkat.
- **Rentang waktu ekspor (E-03):** masuk T3b, bersama layar ekspor.
- DXF, `.swmz` (E-02), laporan (E-05), titik foto (C-09), snapping (C-12).

## Untuk T3b (yang perlu disambungkan)
- **Application** mengimplementasikan `TrackRecordingHost`. Sebelum `TrackRecordingService.start(...)`, minta izin lokasi dan `POST_NOTIFICATIONS` (Android 13+).
- **`CollectionSession`** satu per proyek terbuka. Panggil dari satu thread.
- **Rata-rata:** `PointAverager` diberi setiap `PositionState` baru. `StateFlow` sudah menggabungkan nilai yang sama, jadi tiap nilai baru = satu epoch.
- **Ekspor:** `Exporter.export(db, format, options, dir)` dipanggil di luar main thread. Hasilnya `List<File>` untuk Share (FileProvider).

## Verifikasi
- **Tes unit dan Robolectric** untuk:
  - operasi penyimpanan baru dan migrasi v1→v2;
  - averaging, filter streaming, sesi + undo;
  - track recorder + service (foreground, channel, berhenti tanpa proyek);
  - semua format ekspor (struktur biner SHP/DBF dibaca ulang).
- **`scripts/verify-export.sh`:**
  - menulis contoh semua format lewat `ExporterTest.writeSamplesForGdal`;
  - lalu, di image `ghcr.io/osgeo/gdal:ubuntu-small-3.11.4`, menjalankan `ogrinfo -al -so` untuk setiap file dan `validate_gpkg.py` untuk GPKG;
  - `scripts/verify_export.py` memeriksa jumlah fitur, tipe geometri, field/nilai, validitas geometri, dan round trip `ogr2ogr` ke GPKG.

## Status 2026-11-29

- **T3a selesai.** `verify-export.sh`: 27 pemeriksaan layer, 0 gagal. Perbaikan saat tinjauan: satu epoch receiver datang sebagai beberapa pembaruan (GGA, GST, GSV), sehingga rata-rata menghitungnya berkali-kali. `PositionState.epoch` kini menandai epoch, dan `PointAverager`/`StreamingFilter` menghitungnya sekali.
- **T3b selesai (belum diuji di HP).**
  - `feature:collect`: `CollectController` (proyek terbuka, satu dispatcher berurutan, rata-rata, streaming, edit, undo), `CollectSettings`.
  - `feature:map`: `MapData` (GeoJSON fitur + sketsa), ketukan peta → fitur.
  - `app`: `GnssController` dan `CollectController` hidup di `App` (dulu ViewModel), supaya track tetap punya receiver saat layar hilang. `CollectPanel`, `FeatureForm`, `ProjectDialogs`, `CollectHost`, `Sharing`.
- **Dipindah ke bagian berikutnya:** rentang waktu ekspor (E-03), duplikasi proyek dan jumlah fitur di daftar (P-01), label/simbol/urutan layer (P-02), pulihkan cadangan (P-07), alat ukur (C-11), titik foto (C-09).
- **Catatan tes:** AlertDialog berisi kolom teks tidak pernah idle pada Robolectric `GraphicsMode.NATIVE`; tes yang sama lulus pada mode bawaan. Penyebabnya tidak ditelusuri; dialog itu diuji di `ProjectDialogsTest` (mode bawaan).
