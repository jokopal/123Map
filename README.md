<p align="center"><img src="docs/screenshots/hero.png" alt="123Map: free, open-source field survey and GIS data collection for Android" width="100%"></p>

<p align="center">
  <a href="https://github.com/jokopal/123Map/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/jokopal/123Map"></a>
  <a href="https://github.com/jokopal/123Map/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/jokopal/123Map/actions/workflows/ci.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License: GPL-3.0-or-later" src="https://img.shields.io/badge/license-GPL--3.0--or--later-4A1F5E"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-1B873F">
  <img alt="No ads, no trackers" src="https://img.shields.io/badge/ads%20%26%20trackers-none-6E7781">
</p>

<p align="center">
  <a href="https://github.com/jokopal/123Map/releases/latest"><b>Download the APK</b></a> ·
  <a href="#features">Features</a> ·
  <a href="#ar-navigation">AR navigation</a> ·
  <a href="#verify-the-apk">Verify the APK</a> ·
  <a href="docs/ROADMAP.md">Roadmap</a>
</p>

123Map is a free, open-source Android app for field surveys and GIS data collection. Connect a phone or an RTK receiver, collect points, lines and areas with attributes, stake out to the centimetre, and walk to any feature with sensor-based AR. Everything is stored in open formats on your phone. It is built in Kotlin with Jetpack Compose.

## Screens

<table>
  <tr>
    <td align="center" width="20%"><img src="docs/screenshots/map.png" alt="Map with RTK FIX, survey stakes, parcels and a canal"><br><b>Map</b><br><sub>Fix quality, H/V accuracy and coordinates always in view</sub></td>
    <td align="center" width="20%"><img src="docs/screenshots/collect.png" alt="Collecting an area vertex by vertex"><br><b>Collect</b><br><sub>GNSS vertex, averaging, streaming or tap on the map</sub></td>
    <td align="center" width="20%"><img src="docs/screenshots/stakeout.png" alt="Stakeout to benchmark BM-01"><br><b>Stakeout</b><br><sub>Distance, bearing and north/east offsets to the target</sub></td>
    <td align="center" width="20%"><img src="docs/screenshots/layers.png" alt="Map layers with colours, symbols and labels"><br><b>Layers</b><br><sub>Colours, symbols, labels, overlays and basemaps</sub></td>
    <td align="center" width="20%"><img src="docs/screenshots/gnss.png" alt="GNSS status with sky view and signal bars"><br><b>GNSS status</b><br><sub>Sky view, signal strength and DOP per constellation</sub></td>
  </tr>
</table>

