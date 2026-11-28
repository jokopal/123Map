# T2d: Basemap offline, overlay, panel layer

Tanggal: 2026-11-28. Sumber: PRD M-02, M-03, M-04, M-06 dan keputusan D-4. Ini tahap terakhir T2.

## Tujuan
Peta tetap berguna tanpa internet. Pengguna bisa:
- memilih basemap online, termasuk menambah sumber XYZ/WMS/WMTS sendiri;
- mengunduh area sebagai MBTiles;
- mengimpor MBTiles/PMTiles;
- menumpuk overlay raster dengan transparansi;
- mengatur semuanya dari panel layer.

## Keputusan

### Mesin
- **Dibaca langsung oleh MapLibre Native 11.13.5.** Dukungan `mbtiles://` dan `pmtiles://` sudah diverifikasi di `.so` (`MBTilesFileSource`, `PMTilesFileSource`), jadi tidak perlu server tile lokal atau pembaca buatan sendiri.
- **Path absolut:** MapLibre menuntutnya, sehingga file impor disalin ke `filesDir/maps/`.

### Jenis sumber
| Jenis | Cara | Catatan |
|---|---|---|
| OSM standar | Raster XYZ bawaan | Hanya untuk tampilan. **Unduh area dari `tile.openstreetmap.org` ditolak**, sesuai kebijakan pemakaian OSM (D-4). |
| XYZ pengguna | Template `{z}/{x}/{y}`, boleh juga `{s}` atau `{-y}` (TMS) | Bisa diunduh, atas tanggung jawab pengguna terhadap lisensi sumbernya. |
| WMS pengguna | URL GetMap dengan `{bbox-epsg-3857}` | MapLibre mengganti `{bbox-epsg-3857}` sendiri. 123Map menambahkan parameter standar bila belum ada. |
| WMTS pengguna | Template REST/KVP dengan `{TileMatrix}`, `{TileRow}`, `{TileCol}` | Untuk GoogleMapsCompatible, placeholder diubah menjadi `{z}`, `{y}`, `{x}`. Matrix set lain di luar cakupan R1. |
| MBTiles/PMTiles impor | `mbtiles:///path` atau `pmtiles://file:///path` | **Raster saja** (png/jpg/webp). Vektor (pbf/MVT) perlu file style dan ditunda ke T3/T4; impornya ditolak dengan pesan yang jelas. |
| Tanpa basemap | Latar polos | Untuk kerja murni offline di atas overlay. |

### Overlay dan panel
- **Overlay:** raster MBTiles/PMTiles, dengan transparansi, visibilitas, dan urutan.
- **GeoTIFF/GeoPDF** baru masuk setelah gerbang perangkat GDAL lulus. Keduanya memakai jalur impor T3 (I-04).
- **Panel layer** dibuka dari tombol Layer di top bar, dan berisi:
  - pilih basemap;
  - daftar overlay: tampil/sembunyi, slider transparansi, naik/turun, zoom ke layer, hapus;
  - tombol impor file, tambah sumber online, dan unduh area.
- **Penerapan ke peta:** perubahan transparansi dan visibilitas diterapkan lewat runtime API, tanpa memuat ulang style. Perubahan susunan sumber membangun ulang style, dengan kamera dan titik posisi dipertahankan.
- **Atribusi** mengikuti basemap aktif dan overlay yang tampil.

### Unduh area
- **Cakupan:** area yang terlihat di layar, rentang zoom dipilih pengguna (default zoom sekarang sampai +3, maksimal 19).
- **Batas:** 30.000 tile per unduhan. Jumlah tile dan perkiraan ukuran ditampilkan sebelum mulai.
- **Penulisan:** hasil ditulis ke MBTiles baru (skema TMS, metadata lengkap), lalu dipasang sebagai basemap offline.
- **Pengambilan:**
  - 4 koneksi paralel, retry dengan jeda;
  - User-Agent 123Map;
  - bisa dibatalkan;
  - bisa dilanjutkan karena tile yang sudah ada dilewati.
- Proses berjalan di scope aplikasi, jadi tetap jalan selama proses hidup. Layanan foreground ditunda ke T4 (pengerasan). Kalau terputus, unduhan bisa dilanjutkan.

### Penyimpanan konfigurasi
- **File:** `filesDir/maps/layers.json`, ditulis atomik (tulis ke file sementara, lalu rename).
- **Cakupan:** global untuk aplikasi. Pengaitan overlay ke proyek (entitas Overlay di PRD) dikerjakan di T3 bersama UI proyek.

## Verifikasi
- **Tes unit:**
  - matematika tile;
  - pembentukan style (OSM, XYZ, TMS, WMS, WMTS, MBTiles, PMTiles, opacity, urutan);
  - parser header PMTiles v3 dan metadata MBTiles;
  - penulis MBTiles;
  - downloader dengan MockWebServer: hasil, lanjutan, batal, retry, penolakan OSM;
  - simpan/muat konfigurasi.
- **Tes Compose:** panel layer.
- **GDAL** (`ogrinfo`/`gdalinfo`) membaca MBTiles hasil unduhan sebagai raster valid.
- **Di HP**, diuji pemilik setelah seluruh T2 selesai: impor MBTiles, unduh area, overlay transparan, mode pesawat.
