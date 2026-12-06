# R5 — AR navigation + wheel tools "Find coordinate" and "Navigate to"

Status: approved by the owner on 2026-12-07 ("semua eksekusi sesuai plan dan rekomendasi anda, sampai selesai R5").
On hold, not part of this round: 360° photos (R5), team offline P2P (R3).

## 1. Intent

The surveyor wants to find things in the field by holding up the phone. The live camera image shows:

- the features they marked earlier in the project;
- the lines they imported (boundaries, routes);
- a 3D navigator that leads them to the chosen feature or along a chosen line.

AR is for **getting close**. The last metres are done in the existing RTK stakeout (C-10). PRD §6.1 already fixed
this: sensor-based AR, no ARCore, honest about compass error, and a hand-over to stakeout under 5 m.

The owner also noticed that two wheel tools are missing: **"Cari Koordinat"** (Find coordinate) and
**"Navigasi ke Lokasi"** (Navigate to). These are built in the same round.

## 2. Goals

- **A, look and approach.** Pins for project point features, imported points and photo points within a range
  (100 / 300 / 1000 m, default 300 m). Ground ribbons for nearby project lines and polygon edges, tracks, and
  imported lines. Tapping a pin makes it the target. The target gets a 3D arrow on the ground, its distance, how far
  to turn, and the height difference when known. Off-screen targets show an edge arrow.
- **B, follow a line.** Pick a line: a project line or polygon, a track, or an imported line. AR then leads along
  it, starting from the nearest point and going to its end. It shows a highlighted ribbon ahead, chevrons every
  5 m, the remaining length, an off-route warning when more than 10 m from the line, a button to reverse the
  direction, and an arrival message at the end.
- **AR button** sits in the map-button column, in the group with the compass and "zoom to data". It is **not**
  on the wheel.
- **Honest UI.** A compass-quality pill (good / calibrate). A calibration hint (figure-8 motion) when the
  sensor asks for it. A help line: "Arah mengikuti kompas HP (±5–15°)". Under 5 m from a point target, a banner
  offers "Buka stakeout presisi". That button closes AR and starts the existing stakeout on the same target.
- **Wheel, "Find coordinate".** Type a coordinate in any supported format (decimal, DMS, UTM, the project CRS).
  A live preview shows how it was read, or why it could not be. **Go** flies the map there and drops a temporary
  pin. A card then offers **Navigate here** (stakeout), **Open in AR**, **Save as point** (into the active point
  layer, when there is one) and **Copy**.
- **Wheel, "Navigate to".** Choose the destination from three tabs:
  - project features, searchable and sorted by distance from here; for a line or polygon the nearest vertex is
    used;
  - a typed coordinate;
  - the map centre.
  Then pick **Stakeout** or **AR**. In AR, a line feature also offers **Follow line**.
- Everything respects the existing settings: units (m/km or ft/mi), coordinate format, the left-handed wheel, and
  the high-contrast theme.

## 3. Non-goals and anti-goals

- **Non-goals this round:**
  - recording AR video with the overlay (PRD "S", later);
  - 360° photos;
  - ARCore;
  - occlusion and depth;
  - turn-by-turn routing over roads.
- **Anti-goals:**
  - AR suggesting more accuracy than the compass has: no centimetre readouts in AR, distances to 0.1 m at best;
  - a heavy APK: no new libraries;
  - stutter: the overlay must follow the phone smoothly on a mid-range phone;
  - hiding the map tools: AR is a full-screen view you leave with Back.

## 4. Constraints

- **Stack:** Kotlin, Compose, CameraX (already a dependency from R2), `SensorManager` rotation vector, and nothing
  new. It must pass F-Droid rules, so there are no Play Services.
- **Builds and tests** run in Docker with Robolectric. The camera and sensors therefore sit behind small
  interfaces, so tests can feed a fake pose and skip the camera.
- **Strings** exist in English and Indonesian. Every control has a content description.

## 5. Approaches considered

| | Approach | Trade-off | Verdict |
|---|---|---|---|
| 1 | Camera preview plus a Compose Canvas overlay, with our own perspective projection from the rotation-vector pose and the lens field of view | Light and no dependencies. Shapes are flat and bold, in 123Map's style. Accuracy is bounded by the compass, as in every approach | **Chosen** (owner agreed) |
| 2 | 3D engine (OpenGL / Filament) | Real 3D models and lighting. Adds several MB and much more upkeep. Accuracy is no better | Rejected |
| 3 | ARCore | Needs Play Services, so it fails F-Droid and does not run on all phones | Rejected in the PRD |

## 6. Design

### 6.1 Geometry (pure Kotlin, unit-tested), `ArMath.kt`

- **Local frame:** ENU metres around the phone.
  - east = Δlon·cos(lat)·R, north = Δlat·R, using the spherical approximation. That is fine within a 1 km range.
- **Pose:** the rotation-vector matrix R, remapped for the display rotation the way `compass()` already does.
  After that, device axes equal screen axes: x right, y up, the camera looking along −z.
  - Camera coordinates: c = Rᵀ·w.
  - Visible when −c.z > 0.3 m.
  - Pixel position: x = w/2 + fx·c.x/(−c.z), y = h/2 − fy·c.y/(−c.z).
- **Field of view:**
  - Read from Camera2: sensor physical size plus focal length.
  - Fallback 63° × 49°.
  - Adjust for PreviewView `FILL_CENTER` cropping by scaling by the preview aspect.
  - fx = (w/2)/tan(hfov/2) after the crop.
