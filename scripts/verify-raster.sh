#!/usr/bin/env bash
# Compares the MBTiles of core:raster with gdalwarp: samples in every compression and layout (GDAL 3.11.4), position
# error below 1 output pixel (limits in verify_raster.py are tighter), small colour difference, transparency, pyramid.
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_MNT="$( (cd "$REPO" && pwd -W) 2>/dev/null || echo "$REPO")"
export MSYS_NO_PATHCONV=1
IMAGE=ghcr.io/osgeo/gdal:ubuntu-small-3.11.4
OUT="$REPO/core/raster/build/raster-samples"
rm -rf "$OUT"
mkdir -p "$OUT"
gdal() { docker run --rm --network none -v "$REPO_MNT/scripts:/scripts:ro" -v "$REPO_MNT/core/raster/build/raster-samples:/data" "$IMAGE" "$@"; }
gdal python3 /scripts/make_raster_samples.py /data
cd "$REPO"
docker compose -p "${COMPOSE_PROJECT:-123map}" run --rm -e RASTER_SAMPLES=/work/core/raster/build/raster-samples build \
  ./gradlew :core:raster:testDebugUnitTest --tests '*GdalSamplesTest' --rerun --console=plain -q
gdal python3 /scripts/verify_raster.py /data
