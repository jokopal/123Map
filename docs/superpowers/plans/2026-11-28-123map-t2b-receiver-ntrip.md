# 123Map T2b: Receiver Bluetooth + NTRIP (desain singkat + rencana)

- Tanggal: 2026-11-28. Status: diputuskan builder atas delegasi pemilik ("lanjutkan").
- Merek receiver pemilik belum diketahui, jadi T2b dibangun generik.
- PRD: G-01 (Bluetooth SPP), G-03 (NTRIP v1/v2), G-04 (status NTRIP), G-09 (sebagian: ingat receiver dan profil NTRIP terakhir, sambung ulang otomatis), K-05 (profil menyimpan frame/epoch).

## Keputusan
- **Modul `gnss/ntrip`** (Kotlin murni + coroutines):
  - **`NtripClient`** memakai socket mentah:
    - v2: HTTP/1.1, `Ntrip-Version: Ntrip/2.0`, mendukung chunked.
    - v1: HTTP/1.0, mengenali `ICY 200 OK`.
    - Header dibaca byte per byte supaya data RTCM biner tidak ikut terbaca.
    - Kegagalan dibedakan: `401` (login salah), `SOURCETABLE 200 OK` (mountpoint tidak ada), dan stream yang terputus.
  - **GGA dikirim ke caster** setiap 10 s (dibutuhkan VRS) dari posisi terakhir, ditulis oleh `NmeaWriter.gga`.
  - **`statusWithRetry`** menyambung ulang dengan backoff 2–60 s dan memancarkan `NtripStatus` (Connecting / Connected(bytes) / Error).
  - **Sourcetable** di-parse menjadi daftar mountpoint.
- **`BluetoothGnssSource`** (RFCOMM SPP `00001101-…`):
  - Membaca baris NMEA (toleran terhadap byte biner yang bercampur) dan menulis RTCM ke receiver.
  - Bila terputus: sambung ulang otomatis (backoff), strip kembali "Tanpa GNSS".
  - Izin `BLUETOOTH_CONNECT` (Android 12+).
- **Simulator** menerima koreksi tanpa memakainya, sehingga alur NTRIP bisa diuji tanpa receiver.
- **`GnssViewModel`:**
  - Koneksi bertahan saat layar diputar, dan berhenti 5 s setelah aplikasi ke latar belakang (`WhileSubscribed`).
  - Rekam latar dengan foreground service menyusul bersama track (C-08).
- **Profil tersimpan di SharedPreferences privat:** sumber terakhir, alamat receiver, dan profil NTRIP.
  - Password NTRIP disimpan sebagai teks di penyimpanan privat aplikasi. Enkripsi (Keystore) dicatat sebagai tindak lanjut T4.
- **Ikon receiver** menyala hanya bila data NMEA benar-benar mengalir. **Ikon NTRIP** menyala saat koreksi diterima.
- **Fix pertama:** peta otomatis memusat ke posisi sekali per sumber.

## Ditunda (T2b-2)
- USB-OTG serial (usb-serial-for-android, MIT).
- BLE.
- TCP.
- Usia koreksi di strip.
- Layar detail GNSS / skyplot (G-05).

## Tes
- NTRIP terhadap caster tiruan (ServerSocket lokal):
  - v1 ICY: byte diterima dan GGA sampai ke caster,
  - v2 chunked,
  - 401 dan mountpoint salah dikenali,
  - stream putus menghasilkan Error lalu menyambung ulang.
- Sourcetable parse.
- `NmeaWriter.gga` → parser round-trip.
- Pembaca baris NMEA dengan sampah biner.
- Dialog NTRIP menghasilkan `NtripConfig` yang benar.
