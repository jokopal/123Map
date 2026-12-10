# Changelog

All notable changes to 123Map. The format follows [Keep a Changelog](https://keepachangelog.com/) and versions follow [Semantic Versioning](https://semver.org/).

## [1.1.0] - 2026-12-10

### Added

- **Offline team (R3):** phones on the same Wi-Fi or phone hotspot find each other without internet, show members' positions on the map, and send layers to each other. The receiver imports them through the normal import flow. The team code keeps teams apart. The data is not encrypted.
- **Four-direction photo points (NESW, in Indonesian UBST):** the NESW button in the 123Map camera takes four photos from one point, facing north, east, south and west in turn. The compass shows how far to turn. Each photo carries its direction as a tag along the top. The four become one photo point with a 2×2 sheet, and the photo dialog shows them with their directions.
- **More receivers (G-01):** Bluetooth LE (Nordic UART) and Wi-Fi receivers that send NMEA over UDP.
- **Raw receiver data (G-08):** records everything the external receiver sends (NMEA, UBX, RTCM) to a file for post-processing.
- **PDF report (E-05):** export a survey report with coordinates, height, fix, accuracy, attributes, lengths and areas.
- **Import FlatGeobuf and MapInfo MIF/MID (I-08).**
- **Snapping (C-12):** vertices placed by tap or moved snap to existing vertices within 16 dp.
- **NTRIP over TLS (0.4).** The NTRIP dialog warns when the password and position would travel unencrypted.

### Changed

- Feature counts use proper singular and plural forms. GNSS system names are written as the systems spell them (Galileo, BeiDou, NavIC).

### Verified

- Every import and export format was checked against GDAL 3.11 (`scripts/verify-import.sh`: 29 overlays, 0 failures; `scripts/verify-export.sh`: 122 layer checks, 0 failures). This covers zipped Shapefiles in UTF-8, CP1252 and without .cpg, with Z/M values, and with two layers in a folder.

## [1.0.0] - 2026-12-07

First public release.

### Surveying and GNSS

- **GNSS / RTK:**
  - Phone GPS, Bluetooth SPP, USB serial and TCP receivers.
  - NTRIP client with a saved, encrypted password.
  - Fix quality, accuracy ruler, live coordinates, and a geoid (EGM96 or a local grid).
  - Mock location for other apps.
- **Projects:**
  - GeoPackage storage with point, line and polygon layers.
  - Attribute templates, tracks, and photo points.
  - Field camera with a geotag stamp.
- **Map:**
  - Online and offline basemaps, GeoTIFF and GeoPDF overlays, vector overlays.
  - Coordinate grid, rulers and guides.
  - Position mark: a survey monument in the fix colour, with a sight cone towards where the phone faces.
  - North button: the needle shows true north. Tap for north up, and again to follow the compass.
- **Tools:** stakeout, distance and area measuring, Find coordinate, Navigate to.

### AR navigation

- Sensor-based, so ARCore is not needed.
- Opens straight onto a list of nearby destinations, each with Go / Follow and Stakeout.
- Shows the distance ahead or behind and to the left or right.
- Draws a 3 m circle on the ground that turns green when you are inside it.
- Follows a line and hands over to stakeout.

### Import and export

- **Import:** KML/KMZ, GeoJSON, GPX, CSV, Shapefile, GeoPackage, DXF, and SW Maps projects.
- **Export:** KML/KMZ, GeoJSON, GPX, CSV, Shapefile and GeoPackage, with CRS choice.

### App

- **Language:**
  - English by default. Bahasa Indonesia is available in Settings.
  - On Android 13+ the language can also be set in the phone's per-app language setting.
- **Update check:** once a day the app checks GitHub Releases for a newer version. This can be turned off in Settings, and Settings also has "Check for updates now".

[1.1.0]: https://github.com/jokopal/123Map/releases/tag/v1.1.0
[1.0.0]: https://github.com/jokopal/123Map/releases/tag/v1.0.0