- **Ground:**
  - Everything is drawn on a ground plane 1.5 m below the phone (the eye height).
  - GNSS heights are too noisy to place things vertically.
  - Pins stand 2 m tall on it.
  - The height difference, when both heights are known, is shown only as text on the target card.
- **Lines:**
  - Lines are clipped to the near plane before projecting, so segments crossing behind the camera do not explode.
  - Ribbon width is 0.6 m on the ground. It is drawn as a projected quad strip, so it narrows with distance.
- **Path follow:**
  - Project the polyline to ENU.
  - Find the nearest point: the segment index and the chainage along the line.
  - The look-ahead target is 10 m further along the line.
  - Report: remaining length, lateral offset, whether the end is reached (≤ 5 m from the end point), and
    off-route (offset > 10 m, with hysteresis back below 7 m).
  - Reversing flips the vertex order.
- **Relative turn:** target azimuth minus camera azimuth (`cameraAzimuth()` already exists), normalised to ±180°.
  The card shows "12° kanan" or "lurus".

### 6.2 Screen, `ArScreen.kt`

- **Full-screen Dialog.** Layers, bottom to top:
  1. camera preview (CameraX `Preview` only, no capture);
  2. Canvas overlay;
  3. top bar: back, title "AR", fix badge, compass-quality pill;
  4. range chips (100 / 300 / 1000 m);
  5. "Jalur" button: a list of nearby lines, nearest first;
  6. bottom target card.
- **Camera permission:** the same pattern as the R2 camera. When it is denied, the overlay still works on a dark
  background, with a message and a button to Settings.
- **Pins:**
  - At most 30, nearest first.
  - A label is dropped when it would overlap a nearer one; the dot stays.
  - Size shrinks with distance.
  - Colour: the layer colour for project features, the overlay colour for imported points, plum for the target.
- **Sources:**
  - visible project layers, tracks and photo points;
  - visible vector overlays, read from their GeoJSON files off the main thread, then cached per file;
  - only shapes within range plus 20% are kept.
  - The cache is recomputed when the phone moves more than 2 m or the range changes.
- **Target:**
  - Tapping a pin: the nearest pin within 32 dp of the touch.
  - The 3D arrow is a chevron on the ground 4 m ahead, pointing toward the target or toward the look-ahead
    point on the path.
  - A thin dashed ground line runs from the arrow to the target.
- **Entry state:**
  - When AR opens while a stakeout is active, its target is preselected.
  - When it opens from "Navigate to" or "Find coordinate", the chosen target or line is preselected.
- **Hand-over:**
  - A point target ≤ 5 m away shows a banner with a button that closes AR and starts the stakeout.
  - "Arrived" at the end of a path vibrates once.
- **Sensors:** `SENSOR_DELAY_GAME` with the same low-pass smoothing as `smoothAngle`, applied to the matrix by
  slerp-free component averaging and re-orthonormalisation. Both are unregistered when the dialog closes.
- **State:** the range, the target and the followed line survive rotation. The target is encoded like
  `StakeTarget`.

### 6.3 Map button

`MapActions` gains `ar: () -> Unit`. The AR button (`ViewInAr` icon, content description "Navigasi AR") joins the
navigation group: compass, zoom to data, AR. In the compact landscape layout it stays in that group.

### 6.4 Wheel tools

- **Wheel order:**
  1. Record
  2. Track
  3. Layers
  4. Search
  5. **Find coordinate** (`PinDrop`)
  6. **Navigate to** (`Navigation`)
  7. Transfer
  8. Photo
  9. Area
  10. Distance

  The wheel scrolls endlessly, so ten tools fit.
- **Find coordinate (`FindCoordinateDialog`):**
  - Reuses `parsePosition(text, prefs)`.
  - The preview shows the result in WGS84 decimal and in UTM.
  - **Go** calls `onGoTo` and sets `ui.pin`. The pin is drawn through `MapData.sketch(pin = …)` as an accent
    point.
  - A `PinCard` is docked below the map, like the stakeout panel, with these actions: stakeout, AR, save as point,
    copy, close.
  - **Save as point** uses `addManual` on the active layer when that layer is a point layer; otherwise the action
    is disabled and a hint explains why.
- **Navigate to (`NavigateToDialog`):** tabs for Feature / Coordinate / Map centre.
  - The feature list reuses `searchFeatures` and adds a distance column; it is sorted by distance when there is a
    fix.
  - The result is a `StakeTarget`, plus an optional line for Follow, which is enabled when the feature is a line
    or polygon.
  - The buttons are "Stakeout" and "AR".

## 7. Testing

- **Unit tests:**
  - projection: straight ahead lands at the centre; 10° right lands at the expected pixel; behind the camera is
    hidden; display rotation is handled;
  - near-plane clipping;
  - ENU;
  - path follow: nearest point, look-ahead, off-route hysteresis, end reached, reverse;
  - pin decluttering;
  - relative-turn text.
- **Robolectric UI tests:**
  - AR screen with a fake pose and no camera: pins appear, tapping one sets the target card, the ≤ 5 m banner
    starts the stakeout, picking a line from the list shows progress;
  - the map button opens AR;
  - Find coordinate: preview, Go, pin card actions;
  - Navigate to: feature tab sorted by distance, the coordinate tab, then stakeout.
- **Snapshots:**
  - AR overlay over a neutral background: target and path;
  - wheel with ten tools;
  - both dialogs.
- **Device check (owner, later):** walk to a marked point and along an imported line on the Samsung A36.

## 8. Left to the builder

Exact visuals within the brand: plum #4A1F5E, lilac, paper, hairlines, Atkinson Hyperlegible. Also icon choices,
the smoothing constants, and the file split.
