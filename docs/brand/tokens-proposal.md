# Usulan token warna 123Map

Tanggal: 2026-11-28. Sumber: `docs/brand/2026-11-28-123map-brand.md`.

Usulan ini memetakan palet brand baru ke nama token yang sudah ada di
`core/designsystem/src/main/kotlin/app/map123/core/designsystem/Tokens.kt`.
**Belum ada kode yang diubah.** Warna fix GNSS tidak berubah.

## 1. Token yang sudah ada

| Token | Sekarang | Usulan terang | Usulan gelap | Catatan |
|---|---|---|---|---|
| `primary` | `#00695C` | `#4A1F5E` | `#D7BCE8` | Ungu Terung. Di tema gelap, peran Material `primary` jadi lila terang. |
| `onPrimary` | `#FFFFFF` | `#FFFFFF` | `#2E1240` | 12,74:1 (terang), 9,59:1 (gelap) |
| `surface` | `#FFFFFF` | `#FFFFFF` | `#17141A` | |
| `onSurface` | `#1F2328` | `#1E1A22` | `#ECE6F0` | 17,13:1 / 14,89:1. Juga dipakai sebagai teks label badge FLOAT (7,56:1 di atas `#E0A100`). |
| `stripSurface` | `#F6F6F4` | `#F7F4F9` | `#221E26` | Hampir netral supaya warna fix tetap terbaca asli. |
| `stripDivider` | `#C9C9C4` | `#CEC5D5` | `#4A4350` | Dekoratif (1,53:1 / 1,72:1). Tidak membawa informasi. |
| `mapControlSurface` | `#FFFFFF` | `#FFFFFF` | `#2A2530` | Ikon di atasnya pakai `onSurface` (17,13:1 / 12,20:1). |

## 2. Token baru yang diperlukan

| Token | Terang | Gelap | Untuk apa |
|---|---|---|---|
| `topBar` | `#4A1F5E` | `#2A1236` | Latar top bar. Dipisah dari `primary` karena di tema gelap `primary` jadi lila terang, sedangkan top bar tetap gelap. `MapTopBar` sekarang memakai `Tokens.primary` sebagai latar. |
| `onTopBar` | `#FFFFFF` | `#FFFFFF` | Judul (12,74:1 / 16,96:1). Subjudul alpha 0,85 tetap 9,58:1 / 12,40:1. |
| `primaryContainer` | `#EFE4F6` | `#3D1A4E` | Chip terpilih, latar tombol tonal, sel "patok" di daftar titik. |
| `onPrimaryContainer` | `#2E1240` | `#EFE4F6` | 13,39:1 / 11,74:1 |
| `secondary` | `#D7BCE8` | `#E2CFEE` | Lila. Aksen tonal, angka patok di atas latar ungu, garis poligon di tema gelap. |
| `onSecondary` | `#2E1240` | `#2E1240` | 9,59:1 / 11,27:1 |
| `onSurfaceVariant` | `#5C5463` | `#BDB3C4` | Teks sekunder (7,23:1 / 9,04:1). |
| `outline` | `#7A7182` | `#958C9C` | Batas komponen yang wajib terlihat (4,65:1 / 5,65:1, lolos 3:1). |
| `mapControlOutline` | `#D4CCDA` | `#4A4350` | Garis tipis tombol peta, dekoratif. Tombol dibedakan dari peta lewat bayangan + permukaan putih. |
| `trackLine` | `#4A1F5E` | `#D7BCE8` | Garis track/poligon di peta. |
| `trackCasing` | `#FFFFFF` | `#2A1236` | Halo 2 dp di kiri-kanan `trackLine`, pola yang sama dengan `ScaleBarView` (tinta + halo putih). 12,74:1 / 9,89:1. |
| `stationFill` | `#FFFFFF` | `#FFFFFF` | Isi lingkaran titik patok bernomor di peta. |
| `stationRing` | `#4A1F5E` | `#4A1F5E` | Cincin + angka titik patok bernomor (font mono). |

## 3. Warna fix (tidak berubah)

| Token | Nilai | Label di atasnya |
|---|---|---|
| `fixRtk` | `#1B873F` | putih, 4,58:1 |
| `fixFloat` | `#E0A100` | `onSurface` `#1E1A22`, 7,56:1 |
| `fixDgps` | `#1F6FEB` | putih, 4,63:1 |
| `fixSingle` | `#D1242F` | putih, 5,24:1 |
| `fixNone` | `#6E7781` | putih, 4,55:1 |

Jarak warna brand ke warna fix (CIEDE2000, normal / terkecil di antara simulasi
deuteranopia, protanopia, tritanopia; di atas ~20 jelas berbeda):

