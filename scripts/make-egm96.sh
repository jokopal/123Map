#!/usr/bin/env bash
# Regenerates core/geo/src/main/resources/app/map123/core/geo/egm96-15.pgm and its test references from the public-domain NGA grid in PROJ-data.
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_MNT="$( (cd "$REPO" && pwd -W) 2>/dev/null || echo "$REPO")"
MAIN=core/geo/src/main/resources/app/map123/core/geo
TEST=core/geo/src/test/resources/geoid
mkdir -p "$REPO/$MAIN" "$REPO/$TEST" "$REPO/build/egm96"
TIF="$REPO/build/egm96/us_nga_egm96_15.tif"
[ -f "$TIF" ] || curl -fsSL -o "$TIF" https://cdn.proj.org/us_nga_egm96_15.tif
echo "db493027562c9b004d7220fa881f5603adada4e1c5029b933fa7de4547b0e78d *$TIF" | sha256sum -c -
MSYS_NO_PATHCONV=1 docker run --rm --network none -v "$REPO_MNT/scripts:/scripts:ro" -v "$REPO_MNT/build/egm96:/in:ro" \
  -v "$REPO_MNT/$MAIN:/main" -v "$REPO_MNT/$TEST:/test" \
  ghcr.io/osgeo/gdal:ubuntu-small-3.11.4 python3 -I /scripts/make_egm96.py /in/us_nga_egm96_15.tif /main /test
rm -f "$REPO/$TEST"/*.aux.xml
ls -l "$REPO/$MAIN" "$REPO/$TEST"
