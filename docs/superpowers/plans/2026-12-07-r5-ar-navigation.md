# R5 AR navigation + wheel tools Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a sensor-based AR camera view (pins, ground ribbons, 3D arrow to a target, follow a line) opened from the map buttons. Add the wheel tools "Find coordinate" and "Navigate to".

**Architecture:** Pure-Kotlin geometry (`ArMath.kt`) projects ENU points through the rotation-vector pose onto the camera image. `ArScene.kt` turns project and overlay data into AR items. `ArScreen.kt` is a full-screen dialog: CameraX preview, a Compose Canvas overlay, and a target card. The pose and the camera are injectable, so tests run headless. The wheel tools are two dialogs plus a docked pin card. They reuse `parsePosition`, `searchFeatures` and `CollectUi.stakeOut`.

**Tech Stack:** Kotlin, Jetpack Compose, CameraX (existing), Android SensorManager, Robolectric 4.16. No new dependencies.

**Spec:** `docs/superpowers/specs/2026-12-07-r5-ar-navigation-design.md`

## Global Constraints

- No new libraries and no Play Services/ARCore (F-Droid).
- Strings in `values/strings.xml` (EN) and `values-in/strings.xml` (ID). No apostrophes in EN strings (reword instead). Every icon button has a content description.
- Units follow `prefs.units` via `formatLength`. Distances in AR show at most 0.1 m precision.
- Builds and tests only in Docker:
  - focused: `docker compose -p 123map run --rm build ./gradlew :app:testDebugUnitTest --tests '*X*' -q`;
  - full: `docker compose -p 123map run --rm build ./gradlew test lint assembleDebug --continue -q`.
- Work on branch `r5-ar`; finish with `git merge --no-ff` into main; never push.
- Constants from the spec:
  - range 100/300/1000 m, default 300 m;
  - eye height 1.5 m; pin height 2 m; ribbon width 0.6 m;
  - at most 30 pins; tap radius 32 dp;
  - look-ahead 10 m; chevrons every 5 m;
  - off-route above 10 m, back on route below 7 m;
  - end reached at 5 m or less; stakeout hand-over at 5 m or less;
  - fallback field of view 63° × 49°; near plane 0.3 m;
  - arrow 4 m ahead; source cache refresh after 2 m of movement.

## Review Focus

1. **No fix yet:** AR shows "Menunggu posisi" and no pins, without crashing. Test: `ArScreenTest.noPositionShowsWaiting`.
2. **Phone held flat or facing up:** nothing is drawn from behind the camera, and lines crossing the camera plane do not shoot across the screen. Test: `ArMathTest.segmentBehindIsClippedNotMirrored`.
3. **Target behind the user:** an edge arrow on the correct side, and the card says turn around. Test: `ArMathTest.turnTextAround`.
4. **Line with one vertex, or duplicate consecutive vertices:** path follow does not divide by zero. Test: `ArMathTest.degenerateLineIsSafe`.
5. **"Save as point" when the active layer is a line layer, or there is none:** the button is disabled and the hint is shown. Test: `WheelToolsTest.saveNeedsPointLayer`.

---

### Task 1: AR geometry

**Files:**
- Create: `app/src/main/kotlin/app/map123/ArMath.kt`
- Test: `app/src/test/kotlin/app/map123/ArMathTest.kt`

**Interfaces (produces):**
- `data class Enu(val e: Double, val n: Double, val u: Double)`
- `fun enu(origin: LatLon, p: LatLon, up: Double = -EYE_M): Enu` uses the spherical approximation with R = 6371008.8.
- `class ArCamera(val pose: FloatArray /*9, device→world after display remap*/, val fx: Float, val fy: Float, val width: Float, val height: Float)`
  - `fun project(p: Enu): Offset?` returns null when −c.z < NEAR_M.
  - `fun projectSegment(a: Enu, b: Enu): Pair<Offset, Offset>?` clips to the near plane first.
  - `val azimuth: Float`, from `cameraAzimuth(pose)`.
- `fun focalPx(fovDeg: Float, sizePx: Float): Float = (sizePx / 2) / tan(fov/2)`
- `class PathFollow(points: List<Enu>)`
  - `fun at(here: Enu = Enu(0,0,0)): PathState?` returns null when there are fewer than 2 distinct points.
  - `fun reversed(): PathFollow`
