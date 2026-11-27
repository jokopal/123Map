# 123Map T1: Tindak lanjut dan keputusan (input untuk rencana T2/T3)

Sumber: eksekusi rencana `2026-11-27-123map-t1-fondasi.md` (branch `t1-fondasi`), review per task, dan review akhir seluruh cabang.

## Belum diverifikasi: wajib dicek pemilik di perangkat
1. **Aplikasi tampil di HP.** Pasang `scrcpy` (`winget install Genymobile.scrcpy`) dan aktifkan USB debugging. Lalu jalankan `scripts/build.ps1` dan `scripts/preview.ps1`. Aplikasi "123Map" harus terbuka dan tampil di jendela scrcpy.
2. **Peta OSM.** Peta tampil di posisi Indonesia dan bisa digeser, di-zoom, dan diputar. Teks "© OpenStreetMap contributors" harus terlihat di pojok kanan bawah.
3. **Tanpa internet.** Aktifkan mode pesawat, tutup paksa aplikasi, lalu buka lagi. Aplikasi tidak boleh crash, latar krem `#EDEAE2` harus tampil, dan status bar "Tanpa GNSS" harus terlihat.
4. **Bahasa Indonesia.** Ubah bahasa HP ke Indonesia. Label tombol harus berganti menjadi "+ TITIK" dan "RATA-RATA".
5. **Edge-to-edge (Android 15+).** Ikon jam dan baterai harus terbaca, dan status bar GNSS tidak boleh tertutup.

## Gerbang pertama T2 (dari spike)
- **GDAL/PROJ** (`docs/spikes/2026-gdal-android.md`):
  - Jalankan `GdalInstrumentedTest` di perangkat atau emulator.
  - Bangun PROJ dengan libtiff, lalu terapkan geoid. Nilai acuannya EGM96 −18.0758 m dan EGM2008 −17.8259 m, toleransi 1 mm.
  - Jalur cadangan dibedakan menurut jenis kegagalan (lihat dokumen).
- **Batasan SQLite:** file GPKG proyek aktif hanya boleh dibuka oleh **satu** pustaka SQLite. OGR hanya menyentuh salinan atau file impor/ekspor.
- **GeoPDF** (`docs/spikes/2026-geopdf.md`): gerbang G1–G5 di T3. Ini mencakup pengukuran PdfRenderer di perangkat dan `/Rotate`, CropBox, `/UserUnit`. Peringatan frame georef yang dilewati (`GeoPage.warnings`) wajib ditampilkan di UI.

## Wajib sebelum atau saat T2
- **CI:** tambahkan cache layer Docker sebelum build NDK/GDAL masuk CI, dan validasi wrapper Gradle (`distributionSha256Sum`).
- **Dockerfile:** checksum sha256 untuk setiap unduhan, dan pin base image serta paket apt untuk build GDAL produksi.
- **Convention plugins (`build-logic`):** satukan blok Java 17/toolchain dan penonaktifan unit test release lewat `androidComponents.beforeVariants { enableUnitTest = false }`.
- **`GnssBadgeState`:** tambahkan usia koreksi (spesifikasi G-04) dan label SIM/MANUAL. Gabungkan `fixLabelRes` dengan `fixColor`.
- **Status bar:** beri `Role.Button` dan `onClickLabel`, warna teks dari token, dan tes untuk null-hide, onClick, dan 48dp.
- **MapScreen:**
  - simpan kamera saat rotasi atau process death (`onSaveInstanceState`),
  - pasang `onLowMemory`,
  - atur kamera awal lewat `MapLibreMapOptions`,
  - naikkan batas dispatcher OkHttp.
- **Model:**
  - Pertimbangkan `ownerUuid` untuk `Vertex` yang dipakai `Track`/`PhotoPoint`.
  - Putuskan `isGeometryValid()` (jumlah vertex berbeda dan luas > 0), terpisah dari `isGeometryComplete()`.
  - Tambahkan tes equals/hashCode `Layer` dan tes semua kode `FixQuality` (bersama parser NMEA).
- **Kebijakan backup:** `android:allowBackup` diputuskan bersama desain penyimpanan (spesifikasi 9.4/9.6).

## Saat parser GeoPDF dipindah ke modul produksi (T3)
- Entri xref "free" harus menutupi objek lama, dan urutan rekonstruksi perlu diperbaiki.
- Tambahkan corpus fuzz dan tes ketahanan yang lebih banyak.
- Tes PDFBox tidak boleh mengandalkan VP[0] sebagai frame utama.
- Neatline kosong harus menghasilkan peringatan.
- Tinjau batas 4 MiB per stream untuk file kecil, reset `decodedTotal` saat rekonstruksi, dan cek ulang `/Encrypt` setelah rebuild.

## Sebelum rilis (T4)
- Ikon launcher.
- Layar lisensi open source: MapLibre BSD-2, OkHttp, AndroidX, GeographicLib, atribusi EPSG, dan NOTICE yang lengkap.

## Keputusan yang diambil selama eksekusi T1
| ID | Keputusan | Risiko bila salah |
|---|---|---|
| R1 | `git init` dilewati karena repo sudah dibuat. `.gitignore` mempertahankan `.superpowers/` | Tidak ada |
| R2 | Tes locale memulihkan `Locale` default di `finally` | Tidak ada |
| R3 | `MainScreenTest` memakai `@Config(application = Application::class)` supaya Robolectric tidak memuat native MapLibre | Tidak ada |
| R4 | compileSdk/minSdk/targetSdk dipindah ke `libs.versions.toml` | Sepele |
| R5 | Uji emulator GDAL diganti build native linux-x86_64 + tes JVM, ditambah pengukuran ukuran cross-compile | Masalah JNI di Android baru muncul di T2 (gerbang pertama) |
| R6 | Parser GeoPDF diuji di JVM. Pengukuran PdfRenderer di perangkat diganti batas memori analitik dan menjadi gerbang T3 | Masalah kinerja render baru muncul di T3 |
| R7 | Frame georef yang rusak dilewati dengan peringatan, bukan gagal total | Georef parsial diam-diam, kalau T3 tidak menampilkan peringatan |
| R8 | Perbaikan NaN pada DMS, siklus hidup MapView, dan edge-to-edge dikerjakan di T1, tidak ditunda ke T2 | Tidak ada |
| R9 | Daftar tindak lanjut ini di-commit sebelum workspace eksekusi dihapus | Tidak ada |
