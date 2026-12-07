# Changelog

All notable changes to 123Map. The format follows [Keep a Changelog](https://keepachangelog.com/) and versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Map

- **Position mark:** a survey monument in the fix colour, with a sight cone that shows where the phone faces. The cone hides while the heading is unknown.
- **North button:**
  - The needle always points to true north on screen.
  - Tap once for north up. Tap again to follow the compass, so the map turns with the phone.
  - The choice is remembered.
- **Compass:** the sensor is off in the background, and on the map while AR or stakeout is open.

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

[1.0.0]: https://github.com/jokopal/123Map/releases/tag/v1.0.0
