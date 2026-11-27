# 123Map Layout Layar Utama: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Layar utama 123Map tertata seperti pola SW Maps:
- bar atas,
- strip GNSS,
- tombol peta melayang,
- skala jarak,
- tombol ✎,
- zoom dan kompas berfungsi,
- peta terbuka di Indonesia.

**Architecture:**
- Komponen UI generik ada di `core:designsystem`.
- Perhitungan skala (Kotlin murni) ada di `core:geo`.
- Jembatan Compose ↔ MapLibre (`MapCommands`, `CameraInfo`) ada di `feature:map`.
- `app` merakit semuanya di `MainScreen`.

**Tech Stack:** Kotlin, Jetpack Compose Material 3, material-icons-extended, MapLibre 11.13.5, JUnit 4, Robolectric 4.16.

**Spec:** `docs/superpowers/specs/2026-11-27-123map-main-layout-design.md` (mengubah PRD 8.1 di `docs/superpowers/specs/2026-11-27-123map-design.md`)

## Global Constraints
- Root `D:\13. KODE_PROYEK_TEKNIK\123Map`. Gradle hanya lewat `docker compose run --rm build ./gradlew <args>`. Path mengandung spasi.
- Versi hanya di `gradle/libs.versions.toml`. SDK diambil dari catalog: minSdk 26, compile/target 36.
- GPL-3.0. Tanpa Google Play Services, Firebase, atau aset proprietary. Ikon hanya dari Material Symbols (`androidx.compose.material:material-icons-extended`, BOM-managed).
- Clean-room: tidak ada nama, logo, warna, atau teks SW Maps di kode maupun aset.
- Semua teks UI dan contentDescription di `values/` (en) dan `values-in/` (id). Tidak ada string UI hardcode di Kotlin.
- Target sentuh ≥ 48dp. Kontras teks ≥ 4.5:1.
- Robolectric memakai `sdk=35` (robolectric.properties). Tes `app` memakai `@Config(application = android.app.Application::class)`.
- Commit per task. Pesan commit diakhiri `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus
1. **Overlay saling tumpuk** di layar kecil (360×640 dp) atau landscape: tombol kanan bawah, skala, dan atribusi tidak boleh menutupi satu sama lain. Dicek manual di HP pada Task 4 Step 5, plus tes yang memastikan semua tombol ada dan bisa diklik.
2. **Kamera belum siap** (`MapCommands` masih null sebelum `getMapAsync` selesai). Ketukan zoom saat itu tidak boleh crash. Diuji di Task 4: `MainScreen` dengan aksi no-op.
3. **Skala dengan input aneh** (metersPerPixel 0, negatif, NaN, sangat besar). Hasilnya `null` atau nilai wajar, tidak crash. Diuji di Task 1.
4. **Akurasi tepat di batas 1 m** dan nilai null. Format benar dan tidak ada "null m". Diuji di Task 2.
5. **Ketukan berulang tombol "segera hadir"** tidak menumpuk snackbar tanpa batas. Snackbar sebelumnya diganti. Diuji di Task 4.

---

### Task 1: `core:geo` ScaleBar dan kamera default di style

**Files:**
- Create: `core/geo/src/main/kotlin/app/map123/core/geo/ScaleBar.kt`
- Test: `core/geo/src/test/kotlin/app/map123/core/geo/ScaleBarTest.kt`
- Modify: `feature/map/src/main/kotlin/app/map123/feature/map/BaseMapStyles.kt`
- Modify: `feature/map/src/test/kotlin/app/map123/feature/map/BaseMapStylesTest.kt`

**Interfaces:**
- Produces:
  - `data class ScaleBarSpec(val lengthMeters: Double, val widthPx: Int, val label: String)`
  - `object ScaleBar { fun compute(metersPerPixel: Double, maxWidthPx: Int): ScaleBarSpec? }`
    - Panjang dipilih dari nilai terbesar berbentuk {1,2,5}×10ⁿ (n ≥ −1) yang ≤ `metersPerPixel × maxWidthPx`.
    - `widthPx = round(lengthMeters / metersPerPixel)`.
    - Label memakai `Locale.ROOT`: `< 1000` → `"<x> m"` (desimal hanya bila < 1, misalnya `"0.2 m"`), `≥ 1000` → `"<x/1000> km"` dalam bilangan bulat.
    - Mengembalikan `null` bila `metersPerPixel` tidak finite atau ≤ 0, `maxWidthPx` ≤ 0, atau hasilnya < 0.1 m.
  - `BaseMapStyles.DEFAULT_LAT = -2.5`, `DEFAULT_LON = 118.0`, `DEFAULT_ZOOM = 4.0` (const). Root style JSON mendapat `"center": [118.0, -2.5]` dan `"zoom": 4.0`.

- [ ] **Step 1: Test gagal**
```kotlin
class ScaleBarTest {
    @Test fun twoKm() = assertEquals(ScaleBarSpec(2000.0, 200, "2 km"), ScaleBar.compute(10.0, 200))
    @Test fun twoHundredMeters() = assertEquals(ScaleBarSpec(200.0, 61, "200 m"), ScaleBar.compute(3.3, 120))
    @Test fun thousandKm() = assertEquals("1000 km", ScaleBar.compute(10000.0, 100)!!.label)
    @Test fun subMeter() = assertEquals(ScaleBarSpec(0.2, 50, "0.2 m"), ScaleBar.compute(0.004, 100))
    @Test fun invalidInputsReturnNull() {
        assertNull(ScaleBar.compute(0.0, 100)); assertNull(ScaleBar.compute(-1.0, 100))
        assertNull(ScaleBar.compute(Double.NaN, 100)); assertNull(ScaleBar.compute(Double.POSITIVE_INFINITY, 100))
        assertNull(ScaleBar.compute(10.0, 0)); assertNull(ScaleBar.compute(0.0001, 100))
    }
}
// BaseMapStylesTest tambahan:
@Test fun defaultCameraIsIndonesia() {
    val c = style.getJSONArray("center")
    assertEquals(118.0, c.getDouble(0), 0.0); assertEquals(-2.5, c.getDouble(1), 0.0)
    assertEquals(4.0, style.getDouble("zoom"), 0.0)
}
```
- [ ] **Step 2: Run, pastikan gagal.** `docker compose run --rm build ./gradlew :core:geo:test :feature:map:testDebugUnitTest`. Expected: kompilasi gagal.
- [ ] **Step 3: Implementasikan** sesuai blok Interfaces.
- [ ] **Step 4: Run, pastikan lulus** (perintah yang sama). Expected: BUILD SUCCESSFUL.
- [ ] **Step 5: Commit** `feat(geo,map): scale bar computation and Indonesia default camera`

---

### Task 2: `core:designsystem` komponen layout

**Files:**
- Modify: `gradle/libs.versions.toml` (tambah `androidx-compose-material-icons-extended = { module = "androidx.compose.material:material-icons-extended" }`)
- Modify: `core/designsystem/build.gradle.kts` (dependensi icons-extended dan `implementation(project(":core:geo"))`)
- Modify: `core/designsystem/src/main/kotlin/app/map123/core/designsystem/Tokens.kt` (`primary = 0xFF00695C`, `onPrimary = 0xFFFFFFFF`, tambah `mapControlSurface = 0xFFFFFFFF`)
- Modify: `core/designsystem/src/main/kotlin/app/map123/core/designsystem/GnssStatusBar.kt` (dirombak menjadi strip)
- Create: `core/designsystem/src/main/kotlin/app/map123/core/designsystem/{MapTopBar.kt, MapControlButton.kt, ScaleBarView.kt}`
- Modify: `core/designsystem/src/main/res/values{,-in}/strings.xml`
- Test: `core/designsystem/src/test/kotlin/app/map123/core/designsystem/{GnssStatusBarTest.kt (update), MapComponentsTest.kt}`

**Interfaces:**
- Consumes: `FixQuality` (core:model), `ScaleBarSpec` (Task 1).
- Produces:
  - `data class GnssBadgeState(val fix: FixQuality, val accuracyH: Double?, val accuracyV: Double?, val satellites: Int?, val satellitesInView: Int? = null, val receiverConnected: Boolean = false, val ntripConnected: Boolean = false)`. Field lama tidak berubah.
  - `@Composable fun GnssStatusBar(state: GnssBadgeState, onClick: () -> Unit, modifier: Modifier = Modifier)`. Bentuknya strip 4 sel dipisah garis vertikal, `testTag("gnss_status_bar")`, tinggi minimal 56dp:
    - sel 1: ikon receiver (`Icons.Outlined.SettingsInputAntenna`), dengan cd `gnss_cd_receiver_on` atau `gnss_cd_receiver_off`,
    - sel 2: ikon NTRIP (`Icons.Outlined.Cloud` atau `CloudOff`), dengan cd `gnss_cd_ntrip_on` atau `gnss_cd_ntrip_off`,
    - sel 3: ikon satelit (`Icons.Outlined.SatelliteAlt`) ber-tint `fixColor`, teks `"<inView>(<used>)"` (atau `"—"` bila keduanya null; kalau hanya `used` yang ada, tampilkan `"<used>"`), dan badge label fix dengan latar `fixColor` dan teks `onFixColor` (label sama seperti sebelumnya: `gnss_fix_*`/`gnss_none`),
    - sel 4: dua baris `gnss_dh` = "ΔH: %1$s" dan `gnss_dv` = "ΔV: %1$s". Nilainya `"<v> m"`: 3 desimal bila < 1.0, 1 desimal bila ≥ 1.0, atau `"—"` bila null. Semua dengan `Locale.ROOT`.
    - Hapus string `gnss_acc_h`, `gnss_acc_v`, `gnss_sats`.
  - `@Composable fun MapTopBar(title: String, subtitle: String, onLayers: () -> Unit, onRecord: () -> Unit, onMenu: () -> Unit, modifier: Modifier = Modifier)`.
    - Latar `Tokens.primary`, teks dan ikon `onPrimary`. Ikon app di kiri memakai `Icons.Outlined.Map`.
    - Aksi: `Icons.Outlined.Layers` (cd `cd_layers`), `Icons.Outlined.Timeline` + teks kecil "REC" (cd `cd_record_track`), dan `Icons.Default.MoreVert` (cd `cd_menu`).
    - `testTag("map_top_bar")`.
  - `@Composable fun MapControlButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier)`. Kotak 48dp, sudut 12dp, latar `mapControlSurface`, elevasi 3dp, ikon `onSurface`.
  - `@Composable fun ScaleBarView(spec: ScaleBarSpec?, modifier: Modifier = Modifier)`. Bila null tidak menggambar apa-apa. Bila ada, menggambar garis berbentuk ⊔ selebar `spec.widthPx` px dengan label di atasnya. Garis dan teks gelap dengan halo putih supaya terbaca di peta terang maupun satelit. `testTag("scale_bar")`.
  - String baru (en / in):

    | key | en | in |
    |---|---|---|
    | `gnss_cd_receiver_on` | "Receiver connected" | "Receiver tersambung" |
    | `gnss_cd_receiver_off` | "No receiver" | "Receiver tidak tersambung" |
    | `gnss_cd_ntrip_on` | "NTRIP connected" | "NTRIP tersambung" |
    | `gnss_cd_ntrip_off` | "NTRIP off" | "NTRIP mati" |
    | `gnss_dh` | "ΔH: %1$s" | "ΔH: %1$s" |
    | `gnss_dv` | "ΔV: %1$s" | "ΔV: %1$s" |
    | `cd_layers` | "Layers" | "Layer" |
    | `cd_record_track` | "Record track" | "Rekam track" |
    | `cd_menu` | "Menu" | "Menu" |

- [ ] **Step 1: Test gagal.** Perbarui `GnssStatusBarTest` dan buat `MapComponentsTest`:
```kotlin
// GnssStatusBarTest (ganti tes lama showsRtkFix… dan showsNoGnss…)
@Test fun noGnssShowsDashes() { set(GnssBadgeState(FixQuality.NONE, null, null, null))
    rule.onNodeWithText("No GNSS").assertIsDisplayed()
    rule.onNodeWithText("ΔH: —").assertIsDisplayed(); rule.onNodeWithText("ΔV: —").assertIsDisplayed()
    rule.onNodeWithContentDescription("No receiver").assertExists(); rule.onNodeWithContentDescription("NTRIP off").assertExists() }
