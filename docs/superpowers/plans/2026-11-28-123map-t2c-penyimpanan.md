# T2c: Penyimpanan proyek (GeoPackage)

Tanggal: 2026-11-28. Sumber: PRD bagian 9.4 (model data) dan 9.6 (keamanan data), tindak lanjut T1.

## Tujuan
Mesin penyimpanan proyek yang aman dari kehilangan data dan menghasilkan file yang terbaca QGIS. UI daftar proyek dan pengumpulan data masuk T3. T2c hanya fondasinya, plus tes.

## Keputusan

### Lokasi dan pustaka
- Satu proyek = satu folder `filesDir/projects/<uuid>/`, berisi `project.gpkg` dan `media/`.
- **Pustaka SQLite:** proyek aktif hanya dibuka oleh SQLite bawaan Android (`android.database.sqlite`). Ini sesuai batasan "satu pustaka SQLite" dari spike. GDAL/OGR nanti hanya menyentuh salinan.

### Ketahanan
- `journal_mode=WAL`, `synchronous=FULL`, `foreign_keys=ON`. Setiap vertex ditulis dalam transaksinya sendiri.
- **Mengapa FULL:** NORMAL sudah aman terhadap aplikasi yang dimatikan, tapi bisa kehilangan commit terakhir saat listrik padam. Biaya fsync per vertex (≤ 1 Hz) bisa diabaikan.

### Isi file GeoPackage 1.4
- **Header:** `application_id` = `GPKG`, `user_version` = 10400.
- **Tabel inti GPKG:** `gpkg_spatial_ref_sys` (baris -1, 0, 4326), `gpkg_contents`, `gpkg_geometry_columns`.
- **Satu tabel fitur per layer:**
  - Nama tabel diambil dari nama layer yang dibersihkan dan dibuat unik, supaya mudah dikenali di QGIS.
  - Kolom: `fid`, `uuid`, `name`, `remarks`, metadata sinkronisasi, `geom`, ditambah **satu kolom per atribut**.
- **Tabel `tracks`** (LINESTRING) untuk track rekaman.
- **Geometri:**
  - 2D, EPSG:4326, dalam format biner GPKG (header `GP` + envelope + WKB little-endian).
  - Tinggi tidak dimasukkan ke geometri; tinggi lengkap per titik ada di tabel vertex.
  - Geometri yang belum lengkap disimpan NULL: garis dengan kurang dari 2 titik, poligon dengan kurang dari 3.

### Tabel aplikasi
- Semua berawalan `m123_` dan terdaftar di `gpkg_contents` sebagai `attributes`, sehingga terlihat di QGIS:
  - `m123_project`
  - `m123_layers`
  - `m123_fields`
  - `m123_vertices`: sumber kebenaran, dengan `owner_uuid` + `owner_kind` untuk fitur/track (tindak lanjut T1)
  - `m123_attribute_values`
  - `m123_tracks`
- **Atribut** disimpan di `m123_attribute_values` (punya metadata sinkronisasi per nilai) dan dicerminkan ke kolom tabel fitur dalam transaksi yang sama.
- **Geometri ditulis ulang** dari tabel vertex setiap kali vertex berubah, dalam transaksi yang sama.
- **Soft delete:** baris tetap ada dengan `deleted=1`, untuk sinkronisasi P2P nanti. Ekspor/cadangan bisa membuangnya.

### Skema dan cadangan
- **Versi skema** di `m123_project.schema_version`. Migrasi berurutan dijalankan saat proyek dibuka.
- **Cadangan (P-07):**
  - checkpoint WAL (TRUNCATE), lalu salin file;
  - salinan diubah ke `journal_mode=DELETE` supaya berdiri sendiri;
  - lalu dizip bersama `media/`.

### Ditunda
- Indeks spasial R-tree, PhotoPoint dan Overlay (ditambahkan lewat migrasi saat fiturnya dibuat).
- Geometri 3D (Z): diputuskan bersama ekspor di T3.

## Gerbang GDAL/PROJ (paralel)
- **PROJ + libtiff:** dibangun di Docker (spike `spikes/gdal`). Uji geoid harus memberi EGM96 −18,0758 m dan EGM2008 −17,8259 m di (−6,2; 106,8), toleransi 1 mm.
- **`GdalInstrumentedTest`:** dijalankan di HP pemilik saat tersambung.

## Verifikasi
- Tes Robolectric: buat/buka/hapus proyek, layer, fitur, vertex, atribut, track, soft delete, migrasi, dan cadangan.
- **Uji "proses mati":** file DB + WAL disalin tanpa menutup koneksi, lalu dibuka. Semua vertex yang sudah di-commit harus utuh.
- **Uji terbaca QGIS:** file contoh hasil tes diperiksa dengan `ogrinfo` dan `validate_gpkg.py` di image `ghcr.io/osgeo/gdal`.
