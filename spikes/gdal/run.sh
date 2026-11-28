#!/usr/bin/env bash
# Host-side driver for spike R-1 (Git Bash on Windows or any POSIX shell with Docker).
# Steps: image | fetch | testdata | build <target> | host-check | apk | all
# Build trees live in the Docker volume "gdal-spike-work"; results land in spikes/gdal/out/.
set -euo pipefail
SPIKE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$SPIKE/../.." && pwd)"
# Docker Desktop on Windows needs a native path for bind mounts.
REPO_MNT="$( (cd "$REPO" && pwd -W) 2>/dev/null || echo "$REPO")"
SPIKE_MNT="$( (cd "$SPIKE" && pwd -W) 2>/dev/null || echo "$SPIKE")"
source "$SPIKE/versions.env"
IMG=123map-gdal-spike
GDAL_IMG="ghcr.io/osgeo/gdal:ubuntu-small-$GDAL_VERSION"
export MSYS_NO_PATHCONV=1

in_spike() {
  docker run --rm -v "$REPO_MNT:/work" -v gdal-spike-work:/build \
    -v 123map_gradle-cache:/root/.gradle -e GRADLE_OPTS=-Dorg.gradle.daemon=false \
    -w /work "$IMG" "$@"
}

case "${1:-all}" in
  image)
    docker image inspect 123map-android-build >/dev/null 2>&1 ||
      docker build -t 123map-android-build -f "$REPO_MNT/docker/android.Dockerfile" "$REPO_MNT"
    docker build -t "$IMG" -f "$SPIKE_MNT/Dockerfile" "$SPIKE_MNT" ;;
  fetch) in_spike bash /work/spikes/gdal/scripts/fetch.sh ;;
  testdata)
    docker run --rm -v "$REPO_MNT:/work" "$GDAL_IMG" \
      bash /work/spikes/gdal/scripts/make-testdata.sh /work/spikes/gdal/out/testdata ;;
  build) in_spike bash /work/spikes/gdal/scripts/build.sh "${2:?target}" ;;
  host-check) in_spike bash /work/spikes/gdal/scripts/run-host-check.sh ;;
  apk) in_spike bash /work/spikes/gdal/scripts/build-apk.sh ;;
  all)
    "$0" image; "$0" fetch; "$0" testdata
    for t in host-x86_64 android-arm64-v8a android-x86_64 android-armeabi-v7a; do "$0" build "$t"; done
    "$0" host-check; "$0" apk ;;
  *) echo "usage: $0 image|fetch|testdata|build <target>|host-check|apk|all" >&2; exit 2 ;;
esac
