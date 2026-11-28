#!/usr/bin/env bash
# Checks that the project GeoPackage written by the storage tests is valid and readable by GDAL (what QGIS uses).
# 1. writes core/storage/build/gpkg-sample/sample.gpkg via ProjectStoreTest.writeSampleForGdal
# 2. runs GDAL's official validate_gpkg.py and a few geometry checks in the pinned GDAL image
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_MNT="$( (cd "$REPO" && pwd -W) 2>/dev/null || echo "$REPO")"
export MSYS_NO_PATHCONV=1
GDAL_IMG=ghcr.io/osgeo/gdal:ubuntu-small-3.11.4

cd "$REPO"
docker compose run --rm build ./gradlew :core:storage:testDebugUnitTest --tests '*ProjectStoreTest.writeSampleForGdal' --console=plain -q

docker run --rm -v "$REPO_MNT/core/storage/build/gpkg-sample:/data:ro" "$GDAL_IMG" bash -euo pipefail -c '
  cp /data/sample.gpkg /tmp/s.gpkg
  python3 /usr/lib/python3/dist-packages/osgeo_utils/samples/validate_gpkg.py /tmp/s.gpkg
  echo "validate_gpkg: OK"
  ogrinfo -ro -so -q /tmp/s.gpkg
  test "$(ogrinfo -ro -q /tmp/s.gpkg -sql "SELECT ST_IsValid(geom) v FROM Bidang_Tanah WHERE name = '"'"'Bidang 1'"'"'" | grep -c "v (Integer) = 1")" = 1
  echo "polygon valid: OK"
'