@Test fun rtkFixShowsCentimetres() { set(GnssBadgeState(FixQuality.RTK_FIX, 0.012, 0.02, 28, 33, true, true))
    rule.onNodeWithText("RTK FIX").assertIsDisplayed(); rule.onNodeWithText("33(28)").assertIsDisplayed()
    rule.onNodeWithText("ΔH: 0.012 m").assertIsDisplayed(); rule.onNodeWithText("ΔV: 0.020 m").assertIsDisplayed()
    rule.onNodeWithContentDescription("Receiver connected").assertExists() }
@Test fun singleShowsDecimetres() { set(GnssBadgeState(FixQuality.SINGLE, 3.84, 1.0, null, null))
    rule.onNodeWithText("ΔH: 3.8 m").assertIsDisplayed(); rule.onNodeWithText("ΔV: 1.0 m").assertIsDisplayed()
    rule.onNodeWithText("—").assertIsDisplayed() }
// pertahankan: indonesianLabels ("Tanpa GNSS"), fixColorMapping, labelContrastMeetsWcagAa
// MapComponentsTest
@Test fun topBarShowsTitleSubtitleAndActions() { /* MapTopBar("123Map","No project",…) */
    rule.onNodeWithText("123Map").assertIsDisplayed(); rule.onNodeWithText("No project").assertIsDisplayed()
    rule.onNodeWithContentDescription("Layers").assertHasClickAction()
    rule.onNodeWithContentDescription("Record track").assertHasClickAction()
    rule.onNodeWithContentDescription("Menu").assertHasClickAction() }