- `data class PathState(val nearest: Enu, val ahead: Enu, val remaining: Double, val offset: Double, val end: Enu, val atEnd: Boolean)`
- `fun offRoute(was: Boolean, offset: Double): Boolean` uses the hysteresis from the global constraints (above 10 m, back below 7 m).
- `fun relativeTurn(targetAz: Double, cameraAz: Float): Double` returns a value in (−180, 180].
- `enum class Turn { AHEAD, LEFT, RIGHT, AROUND }` and `fun turnOf(rel: Double): Turn`:
  - AHEAD when |rel| ≤ 10;
  - AROUND when |rel| > 135;
  - otherwise LEFT or RIGHT by sign.
- `fun <T> declutter(items: List<T>, at: (T) -> Offset, minPx: Float): Set<T>` returns the items whose labels are kept, in input order, nearest first.
- Constants: `EYE_M = 1.5`, `PIN_M = 2.0`, `RIBBON_M = 0.6`, `NEAR_M = 0.3`, `LOOK_AHEAD_M = 10.0`, `ARRIVE_M = 5.0`, `MAX_PINS = 30`, `FALLBACK_HFOV = 63f`, `FALLBACK_VFOV = 49f`.

- [ ] **Step 1: Write failing tests**
  - Use an identity-like pose for "phone upright, camera facing north": device x = east, y = up, −z = north. The pose matrix rows are [1,0,0, 0,0,-1, 0,1,0] (device→world: x→E, y→U, z→−N), in the convention of `SensorManager` R (world = R·device).
  - `straightAheadIsCentre`: `project(Enu(0, 10, 0))` gives (w/2, h/2), within 0.5 px.
  - `tenDegreesRightLandsRight`: for a point at azimuth 10°, distance 10 m, x = w/2 + fx·tan(10°).
  - `behindIsHidden`: `project(Enu(0, -10, 0))` is null.
  - `segmentBehindIsClippedNotMirrored`: the segment from (0,10,−1.5) to (0,−10,−1.5) yields an end point with y > h/2 (the ground near the feet is low on screen), and x stays near w/2.
  - `enuMatchesGeodesy`: 0.001° north is about 111.2 m; east at lat −6.9 scales by cos.
  - `pathFollowFindsNearestAndLooksAhead`: the line (0,0)→(0,100) seen from (5,30) gives offset 5, nearest (0,30), ahead (0,40), remaining 70.
  - `offRouteHysteresis`: `offRoute(false, 9.0)` is false, `(false, 11.0)` is true, `(true, 8.0)` is true, `(true, 6.0)` is false.
  - `endReached`: here at (0,96) on a 100 m line gives atEnd true.
  - `degenerateLineIsSafe`: `PathFollow(listOf(p, p)).at()` is null, and a line with a duplicated middle vertex works.
  - `reversedStartsFromOtherEnd`.
  - `turnTextAround`: `turnOf(relativeTurn(180.0, 0f))` is AROUND; `turnOf(relativeTurn(20.0, 0f))` is RIGHT; `turnOf(relativeTurn(350.0, 0f))` is AHEAD.
  - `declutterDropsOverlaps`.
- [ ] **Step 2: Run** `--tests '*ArMathTest*'`. Expected: compile failure.
- [ ] **Step 3: Implement** `ArMath.kt`.
  - Camera coordinates: c = Rᵀ·w.
  - Near clipping: interpolate the segment to −c.z = NEAR_M.
  - Path follow: project `here` onto each segment and take the minimum distance. Chainage is cumulative; `ahead` is the point at chainage + LOOK_AHEAD_M, clamped to the end.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** "AR geometry: projection, clipping, path follow".

### Task 2: AR scene from project and overlay data

**Files:**
- Create: `app/src/main/kotlin/app/map123/ArScene.kt`
- Test: `app/src/test/kotlin/app/map123/ArSceneTest.kt`

**Interfaces:**
- Consumes: `CollectState` (layers, features, tracks), `PhotoPoint`, `VectorOverlay`, `enu`.
- Produces:
  - `data class ArPin(val id: String, val name: String, val place: LatLon, val color: Int, val target: StakeTarget)`
  - `data class ArLine(val id: String, val name: String, val points: List<LatLon>, val color: Int, val closed: Boolean)`
  - `data class ArScene(val pins: List<ArPin>, val lines: List<ArLine>)`
  - `fun arScene(state: CollectState, photos: List<PhotoPoint>, overlays: List<OverlayShapes>, here: LatLon, rangeM: Double): ArScene` keeps only the visible layers. It covers points within range × 1.2 and lines with any vertex within range × 1.2 or crossing it (bounding-box test). Pins are sorted by distance and cut to MAX_PINS.
  - `data class OverlayShapes(val id: String, val name: String, val color: Int, val points: List<Pair<String, LatLon>>, val lines: List<List<LatLon>>)`
  - `fun readOverlayShapes(v: VectorOverlay): OverlayShapes` uses org.json. It handles Point, MultiPoint, LineString, MultiLineString, Polygon and MultiPolygon (outer rings become closed lines) at [lon, lat]. A feature's name comes from `properties.name`. A broken file gives empty shapes.
  - `fun ArLine.nearestVertexTarget(here: LatLon): StakeTarget`