| Brand | RTK FIX | FLOAT | DGPS | SINGLE | NONE |
|---|---|---|---|---|---|
| `#4A1F5E` primary | 51,2 / 43,3 | 72,1 / 49,3 | 32,8 / 24,4 | 37,4 / 34,3 | 29,0 / 25,7 |
| `#2A1236` topBar gelap | 50,9 / 43,0 | 71,4 / 55,3 | 38,3 / 32,4 | 40,2 / 37,5 | 35,1 / 30,5 |
| `#D7BCE8` secondary | 47,4 / 41,8 | 47,4 / 19,8 | 34,6 / 25,5 | 42,1 / 38,0 | 30,2 / 25,7 |
| `#00695C` teal lama (pembanding) | **18,4 / 9,2** | 48,5 / 34,7 | 36,7 / 16,9 | 57,4 / **13,1** | 23,2 / 11,3 |

Teal placeholder lama hanya 18,4 dari hijau RTK FIX pada penglihatan normal dan
9,2 pada tritanopia. Itu alasan utama penggantiannya.

## 4. Bentuk kode yang diusulkan

Nama lama tetap ada supaya pemanggil (`MapTopBar`, `GnssStatusBar`,
`MapControlButton`, `ScaleBarView`) tidak rusak. Engineer yang mengerjakan kode
memutuskan kapan menerapkannya.

```kotlin
/** Design tokens, light scheme. Fix colours are semantic and must not change with the brand. */
object Tokens {
    const val primary: Long = 0xFF4A1F5E
    const val onPrimary: Long = 0xFFFFFFFF
    const val surface: Long = 0xFFFFFFFF
    const val onSurface: Long = 0xFF1E1A22
    const val stripSurface: Long = 0xFFF7F4F9
    const val stripDivider: Long = 0xFFCEC5D5
    const val mapControlSurface: Long = 0xFFFFFFFF

    // New
    const val topBar: Long = 0xFF4A1F5E
    const val onTopBar: Long = 0xFFFFFFFF
    const val primaryContainer: Long = 0xFFEFE4F6
    const val onPrimaryContainer: Long = 0xFF2E1240
    const val secondary: Long = 0xFFD7BCE8
    const val onSecondary: Long = 0xFF2E1240
    const val onSurfaceVariant: Long = 0xFF5C5463
    const val outline: Long = 0xFF7A7182
    const val mapControlOutline: Long = 0xFFD4CCDA
    const val trackLine: Long = 0xFF4A1F5E
    const val trackCasing: Long = 0xFFFFFFFF
    const val stationFill: Long = 0xFFFFFFFF
    const val stationRing: Long = 0xFF4A1F5E

    // Unchanged
    const val fixRtk: Long = 0xFF1B873F
    const val fixFloat: Long = 0xFFE0A100
    const val fixDgps: Long = 0xFF1F6FEB
    const val fixSingle: Long = 0xFFD1242F
    const val fixNone: Long = 0xFF6E7781
}

/** Dark scheme. Same names; fix colours are shared with [Tokens]. */
object TokensDark {
    const val primary: Long = 0xFFD7BCE8
    const val onPrimary: Long = 0xFF2E1240
    const val surface: Long = 0xFF17141A
    const val onSurface: Long = 0xFFECE6F0
    const val stripSurface: Long = 0xFF221E26
    const val stripDivider: Long = 0xFF4A4350
    const val mapControlSurface: Long = 0xFF2A2530

    const val topBar: Long = 0xFF2A1236
    const val onTopBar: Long = 0xFFFFFFFF
    const val primaryContainer: Long = 0xFF3D1A4E
    const val onPrimaryContainer: Long = 0xFFEFE4F6
    const val secondary: Long = 0xFFE2CFEE
    const val onSecondary: Long = 0xFF2E1240
    const val onSurfaceVariant: Long = 0xFFBDB3C4
    const val outline: Long = 0xFF958C9C
    const val mapControlOutline: Long = 0xFF4A4350
    const val trackLine: Long = 0xFFD7BCE8
    const val trackCasing: Long = 0xFF2A1236
    const val stationFill: Long = 0xFFFFFFFF
    const val stationRing: Long = 0xFF4A1F5E
}
```

Langkah penerapan yang disarankan (untuk engineer, bukan bagian dokumen ini):

1. `MapTopBar`: latar `Tokens.topBar`, konten `Tokens.onTopBar`; ganti ikon
   `Icons.Outlined.Map` dengan tanda 123Map (VectorDrawable dari
   `docs/brand/assets/ic_launcher_monochrome.svg`, tint `onTopBar`).
2. `MapTheme`: tambah `darkColorScheme(...)` dari `TokensDark`.
3. Tipografi: bundel Atkinson Hyperlegible Next (UI) dan Atkinson Hyperlegible
   Mono (koordinat, akurasi, jumlah satelit) di `res/font/`. Lihat dokumen brand §5.
4. Ikon launcher: konversi SVG di `docs/brand/assets/` ke
   `mipmap-anydpi-v26/ic_launcher.xml` (foreground, background, monochrome).