@Test fun controlButtonClicks() { var n = 0 /* MapControlButton(Icons.Outlined.Add,"Zoom in",{ n++ }) */
    rule.onNodeWithContentDescription("Zoom in").performClick(); assertEquals(1, n) }
@Test fun scaleBarShowsLabelAndHidesWhenNull() { /* ScaleBarView(ScaleBarSpec(1000.0, 120, "1 km")) */
    rule.onNodeWithText("1 km").assertIsDisplayed()
    /* lalu ScaleBarView(null) */ rule.onNodeWithTag("scale_bar").assertDoesNotExist() }
```
- [ ] **Step 2: Run, pastikan gagal.** `docker compose run --rm build ./gradlew :core:designsystem:testDebugUnitTest`
- [ ] **Step 3: Implementasikan** sesuai Interfaces. Pertahankan `fixColor`/`onFixColor` dan tes kontrasnya.
- [ ] **Step 4: Run, pastikan lulus.**
- [ ] **Step 5: Commit** `feat(designsystem): SW-Maps-style top bar, GNSS strip, map controls, scale bar`

---

### Task 3: `feature:map` MapCommands dan CameraInfo

**Files:**
- Create: `feature/map/src/main/kotlin/app/map123/feature/map/MapCommands.kt`
- Modify: `feature/map/src/main/kotlin/app/map123/feature/map/MapScreen.kt`
- Test: `feature/map/src/test/kotlin/app/map123/feature/map/CameraMathTest.kt`

**Interfaces:**
- Consumes: `BaseMapStyles.DEFAULT_*` (Task 1).
- Produces:
  - `interface MapCommands { fun zoomIn(); fun zoomOut(); fun resetNorth(); fun flyTo(lat: Double, lon: Double, zoom: Double) }`
  - `data class CameraInfo(val latitude: Double, val zoom: Double, val bearing: Double, val metersPerPixel: Double)`
  - `internal fun metersPerPixel(latitude: Double, zoom: Double, tileSize: Double = 512.0): Double = 40075016.686 * cos(lat rad) / (tileSize * 2^zoom)`. Ini fungsi murni untuk tes. Di produksi lebih baik memakai `map.projection.getMetersPerPixelAtLatitude(lat)`, sedangkan fungsi ini menjadi fallback.
  - `@Composable fun MapScreen(modifier: Modifier = Modifier, onReady: (MapCommands) -> Unit = {}, onCameraChanged: (CameraInfo) -> Unit = {})`:
    - Di `getMapAsync`, `setStyle(...) { style -> }` dan di callback-nya terapkan kamera default (`DEFAULT_LAT/LON/ZOOM`). Ini memperbaiki bug peta terbuka dalam tampilan dunia.
    - Matikan logo: `map.uiSettings.isLogoEnabled = false`. Atribusi (i) tetap aktif, posisi kiri bawah dengan margin yang tidak tertutup teks OSM. Matikan juga kompas bawaan (`isCompassEnabled = false`), karena tombol utara ada di overlay.
    - Panggil `onReady(MapLibreMapCommands(map))`. Implementasi privatnya: `animateCamera(CameraUpdateFactory.zoomIn()/zoomOut())`, reset bearing ke 0 dengan animasi, dan `flyTo` lewat `newLatLngZoom`.
    - `addOnCameraMoveListener` dan `addOnCameraIdleListener` memanggil `onCameraChanged(CameraInfo(...))`. Panggil juga sekali setelah kamera default diterapkan.
    - Teks atribusi OSM (`MapAttribution`) tetap di kiri bawah.

- [ ] **Step 1: Test gagal**
```kotlin
class CameraMathTest {
    @Test fun equatorZoom0() = assertEquals(40075016.686 / 512, metersPerPixel(0.0, 0.0), 1e-6)
    @Test fun halvesPerZoom() = assertEquals(metersPerPixel(-2.5, 4.0) / 2, metersPerPixel(-2.5, 5.0), 1e-9)
    @Test fun cosLatitude() = assertEquals(metersPerPixel(0.0, 10.0) * 0.5, metersPerPixel(60.0, 10.0), 1e-6)
}
```
- [ ] **Step 2: Run, pastikan gagal.** `docker compose run --rm build ./gradlew :feature:map:testDebugUnitTest`
- [ ] **Step 3: Implementasikan** sesuai Interfaces.
- [ ] **Step 4: Run, pastikan lulus**, ditambah `./gradlew assembleDebug`.
- [ ] **Step 5: Commit** `feat(map): map commands, camera info, default camera fix`

---

### Task 4: `app` merakit MainScreen dan memperbarui PRD 8.1

**Files:**
- Modify: `app/src/main/kotlin/app/map123/MainScreen.kt`, `MainActivity.kt`, `app/build.gradle.kts` (dependensi `:core:geo` dan icons-extended)
- Modify: `app/src/main/res/values{,-in}/strings.xml`
- Modify: `app/src/test/kotlin/app/map123/MainScreenTest.kt`
- Modify: `docs/superpowers/specs/2026-11-27-123map-design.md` (sketsa 8.1 diganti dengan sketsa dari spec layout, dan catatan bahwa bar bawah diganti ✎)

**Interfaces:**
- Consumes: semua komponen Task 2, `ScaleBarSpec`/`ScaleBar` (Task 1), `MapCommands`/`CameraInfo`/`MapScreen` (Task 3).
- Produces:
  - `data class MapActions(val zoomIn: () -> Unit = {}, val zoomOut: () -> Unit = {}, val resetNorth: () -> Unit = {}, val zoomToData: () -> Unit = {})`
  - `@Composable fun MainScreen(gnss: GnssBadgeState, scale: ScaleBarSpec?, actions: MapActions, mapContent: @Composable () -> Unit)`. Tata letaknya mengikuti spec layout:
    - `Column`: `MapTopBar` (title `app_name`, subtitle `no_project`), `GnssStatusBar`, lalu `Box(weight 1)` berisi `mapContent` dan overlay.
    - Kolom kiri atas: `cd_my_location`, `cd_search`, `cd_geo_photo`.
    - Kiri bawah: `cd_measure_distance`, `cd_measure_area`, dan `ScaleBarView` di sebelah kanannya.
    - Kanan bawah: FAB ✎ (`cd_edit`, warna `Tokens.primary`, 56dp) di atas baris `[↻ cd_north] [⛶ cd_zoom_data] [− cd_zoom_out]`, dengan `[+ cd_zoom_in]` di atas `[−]`.
    - Tombol yang belum berfungsi (lokasi saya, cari, foto, ukur jarak, ukur luas, ✎, layer, REC, menu) memanggil snackbar `coming_soon`. Snackbar sebelumnya di-dismiss dulu sebelum menampilkan yang baru (Review Focus 5).
    - Seluruh layar tetap memakai `windowInsetsPadding(WindowInsets.safeDrawing)`. Bar atas mengisi area status bar dengan warna primary, sedangkan kontennya tetap di bawah inset.
  - `MainActivity` menyimpan `MapCommands?` dan `CameraInfo?` di `remember { mutableStateOf }`:
    - `scale = camera?.let { ScaleBar.compute(it.metersPerPixel / density, maxWidthPx = (100.dp in px)) }`. Perhatikan satuannya: `metersPerPixel` MapLibre per pixel layar.
    - `MapActions` meneruskan ke `commands?.…`. Kalau `commands` masih null, ketukan diabaikan (Review Focus 2).
    - `zoomToData` memanggil `flyTo(DEFAULT_LAT, DEFAULT_LON, DEFAULT_ZOOM)`.
  - Hapus string `action_add_point`, `action_average`, `action_track`, `no_active_layer`. String baru (en / in):

    | key | en | in |
    |---|---|---|
    | `no_project` | "No project" | "Belum ada proyek" |
    | `cd_my_location` | "My location" | "Lokasi saya" |
    | `cd_search` | "Search" | "Cari" |
    | `cd_geo_photo` | "Geotagged photo" | "Foto berlokasi" |
    | `cd_measure_distance` | "Measure distance" | "Ukur jarak" |
    | `cd_measure_area` | "Measure area" | "Ukur luas" |
    | `cd_edit` | "Record / edit" | "Rekam / edit" |
    | `cd_zoom_in` | "Zoom in" | "Perbesar" |
    | `cd_zoom_out` | "Zoom out" | "Perkecil" |
    | `cd_north` | "Reset north" | "Arahkan ke utara" |
    | `cd_zoom_data` | "Zoom to data" | "Ke data" |
    | `coming_soon` | "Coming in a later stage" | "Tersedia di tahap berikutnya" |

- [ ] **Step 1: Test gagal.** `MainScreenTest` (tetap `@Config(application = Application::class)`):
```kotlin
private fun set(actions: MapActions = MapActions()) = rule.setContent { MapTheme {
    MainScreen(GnssBadgeState(FixQuality.NONE, null, null, null), ScaleBarSpec(1000.0, 120, "1 km"), actions) { Box(Modifier.testTag("map_slot")) } } }
