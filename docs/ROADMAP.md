# 123Map roadmap

Updated 2026-12-07. Status: ✅ released · 🔜 next · ⏸ on hold.

| Release | Focus | Status |
|---|---|---|
| **R1 — Surveyor core** | GNSS/RTK + NTRIP, projects and layers, stakeout, import/export, CRS, offline maps | ✅ v1.0.0 |
| **R2 — Field camera** | Geotagged photos with stamp, linked to points | ✅ v1.0.0 |
| **R5a — AR navigation** | Sensor AR (no ARCore): nearby list, ahead/side distance, 3 m circle, follow a line, hand-over to stakeout; wheel tools Find coordinate and Navigate to | ✅ v1.0.0 |
| **Production hardening** | Device test checklists, real RTK/NTRIP field test, release signing, update check, English default | 🔜 v1.0.x |
| R3 — Offline team | Find team phones nearby (Bluetooth / Wi-Fi Direct), see members, exchange project data without internet | ⏸ |
| R4 — Traveler, tracker, edu | Simple mode, trip recording, statistics, learning mode | ⏸ |
| R5b — 360° photo + AR video | 360° photo as an **option of the camera button**; AR video recording with overlay | ⏸ |

## Next (v1.0.x)

- Field test on the owner's phone (Samsung A36), starting with `docs/testing/2026-12-07-v1.0.0-uji-rilis.md`:
  - device checklists T2–T5 in `docs/testing/`;
  - RTK with a real receiver and NTRIP caster;
  - AR walk to a point and along an imported line.
- Check the exported files in QGIS, Google Earth and ArcGIS Field Maps.
- Turn on R8 shrinking once a release build has been tried end to end.
- F-Droid metadata and a privacy statement. The app sends nothing except map tiles, NTRIP and the update check.
- Decide `allowBackup` for project data.

## On hold: design notes

### R5b — 360° photo

- 360° is a mode of the **existing camera button**, not a new tool. The flow:
  1. Press camera.
  2. Choose Photo or 360°.
  3. Shoot.
  4. The photo dialog (remarks, link to point) opens **after the shutter**, as it does for normal photos.
- 360° capture works either by stitching guided shots from the phone camera or by importing equirectangular images from a 360° camera. Viewing uses a sphere viewer in the photo panel.

### R5b — AR video

- Record the AR view with its overlay, plus a GPX/CSV trace (time, position, heading, distance to target) linked to the project.

### R3 — Offline team

- Partner discovery over Bluetooth LE.
- Data exchange over Wi-Fi Direct.
- Positions shared on the map.
- No server.