- [ ] **Step 1: Failing tests**
  - `pinsAreNearestFirstAndWithinRange`: a point layer with features at 50 m, 200 m and 900 m, at range 300, gives 2 pins, nearest first.
  - `hiddenLayersAreLeftOut`.
  - `linesAndTracksBecomeRibbons`: a polygon gives `closed = true`; a track gives a line.
  - `overlayGeoJsonIsRead`: write a temp GeoJSON with a LineString, a Point and a MultiPolygon; check the counts and that a broken file gives empty shapes.
- [ ] **Step 2: Run** `--tests '*ArSceneTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** "AR scene: pins and lines from project and overlays".

### Task 3: AR screen, map button and wiring

**Files:**
- Create: `app/src/main/kotlin/app/map123/ArScreen.kt`
- Modify:
  - `MainScreen.kt`: `MapActions.ar`, plus the button in the navigation group;
  - `CollectHost.kt`: `CollectUi.ar: ArRequest?`, saved; the dialog host;
  - `MainActivity.kt`: `ar = { ui.ar = ArRequest(ui.stake, null) }`;
  - strings in EN and ID.
- Test: `app/src/test/kotlin/app/map123/ArScreenTest.kt`

**Interfaces:**
- Consumes: Tasks 1–2, `rememberCompass` style sensor code, `StakeoutPanel` semantics, `CollectUi.stakeOut`.
- Produces:
  - `data class ArRequest(val target: StakeTarget?, val lineId: String?)` with `encode`/`decode` like `StakeTarget`.
  - `fun interface PoseSource { fun poses(context: Context, rotation: () -> Int): Flow<FloatArray> }`, with `SensorPose` as the default implementation (rotation vector, SENSOR_DELAY_GAME, display remap, component low-pass 0.2).
  - `@Composable fun ArScreen(scene: ArScene, position: PositionState, request: ArRequest, units: Units, onStakeout: (StakeTarget) -> Unit, onClose: () -> Unit, pose: PoseSource = SensorPose, camera: @Composable (Modifier) -> Unit = { ArCameraPreview(it) }, fov: Pair<Float, Float>? = null)`
- **UI:**
  - Test tags: `ar_screen`, `ar_close`, `ar_range_100|300|1000`, `ar_lines`, `ar_line_<name>`, `ar_card`, `ar_handover`, `ar_reverse`, `ar_waiting`, `ar_compass`.
  - Canvas semantics: `ar_pin_<name>` exposed through invisible tap boxes positioned at the projected pins. These make a11y and tests reliable.
  - Map button content description `cd_ar` "AR navigation" / "Navigasi AR", icon `Icons.Outlined.ViewInAr`.
- [ ] **Step 1: Failing tests.** Use a fake `PoseSource` that emits the north-facing pose from Task 1, `camera = {}`, `fov = 63f to 49f`, and a position at a fixed place.
  - `noPositionShowsWaiting`: with `hasPosition = false`, `ar_waiting` is displayed and there are no `ar_pin_` nodes.
  - `pinAheadIsShownAndTapSetsTarget`: a pin 50 m north gives `ar_pin_A` displayed; clicking it shows `ar_card` containing "A" and "50".
  - `nearTargetOffersStakeout`: a target 3 m away gives `ar_handover`; a click calls `onStakeout` with that target.
  - `followLineShowsRemaining`: click `ar_lines`, then `ar_line_Batas`; the card shows the remaining length; `ar_reverse` changes it.
  - `mapButtonOpensAr`: in MainScreen, the node with content description "AR navigation" calls `actions.ar`.
- [ ] **Step 2: Run** `--tests '*ArScreenTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement.**
  - `ArCameraPreview` is the PreviewView and CameraX Preview from FieldCamera without capture. It uses `FILL_CENTER`.
  - The field of view comes from Camera2 characteristics through `CameraManager` (back camera, `SENSOR_INFO_PHYSICAL_SIZE` and `LENS_INFO_AVAILABLE_FOCAL_LENGTHS[0]`), adjusted for the crop to the view's aspect ratio.
  - When camera permission is denied: a dark background plus the text `ar_no_camera` and a Settings button.
  - Overlay drawing:
    - ribbons as a quad strip of left and right offsets of RIBBON_M/2;
    - a followed path in plum, with chevrons;
    - pins as a stem plus a head circle with the label and distance;
    - the target arrow as a chevron quad 4 m ahead on the ground;
    - an edge arrow when the target is off-screen.
  - Card: name, distance, turn ("Lurus" / "12° kanan" / "Putar balik"), and Δh when known.
  - Compass pill: green "Kompas baik", or amber "Kalibrasi: gerakkan HP membentuk angka 8".
  - Help line `ar_honest` "Arah mengikuti kompas HP (±5–15°)".
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** "AR navigation screen from the map buttons".

