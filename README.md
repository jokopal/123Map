<p align="center"><img src="docs/brand/assets/ic_store_512.png" width="96" alt="123Map logo"></p>

<h1 align="center">123Map</h1>
<p align="center"><i>From stake 1 to the last stake.</i></p>

<p align="center">
  <a href="https://github.com/jokopal/123Map/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/jokopal/123Map"></a>
  <a href="https://github.com/jokopal/123Map/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/jokopal/123Map/actions/workflows/ci.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License: GPL-3.0-or-later" src="https://img.shields.io/badge/license-GPL--3.0--or--later-4A1F5E"></a>
</p>

123Map is a free, open-source Android app for field surveys and GIS data collection. It is built in Kotlin with Jetpack Compose.

## Features

- **GNSS / RTK**
  - Phone GPS, Bluetooth, USB or TCP receivers, with an NTRIP client.
  - Live fix quality and accuracy, a geoid (EGM96 or your own grid), and mock location so other apps can use the external receiver.
- **Projects and layers**
  - Point, line and polygon layers with attribute templates.
  - Tracks, a field camera with geotag stamp, and measuring tools.
- **Stakeout and navigation**
  - Precise stakeout.
  - Sensor-based AR navigation that works without ARCore. It shows a nearby-destination list, distance ahead and to the side, a 3 m arrival circle, and can follow a line.
  - Find coordinate and Navigate to.
- **Import / export**
  - Import: KML/KMZ, GeoJSON, GPX, CSV, Shapefile, GeoPackage, DXF, and SW Maps projects (for migration).
  - Export: KML/KMZ, GeoJSON, GPX, CSV, Shapefile and GeoPackage.
  - CRS support with offline basemaps, GeoTIFF and GeoPDF.
- **Languages:** English (default) and Bahasa Indonesia. Change it in Settings, or on Android 13+ under the phone's per-app language setting.
- **Updates:** the app checks GitHub Releases once a day for a newer version. You can turn this off in Settings.

## Install

Download the latest `123Map-<version>.apk` from [Releases](https://github.com/jokopal/123Map/releases/latest) and open it on your phone. Android will ask you to allow installs from your browser or file manager. Android 8.0 (API 26) or later is required.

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