@Test fun layoutHasAllRegions() { set()
    rule.onNodeWithTag("map_top_bar").assertIsDisplayed(); rule.onNodeWithText("No project").assertIsDisplayed()
    rule.onNodeWithTag("gnss_status_bar").assertIsDisplayed(); rule.onNodeWithTag("map_slot").assertExists()
    rule.onNodeWithText("1 km").assertIsDisplayed()
    listOf("My location","Search","Geotagged photo","Measure distance","Measure area","Record / edit",
           "Zoom in","Zoom out","Reset north","Zoom to data").forEach { rule.onNodeWithContentDescription(it).assertHasClickAction() }
    rule.onNodeWithText("+ POINT").assertDoesNotExist() }
@Test fun workingButtonsCallActions() { var zin = 0; var zout = 0; var north = 0; var data = 0
    set(MapActions({ zin++ }, { zout++ }, { north++ }, { data++ }))
    rule.onNodeWithContentDescription("Zoom in").performClick(); rule.onNodeWithContentDescription("Zoom out").performClick()
    rule.onNodeWithContentDescription("Reset north").performClick(); rule.onNodeWithContentDescription("Zoom to data").performClick()
    assertEquals(listOf(1,1,1,1), listOf(zin, zout, north, data)) }
@Test fun unfinishedButtonShowsComingSoonOnce() { set()
    rule.onNodeWithContentDescription("Search").performClick(); rule.onNodeWithContentDescription("Search").performClick()
    rule.onAllNodesWithText("Coming in a later stage").assertCountEquals(1) }
@Test fun defaultActionsDoNotCrash() { set(); rule.onNodeWithContentDescription("Zoom in").performClick() }  // Review Focus 2
```
- [ ] **Step 2: Run, pastikan gagal.** `docker compose run --rm build ./gradlew :app:testDebugUnitTest`
- [ ] **Step 3: Implementasikan** `MainScreen`, `MapActions`, wiring di `MainActivity`, string, dan update PRD 8.1.
- [ ] **Step 4: Verifikasi.** `docker compose run --rm build ./gradlew test lint assembleDebug`. Expected: BUILD SUCCESSFUL, lint 0 error.
- [ ] **Step 5: Verifikasi manual oleh pemilik** (`powershell -ExecutionPolicy Bypass -File scripts\preview.ps1`):
  - peta terbuka di Indonesia,
  - zoom +/−, utara, dan "ke data" berfungsi,
  - skala berubah saat zoom,
  - snackbar muncul untuk tombol yang belum aktif,
  - tidak ada overlay yang saling menutupi, juga saat landscape.
- [ ] **Step 6: Commit** `feat(app): SW-Maps-style main screen layout`