<sub>Screens come from the app running on a phone with demo data near Taman Vanda, Bandung (the debug build's simulated RTK receiver). No real survey data is shown.</sub>

## AR navigation

Walk to a stake without staring at a map. 123Map's AR view uses the phone's camera, compass and GNSS, and **does not need ARCore**, so it also runs on phones without Google Play Services for AR.

<table>
  <tr>
    <td width="55%"><img src="docs/screenshots/ar-nearby.png" alt="AR Nearby list: points and lines sorted by distance"></td>
    <td width="45%"><img src="docs/screenshots/ar-target.png" alt="AR target card: distance ahead and to the side"></td>
  </tr>
</table>

- **Nearby list.** Points and lines around you are sorted by distance, with the direction to turn. You can also tap a marker in the camera view.
- **Go to a point.** The card shows the distance and splits it into metres *ahead* and metres *left or right*, so you know which way to step.
- **3 m arrival circle.** Inside it, the ground circle and the card turn green. Below 5 m, one tap opens the precise stakeout.
- **Follow a line.** Chevrons show the way along a boundary or canal, with the distance left and a warning when you drift more than 10 m off the line.
- **Honest about the compass.** A pill shows compass quality and asks for a figure-8 calibration near metal or vehicles.

## Features

- **GNSS / RTK**
  - Phone GPS, Bluetooth (SPP and LE), USB (OTG), or Wi-Fi receivers (TCP or UDP), with a built-in NTRIP client (TLS optional).
  - Raw receiver data recording (NMEA, UBX, RTCM) for post-processing.
  - Live fix quality (RTK FIX, FLOAT, DGPS, SINGLE) with matching colours, H/V accuracy, satellites and correction age.
  - Geoid (EGM96 or your own grid), and mock location so other apps can use the external receiver.
- **Projects and layers**
  - Point, line and polygon layers with attribute templates, colours, symbols and map labels.
  - Tracks, a field camera with geotag stamp, four-direction (NESW) photo points, and distance and area tools.
  - Snapping to existing vertices while drawing.
- **Offline team**
  - Phones on one Wi-Fi or hotspot see each other's positions and send layers, with no server or internet.
- **Stakeout and navigation**
  - Precise stakeout, AR navigation (above), Find coordinate and Navigate to.
  - Your position mark points the way the phone faces. The north button can keep the map turned with the compass.
- **Import / export**
  - Import: KML/KMZ, GeoJSON, GPX, CSV, Shapefile (also zipped), GeoPackage, DXF, FlatGeobuf, MapInfo MIF/MID, and SW Maps projects (for migration).
  - Export: KML/KMZ, GeoJSON, GPX, CSV, Shapefile, GeoPackage, DXF, and a PDF survey report.
  - Every format is checked against GDAL (`scripts/verify-import.sh`, `scripts/verify-export.sh`).
  - CRS support, with offline basemaps, GeoTIFF and GeoPDF.
- **Languages:** English (default) and Bahasa Indonesia. Change it in Settings, or on Android 13+ under the phone's per-app language setting.
- **Updates:** the app checks GitHub Releases once a day for a newer version. You can turn this off in Settings.

## Privacy

123Map has no account, no ads and no analytics or crash-reporting SDKs. Your projects stay on your phone until you export or back them up. The app only goes online for the map tiles and NTRIP caster you choose, and for the daily update check on GitHub, which you can turn off. The offline team talks only to phones on your local network.

## Install

Download the latest `123Map-<version>.apk` from [Releases](https://github.com/jokopal/123Map/releases/latest) and open it on your phone. Android will ask you to allow installs from your browser or file manager. Android 8.0 (API 26) or later is required.

### Verify the APK

Every release lists the APK's SHA-256 in its notes. Releases are signed with the 123Map key. Its certificate SHA-256 fingerprint is:

```
49:62:FC:BF:03:61:57:47:E1:87:78:58:7C:79:B3:03:67:29:9D:C8:83:BA:BB:7C:EE:EE:4C:43:D6:77:91:5A
```

To check a download, run the following (`apksigner` is part of the Android SDK build-tools):

```powershell
Get-FileHash 123Map-1.0.0.apk -Algorithm SHA256        # compare with the release notes
apksigner verify --print-certs 123Map-1.0.0.apk         # "SHA-256 digest" must match the fingerprint above
```

## Build

Builds run in Docker, so no local Android SDK is needed. Start Docker Desktop, then run:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build.ps1                          # debug APK
powershell -ExecutionPolicy Bypass -File scripts\build.ps1 -Task "test lint"        # unit tests + lint
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. See [docs/PREVIEW.md](docs/PREVIEW.md) for running it on a device and [docs/RELEASING.md](docs/RELEASING.md) for signed releases.

## Project layout

| Module | What it holds |
|---|---|
| `app` | Activity, screens, dialogs, AR, settings |
| `feature/map`, `feature/collect` | Map view and layers; data collection |
| `core/*` | Model, geodesy and CRS, storage (GeoPackage), import/export, raster, design system |
| `gnss/*` | NMEA parsing, receivers, NTRIP |
| `docs/` | Product spec, plans, roadmap, brand, device test checklists |

## Contributing

Issues and pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) and the [roadmap](docs/ROADMAP.md).

## License

123Map is licensed under the GNU General Public License v3.0 or later ([LICENSE](LICENSE)). Third-party notices are in [NOTICE](NOTICE).
