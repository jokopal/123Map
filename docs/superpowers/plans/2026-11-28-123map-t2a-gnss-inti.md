# 123Map T2a: GNSS inti (desain singkat + rencana)

- Tanggal: 2026-11-28.
- Status: diputuskan builder atas delegasi pemilik ("lanjutkan"; lihat memori keputusan).
- PRD: G-01 (sebagian: internal + simulator), G-02, G-04 (sebagian), M-01 (tombol lokasi saya), 9.5.

## Mengapa T2 dipecah
T2 di PRD (penyimpanan + peta + GNSS/NTRIP, ±4–6 minggu) terlalu besar untuk satu rencana. Urutannya:

| Bagian | Isi |
|---|---|
| **T2a** (ini) | parser NMEA, simulator, GPS internal HP, strip GNSS hidup, titik posisi di peta, tombol lokasi saya, pilihan sumber GNSS |
| T2b | Bluetooth SPP + USB-OTG serial + klien NTRIP + profil receiver |
| T2c | penyimpanan GeoPackage + model data + backup + uji ketahanan. Gerbang GDAL/PROJ-libtiff dijalankan di sini |
| T2d | basemap offline (MBTiles/PMTiles) + overlay + panel layer |

**Alasan T2a duluan:** paling cepat terasa di HP pemilik, tanpa risiko native, dan menjadi dasar alur titik/track (C-01, C-08).

## Keputusan
- **Modul `gnss/nmea`** (Kotlin murni):
  - `NmeaParser` untuk GGA, RMC, GSA, GSV, GST, semua talker (GP/GN/GL/GA/GB/BD/GQ).
  - Checksum salah → ditolak. Tanpa checksum → diterima (toleran receiver lama).
  - Input rusak tidak pernah melempar exception.
- **Agregasi `NmeaAggregator` → `PositionState`:**
  - fix dari GGA,
  - akurasi H = hypot(σlat, σlon) dari GST, V = σalt,
  - satelit terlihat = jumlah GSV per konstelasi dalam satu epoch (maks per talker, untuk NMEA 4.10 multi-sinyal), difinalkan di GGA berikutnya,
  - usia koreksi dari GGA kolom 13.
- **`SimulatedReceiver`:**
  - Menghasilkan NMEA valid (checksum benar), lalu dilewatkan ke parser yang sama (PRD 9.5: simulator = transport biasa).
  - Skenario 120 s berulang di Bandung: 0–4 s tanpa fix, 5–14 SINGLE, 15–29 RTK FLOAT, 30–119 RTK FIX (lingkaran radius 15 m), lalu "putus" dan mulai lagi.
  - Pemutar ulang log NMEA nyata menyusul ketika pemilik memberi log receiver.
- **Modul `gnss/transport`** (Android):
  - `GnssSource { states: Flow<PositionState>; isExternalReceiver }`.
  - `SimulatorSource` (1 Hz).
  - `InternalGnssSource`: `LocationManager` GPS_PROVIDER + `GnssStatus`.
    - Tanpa Play Services.
    - Dipilih `Location` + `GnssStatus`, bukan NMEA internal HP, karena NMEA internal tidak konsisten antarmerek.
  - Tinggi dari `Location.altitude` = tinggi **ellipsoid** WGS84 (dokumentasi Android). Tinggi MSL hanya bila `hasMslAltitude` (API 34+).
  - Fix internal = SINGLE. Bila lokasi terakhir > 5 s → NONE.
- **Siklus hidup:**
  - Pengumpulan posisi lewat `collectAsStateWithLifecycle`, jadi GPS berhenti saat aplikasi di latar belakang.
  - Rekam di latar (foreground service) masuk alur track (C-08), bukan di T2a.
- **Izin:**
  - `ACCESS_FINE_LOCATION`/`COARSE` diminta saat aplikasi pertama dibuka.
  - Kalau ditolak: strip tetap "Tanpa GNSS". Tombol lokasi saya meminta izin lagi, atau menampilkan pesan.
- **UI:**
  - Menu ⋮ → "Sumber GNSS: GPS internal HP / Simulator (demo RTK)".
  - Titik posisi di peta: lingkaran berwarna sesuai fix dengan halo putih.
  - Tombol lokasi saya memusatkan peta ke posisi (zoom ≥ 17). Kalau belum ada posisi: pesan "Menunggu posisi GNSS…".
  - Ikon receiver menyala untuk sumber eksternal (simulator dihitung eksternal). NTRIP tetap mati sampai T2b.

## Tugas
1. **`gnss/nmea`:**
   - parser + checksum,
   - koordinat (hemisfer, menit ≥ 60 ditolak, rentang),
   - aggregator + simulator.
   - Tes:
     - contoh GGA klasik `$GPGGA,123519,4807.038,N,…*47` → 48.1173, 11.51667,
     - checksum salah → null,
     - S/W negatif,
     - fuzz 5.000 string acak tanpa exception,
     - simulator epoch 39 + 40 → RTK FIX, ΔH 0.012, ΔV 0.020, 22 dipakai, 23 terlihat,
     - fase 2 → NONE tanpa posisi, 10 → SINGLE, 20 → FLOAT, 122 → NONE,
     - posisi ≤ 20 m dari pusat.
2. **`gnss/transport`:**
   - `SimulatorSource` (tes: 3 emisi pertama berurutan NONE),
   - `InternalGnssSource` + `PositionState.withLocation` (tes Robolectric: akurasi H/V, kecepatan, tinggi ellipsoid).
3. **`feature:map`:** `MapCommands.showPosition/hidePosition/centerOn`, sumber GeoJSON + 2 circle layer.
4. **`designsystem`/`app`:**
   - slot menu di `MapTopBar`, menu sumber GNSS, aksi lokasi saya, izin, wiring strip, string en/id.
   - Tes: menu memilih simulator memanggil callback, lokasi saya memanggil aksi.
5. **Verifikasi:**
   - `./gradlew test lint assembleDebug` hijau.
   - Pemilik cek di HP:
     - strip berubah saat GPS dapat sinyal di luar ruangan,
     - simulator menampilkan urutan Tanpa GNSS → TUNGGAL → RTK FLOAT → RTK FIX,
     - lokasi saya memusatkan peta.

## Review focus
- **Izin dicabut saat aplikasi berjalan.** `requestLocationUpdates` melempar `SecurityException`. Ditangkap: flow memancarkan state kosong, tidak crash.
- **HP tanpa provider GPS** (sebagian tablet/emulator). Ditangani dengan `isProviderEnabled` + try/catch.
- **`LocationListener` di Android 8–10.** Semua metode wajib di-override (default method baru ada di API 30). Kalau tidak, muncul `AbstractMethodError`.
- **Ganti sumber cepat berulang.** Flow lama dibatalkan oleh `remember(source)`, sehingga listener dilepas di `awaitClose`.
