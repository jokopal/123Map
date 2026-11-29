#!/usr/bin/env bash
# Checks that GDAL/OGR reads every overlay OverlayWriter makes from the import fixtures and from a SW Maps file.
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_MNT="$( (cd "$REPO" && pwd -W) 2>/dev/null || echo "$REPO")"
export MSYS_NO_PATHCONV=1
cd "$REPO"
docker compose -p "${COMPOSE_PROJECT:-123map}" run --rm build ./gradlew :core:io:testDebugUnitTest --tests '*IntegrationTest.writeOverlaysForGdal' --console=plain -q
docker run --rm -v "$REPO_MNT/core/io/build/overlay-sample:/data:ro" -v "$REPO_MNT/scripts:/scripts:ro" ghcr.io/osgeo/gdal:ubuntu-small-3.11.4 python3 /scripts/verify_overlays.py /data
