#!/usr/bin/env bash
# Checks every export format against GDAL/OGR (what QGIS uses).
# 0. the CRS definitions of core:geo (build/crs-wkt, by CrsTest): GDAL must recognise every one (verify_export_crs.py)
# 1. writes core/io/build/export-sample/ via ExporterTest.writeSamplesForGdal (GeoJSON, CSV, GPX, KML, KMZ, SHP, GPKG, DXF, SWMZ)
# 2. in the pinned GDAL image: ogrinfo -al -so of every file, validate_gpkg.py on the GeoPackage copy, then
#    scripts/verify_export.py (feature counts, geometry types, fields/values, validity, ogr2ogr round trip;
#    exports in other CRSs against ogr2ogr and cs2cs)
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_MNT="$( (cd "$REPO" && pwd -W) 2>/dev/null || echo "$REPO")"
export MSYS_NO_PATHCONV=1
GDAL_IMG=ghcr.io/osgeo/gdal:ubuntu-small-3.11.4

cd "$REPO"
docker compose -p 123map run --rm build ./gradlew :core:geo:test --tests '*CrsTest' :core:io:testDebugUnitTest --tests '*ExporterTest.writeSamplesForGdal' --console=plain -q

docker run --rm -v "$REPO_MNT/core/io/build/export-sample:/data:ro" -v "$REPO_MNT/core/geo/build/crs-wkt:/crs-wkt:ro" -v "$REPO_MNT/scripts:/scripts:ro" "$GDAL_IMG" bash -euo pipefail -c '
  python3 /scripts/verify_export_crs.py /crs-wkt
  cp -r /data /tmp/x
  cd /tmp/x
  for f in geojson/*.geojson csv/*.csv gpx/*.gpx kml/*.kml; do
    echo "=== ogrinfo -al -so $f"; ogrinfo -ro -al -so "$f" | grep -E "^(Layer name|Geometry|Feature Count)"
  done
  echo "=== ogrinfo -al -so kmz/Contoh_Ekspor.kmz (doc.kml)"
  ogrinfo -ro -al -so /vsizip/kmz/Contoh_Ekspor.kmz/doc.kml | grep -E "^(Layer name|Geometry|Feature Count)"
  for f in shapefile/*.zip; do
    echo "=== ogrinfo -al -so $f"; ogrinfo -ro -al -so "/vsizip/$f" | grep -E "^(Layer name|Geometry|Feature Count)"
  done
  echo "=== ogrinfo -al -so dxf/Contoh_Ekspor.dxf"
  ogrinfo -ro -al -so dxf/Contoh_Ekspor.dxf | grep -E "^(Layer name|Geometry|Feature Count)"
  echo "=== ogrinfo -al -so geopackage/Contoh_Ekspor.gpkg"
  ogrinfo -ro -al -so geopackage/Contoh_Ekspor.gpkg | grep -E "^(Layer name|Geometry|Feature Count)"
  python3 /usr/lib/python3/dist-packages/osgeo_utils/samples/validate_gpkg.py geopackage/Contoh_Ekspor.gpkg
  for f in crs/*/geopackage/*.gpkg; do
    python3 /usr/lib/python3/dist-packages/osgeo_utils/samples/validate_gpkg.py "$f"
  done
  echo "validate_gpkg: OK"
  echo
  python3 /scripts/verify_export.py /tmp/x
'
