#!/usr/bin/env bash
# Host-side driver for spike R-2 (GeoPDF). Git Bash on Windows or any POSIX shell with Docker.
# Steps: testdata | fetch-real | truth | test | render | android | all
set -euo pipefail
SPIKE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$SPIKE/../.." && pwd)"
REPO_MNT="$( (cd "$REPO" && pwd -W) 2>/dev/null || echo "$REPO")"
export MSYS_NO_PATHCONV=1
W=/work/spikes/geopdf
REAL_URL="https://prd-tnm.s3.amazonaws.com/StagedProducts/Maps/USTopo/PDF/CO/CO_Boulder_20220325_TM_geo.pdf"
REAL_SHA256="95abc768ba182ed01e8053cd7fbc0a22c10aef1bc2e26379fd671eb622b10bfb"

case "${1:-all}" in
  testdata)   # GDAL 3.10.3: last release that can still WRITE OGC_BP
    docker run --rm -v "$REPO_MNT:/work" ghcr.io/osgeo/gdal:ubuntu-small-3.10.3 \
      bash $W/scripts/make-testdata.sh $W/data/synthetic ;;
  fetch-real) # one public-domain USGS US Topo (single file, not committed)
    mkdir -p "$SPIKE/data/real"
    f="$SPIKE/data/real/$(basename "$REAL_URL")"
    [ -f "$f" ] || curl -fsSL -A "geopdf-spike/0.1" -o "$f" "$REAL_URL"
    echo "$REAL_SHA256  $f" | sha256sum -c - ;;
  truth)      # gdalinfo with PDF read support (PDFium) = reference
    docker run --rm -v "$REPO_MNT:/work" ghcr.io/osgeo/gdal:ubuntu-full-3.11.4 \
      bash $W/scripts/make-truth.sh $W/data/synthetic $W/data/real ;;
  test)
    docker run --rm -v "$REPO_MNT:/work" -v 123map_gradle-cache:/root/.gradle \
      -e GRADLE_OPTS=-Dorg.gradle.daemon=false -w $W/jvm 123map-android-build \
      gradle --no-daemon -q test ;;
  render)     # desktop PDFium proxy for android.graphics.pdf.PdfRenderer (see docs)
    docker run --rm -v "$REPO_MNT:/work" -v 123map_pip-cache:/root/.cache/pip -w $W python:3.12-slim \
      bash -c "pip install -q pypdfium2==4.30.0 && python3 -I scripts/render_proxy.py data/synthetic/a1_raster.pdf data/real/$(basename "$REAL_URL")" ;;
  android)    # compile the on-device harness (T3 gate); running it needs a device/emulator
    mkdir -p "$SPIKE/android/build/harness-assets"
    for f in data/synthetic/iso.pdf data/synthetic/ogc.pdf data/synthetic/a1_raster.pdf "data/real/$(basename "$REAL_URL")"; do
      [ -f "$SPIKE/$f" ] && cp "$SPIKE/$f" "$SPIKE/android/build/harness-assets/"
    done
    docker run --rm -v "$REPO_MNT:/work" -v 123map_gradle-cache:/root/.gradle       -e GRADLE_OPTS=-Dorg.gradle.daemon=false -w /work 123map-android-build       ./gradlew --no-daemon -q -p $W/android assembleDebug assembleDebugAndroidTest ;;
  all) "$0" testdata; "$0" fetch-real; "$0" truth; "$0" test; "$0" render ;;
  *) echo "usage: $0 testdata|fetch-real|truth|test|render|android|all" >&2; exit 2 ;;
esac
