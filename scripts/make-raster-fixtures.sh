#!/usr/bin/env bash
# Regenerates core/raster/src/test/resources/raster/ with the pinned GDAL image (no network).
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_MNT="$( (cd "$REPO" && pwd -W) 2>/dev/null || echo "$REPO")"
export MSYS_NO_PATHCONV=1
mkdir -p "$REPO/core/raster/src/test/resources/raster"
docker run --rm --network none \
  -v "$REPO_MNT/scripts:/scripts:ro" -v "$REPO_MNT/core/raster/src/test/resources/raster:/out" \
  ghcr.io/osgeo/gdal:ubuntu-small-3.11.4 python3 -I /scripts/make_raster_fixtures.py /out