### Task 4: Wheel tools "Find coordinate" and "Navigate to"

**Files:**
- Create: `app/src/main/kotlin/app/map123/WheelTools.kt` (`FindCoordinateDialog`, `PinCard`, `NavigateToDialog`)
- Modify:
  - `MainScreen.kt`: tools 5 and 6, new params `onFindCoordinate`, `onNavigateTo`;
  - `CollectHost.kt`: `CollectUi.pin: LatLon?`, `findCoordinate`, `navigateTo`, saved; the hosts;
  - `MapData.sketch(pin: LatLon? = null)` in feature/map;
  - `MainActivity.kt`: wiring, pass `ui.pin` into the sketch;
  - strings.
- Test: `app/src/test/kotlin/app/map123/WheelToolsTest.kt`

**Interfaces:**
- Consumes: `parsePosition(text, prefs): LatLon?`, `searchFeatures(...)`, `FoundFeature.points`, `CollectController.addManual(lat, lon)`, `stakeTarget(layer, feature, vertex)`, `ArRequest`.
- Produces:
  - `@Composable fun FindCoordinateDialog(onGo: (LatLon, String) -> Unit, onClose: () -> Unit)`
  - `@Composable fun PinCard(pin: LatLon, label: String, canSave: Boolean, onStakeout: () -> Unit, onAr: () -> Unit, onSave: () -> Unit, onCopy: () -> Unit, onClose: () -> Unit)`
  - `@Composable fun NavigateToDialog(state: CollectState, here: LatLon?, mapCentre: LatLon?, onStakeout: (StakeTarget) -> Unit, onAr: (ArRequest) -> Unit, onClose: () -> Unit)`
  - `fun nearestVertex(points: List<LatLon>, here: LatLon?): Int`
- **Tags:**
  - `find_query`, `find_preview`, `find_go`;
  - `pin_card`, `pin_stake`, `pin_ar`, `pin_save`, `pin_save_hint`, `pin_copy`, `pin_close`;
  - `nav_tab_feature|coord|centre`, `nav_item_<name>`, `nav_query`, `nav_stake`, `nav_ar`, `nav_follow`.
- **Wheel labels:** `tool_find_coord` "Find coordinate" / "Cari Koordinat"; `tool_navigate` "Navigate to" / "Navigasi ke Lokasi".
- [ ] **Step 1: Failing tests**
  - `findPreviewsAndGoes`: typing "-6.9147 107.6098" makes `find_preview` show both the decimal and the UTM reading; `find_go` calls back the LatLon. Typing garbage disables `find_go` and shows the error text.
  - `saveNeedsPointLayer`: a `PinCard` with `canSave = false` has `pin_save` not enabled and `pin_save_hint` displayed.
  - `navigateListsNearestFirst`: two point features at 500 m and 20 m from `here`; the first `nav_item_` is the 20 m one; clicking it then `nav_stake` gives a target with that name.
  - `navigateLineOffersFollow`: selecting a line feature makes `nav_follow` enabled, and it calls `onAr` with the lineId set.
  - `wheelHasTenTools`: in MainScreen, the wheel's custom actions include both new labels.
- [ ] **Step 2: Run** `--tests '*WheelToolsTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement.** The `canSave` rule: the active layer exists and has `geometryType == POINT`.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** "Wheel tools: find coordinate and navigate to".

### Task 5: Snapshots, full build, merge

- [ ] Add snapshots to `ScreensSnapshotTest`: `ar` (fake pose, a pin, a target, and a followed line over a grey background), `find-coordinate`, `navigate-to`. Re-render `main-portrait` to show the AR button and the wheel.
- [ ] Inspect the PNGs; fix overlaps at 360 dp and in landscape.
- [ ] Full build. Expected: all tests pass, lint 0 errors, APK built.
- [ ] Commit, merge `--no-ff` into main, delete the branch, update memory, and try `adb install` when the phone is connected.
