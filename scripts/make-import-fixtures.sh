#!/usr/bin/env bash
# Regenerates core/io/src/test/resources/imports/ with ogr2ogr and cs2cs from the pinned GDAL image (no network).
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_MNT="$( (cd "$REPO" && pwd -W) 2>/dev/null || echo "$REPO")"
export MSYS_NO_PATHCONV=1
mkdir -p "$REPO/core/io/src/test/resources/imports"
docker run --rm --network none \
  -v "$REPO_MNT/scripts:/scripts:ro" -v "$REPO_MNT/core/io/src/test/resources/imports:/out" \
  ghcr.io/osgeo/gdal:ubuntu-small-3.11.4 python3 -I /scripts/make_import_fixtures.py /out
