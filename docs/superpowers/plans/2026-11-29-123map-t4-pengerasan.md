# T4: sisa kebutuhan M dan pengerasan

Spec: `docs/superpowers/specs/2026-11-27-123map-design.md` §7 (M yang belum ada), §9.6, §9.8, §12; tindak lanjut T1 "Sebelum rilis (T4)".

**Tentang T5:** PRD D-2 hanya mendefinisikan T1–T4 untuk Rilis 1. T5 tidak ada. Usulan: **T5 = kebutuhan S** (stakeout C-10, titik foto C-09, DXF, grid M-08, mode kontras/gelap U-03/U-04, mock location G-07, ekspor SWMZ E-02, impor media). Aturan D-2 "S dikerjakan hanya bila M stabil" berlaku, jadi T5 dimulai setelah T4 hijau.
**Di luar kemampuan Claude:** beta tertutup ≥ 10 surveyor selama 2 minggu dan uji RTK lapangan (§12 butir 2 dan 4).

| Bagian | Worktree / cabang | Isi |
|---|---|---|
| **CORE** | `123Map-t3` / `t4-core` | `core:geo`, `core:storage`, `core:io` (ekspor): lihat kontrak di bawah |
| **RASTER** | `123Map-t3c-sw` / `t4-raster` | GeoTIFF dan GeoPDF → MBTiles (I-04, M-04), modul `core:raster` |
| **UI** | `123Map-t3c-ui` / `t4-ui` | `app`, `feature:*`, `core:designsystem`: ukur, daftar/cari fitur, gaya layer, pengaturan, dan menyambung CORE/RASTER |

Tanpa dependensi baru. Tiap bagian hanya menyentuh modulnya. Skema basis data hanya boleh diubah CORE (migrasi 2 → 3).

## Kontrak CORE (mengikat)
```kotlin
// core:geo
/** K-02. Tanpa PROJ: daftar yang sama dengan ImportCrs.choices; proyeksi dipindah dari core:io ke core:geo bila perlu (ImportCrs tetap bekerja). */
object Crs {
    data class Def(val epsg: Int, val name: String, val geographic: Boolean)
    val all: List<Def>
    fun byEpsg(epsg: Int): Def?
    fun fromWgs84(epsg: Int, lat: Double, lon: Double): XY?   // null di luar jangkauan; geographic: x = lon, y = lat
    fun toWgs84(epsg: Int, x: Double, y: Double): LatLon?
    fun utmZoneFor(lat: Double, lon: Double): Int              // EPSG 326xx/327xx
    fun wkt(epsg: Int): String                                 // WKT1 untuk .prj dan gpkg_spatial_ref_sys
}
data class XY(val x: Double, val y: Double)
/** K-03: grid int16/float dengan interpolasi bilinear; menangani wrap bujur dan kutub. */
class GeoidGrid { fun undulation(lat: Double, lon: Double): Double?; val name: String; companion object { fun read(file: File): GeoidGrid } } // .gtx dan .pgm (GeographicLib)

// core:storage
data class ProjectSummary(..., val featureCount: Int, val trackCount: Int)                     // P-01
fun ProjectStore.duplicate(uuid: String, newName: String): ProjectSummary                      // P-01: uuid proyek baru, uuid isi tetap, media ikut
fun ProjectStore.restore(zip: File): ProjectSummary                                            // P-07; uuid sudah ada → proyek baru bernama "… (2)". Zip tidak dipercaya: zip-slip, bom zip, skema lebih baru, bukan proyek
fun ProjectDb.projectAttributes(): List<ProjectAttribute>; fun saveProjectAttributes(list: List<ProjectAttribute>)  // P-04
fun ProjectDb.deleteField(layerUuid: String, fieldUuid: String); fun updateField(field: AttributeField)  // ganti nama, pilihan, urutan
fun ProjectDb.setDisplayCrs(epsg: Int)
class TemplateStore(root: File) { list(): List<TemplateSummary>; save(db: ProjectDb, name: String, author: String); create(store: ProjectStore, id: String, projectName: String): ProjectDb; import(file: File): TemplateSummary; export(id: String, dest: File); delete(id: String) }  // P-05; berkas JSON berversi, juga dari .swmt lewat ImportResult yang sudah ada

// core:io
ExportOptions(+ epsg: Int = 4326, + from: Long? = null, + to: Long? = null)                    // E-03: rentang waktu fitur = waktu vertex pertama; track dipotong tidak, disaring utuh
```
KML/KMZ, GPX, dan GeoJSON selalu WGS84 (standar formatnya); `epsg` berlaku untuk SHP, GPKG, CSV. CSV menambah kolom X/Y CRS tujuan dan tetap menyimpan lat/lon. Verifikasi: `scripts/verify-export.sh` (ogrinfo + perbandingan dengan ogr2ogr/cs2cs).

