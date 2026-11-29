# T5: kebutuhan S

PRD D-2 hanya mendefinisikan T1–T4. T5 adalah **usulan**: kebutuhan berprioritas S, dikerjakan setelah T4 hijau. Semua batasan T4 tetap berlaku (tanpa dependensi baru, clean-room, offline).

| Bagian | Worktree / cabang | Isi |
|---|---|---|
| **CORE** | `123Map-t3` / `t5-core` | titik foto (penyimpanan dan ekspor), DXF, SWMZ, media saat impor SW Maps |
| **MAP** | `123Map-t3c-sw` / `t5-map` | grid koordinat M-08, lokasi tiruan G-07 |
| **UI** | `123Map-t5` / `t5` | stakeout C-10, titik foto C-09, tema U-03/U-04, menyambung CORE dan MAP |

## Kontrak CORE (`core:storage`, `core:io`, `core:model`)
```kotlin
// core:storage, skema 3 → 4 dengan migrasi dan uji
fun ProjectDb.photos(): List<PhotoPoint>                     // terbaru di akhir, tanpa yang dihapus
fun ProjectDb.addPhoto(path: String, remarks: String, vertex: Vertex): PhotoPoint   // path relatif terhadap media/
fun ProjectDb.updatePhoto(uuid: String, remarks: String)
fun ProjectDb.deletePhoto(uuid: String)                      // soft delete; berkas tetap (bisa dipulihkan)
// cadangan/pulihkan/duplikat/salinan bersih ikut membawa foto; rentang waktu memakai waktu vertex

// core:io
ExportOptions(+ includePhotos: Boolean = true)               // tabel titik "Foto"; nama unik bila layer bernama sama
ExportFormat.DXF                                             // R12 ASCII, satu berkas, layer proyek = layer DXF, teks = nama fitur; CRS terproyeksi dari epsg
ExportFormat.SWMZ                                            // E-02; hanya dari format yang dipublikasikan SwMapsLib (BSD-3)
ImportFormat.DXF                                             // POINT, LINE, (LW)POLYLINE, CIRCLE, ARC, TEXT/MTEXT, INSERT satu tingkat; CRS selalu ditanya (CRS_NEEDED + sampel)
ProjectImporter.import(..., media: ...)                      // foto/audio/video dari .swmz masuk media/ proyek; zip tidak dipercaya
```

## Kontrak MAP
```kotlin
// feature:map (murni, tanpa core:geo: fungsi proyeksi disuntikkan)
object MapGrid { fun geoJson(bounds: Bounds, zoom: Double, crs: GridCrs): String }   // garis + label; jarak 1-2-5; kosong bila terlalu luas
interface GridCrs { val geographic: Boolean; fun forward(lat: Double, lon: Double): DoubleArray?; fun inverse(x: Double, y: Double): LatLon? }
MapData(+ grid: String = kosong)                             // digambar di bawah data, di atas peta dasar; label memakai glyph "map"
// gnss:transport
class MockLocationPublisher(context) { fun start(): MockResult; fun publish(p: PositionState); fun stop() }  // MockResult: OK, NOT_ALLOWED (belum dipilih di Opsi Pengembang)
```
`MockLocationPublisher` tidak boleh memberi makan sumber internal sendiri: bila sumber GNSS = internal, fitur ditolak.

## UI
1. **Stakeout** (C-10): target dari fitur, vertex, atau koordinat yang diketik; jarak, azimut, ΔU/ΔT, Δh, panah mengikuti kompas (koreksi deklinasi) atau arah gerak; tanda mata banteng dan getar/bunyi saat dekat; rekam titik di tempat. 2. **Titik foto** (C-09) di roda. 3. **Tema** terang/gelap/kontras (U-03/U-04) dan tombol besar. 4. Setelan grid dan lokasi tiruan. 5. DXF/SWMZ di ekspor dan impor.