## Kontrak RASTER
```kotlin
// core:raster (modul Android library baru), package app.map123.core.raster
/** Disuntikkan app (memakai Crs milik CORE); RASTER tidak bergantung pada CORE. null = di luar jangkauan. */
interface RasterCrs { fun knows(epsg: Int): Boolean; fun toWgs84(epsg: Int, x: Double, y: Double): LatLon?; fun fromWgs84(epsg: Int, lat: Double, lon: Double): DoubleArray? }
class RasterImporter(private val crs: RasterCrs) {
    fun canRead(file: File): RasterKind?                       // GEOTIFF, GEOPDF; dari isi berkas
    /** Menulis MBTiles raster Web Mercator (png/webp). Bisa dibatalkan; progress 0..1. */
    fun toMbtiles(file: File, name: String, dest: File, options: RasterOptions = RasterOptions(), progress: (Float) -> Unit, cancelled: () -> Boolean): RasterResult
}
data class RasterOptions(val epsg: Int? = null, val page: Int = 0, val maxZoom: Int? = null)
data class RasterResult(val west: Double, val south: Double, val east: Double, val north: Double, val minZoom: Int, val maxZoom: Int, val warnings: List<String>)
class RasterException(val error: RasterError, val detail: String = "") : Exception()           // UNKNOWN_FORMAT, NO_GEOREF, CRS_NEEDED, CRS_UNSUPPORTED, UNSUPPORTED_COMPRESSION, TOO_LARGE, CORRUPT, ENCRYPTED, CANCELLED
```
GeoTIFF: pembaca Kotlin murni (strip/tile, tanpa kompresi/LZW/Deflate/PackBits/JPEG lewat BitmapFactory, 8-bit RGB/RGBA/palet/abu-abu, 16-bit abu-abu diregangkan, overview dipakai, BigTIFF, nodata/alpha → transparan). GeoPDF: parser georeferensi dari spike (`docs/spikes/2026-geopdf.md`, gerbang G1–G5) + `PdfRenderer` per ubin.

## Bagian UI
1. Alat **Jarak** dan **Luas** (C-11). 2. **Cari**/daftar fitur (S07) dengan zoom ke fitur. 3. Gaya layer (P-02): tebal, isi, bentuk titik, grup, urutan, label (M-07). 4. Pengaturan (S15): satuan, format koordinat/CRS (U-02, K-02), geoid (K-03), sisi roda, laporan galat opt-in (U-05). 5. Proyek: hitungan, duplikat, pulihkan, atribut proyek (P-04, S16), template (P-05). 6. Ekspor: CRS dan rentang waktu (E-03). 7. Impor raster. 8. Pengerasan: password NTRIP lewat Keystore, unduhan area sebagai layanan foreground, ikon peluncur, layar lisensi/NOTICE, laporan galat lokal.

U-05 memakai penangkap galat sendiri (tulis ke berkas, tawarkan **Bagikan** saat dibuka lagi) alih-alih ACRA: tanpa dependensi dan tanpa server. Penyimpangan dari §9.8 ini dicatat supaya pemilik bisa membatalkannya.
