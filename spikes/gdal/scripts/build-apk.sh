#!/usr/bin/env bash
# Package the Android builds into the spike app and measure per-ABI APK deltas.
# Requires: build.sh android-arm64-v8a, build.sh android-x86_64, make-testdata.sh.
# Runs in the 123map-gdal-spike container with the repo at /work.
set -euo pipefail
SPIKE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO="$(cd "$SPIKE/../.." && pwd)"
APP="$SPIKE/app"
OUT="$SPIKE/out"
ABIS=(arm64-v8a x86_64)

rm -rf "$APP/src/main/jniLibs" "$APP/src/main/assets" "$APP/src/androidTest/assets" "$APP/libs"
for abi in "${ABIS[@]}"; do
  mkdir -p "$APP/src/main/jniLibs/$abi"
  cp "$OUT/android-$abi/libgdalalljni.so" "$APP/src/main/jniLibs/$abi/"
done
mkdir -p "$APP/libs" "$APP/src/main/assets/proj" "$APP/src/androidTest/assets/testdata"
cp "$OUT/android-arm64-v8a/gdal.jar" "$APP/libs/gdal.jar"
cp "$OUT/android-arm64-v8a/proj.db" "$APP/src/main/assets/proj/proj.db"
cp "$OUT/testdata/"test.* "$APP/src/androidTest/assets/testdata/"
# EGM96 (2.7 MB) rides along so the device test proves the geoid gate; EGM2008 (80 MB) stays out.
cp "${BUILD_ROOT:-/build}/grids/us_nga_egm96_15.tif" "$APP/src/androidTest/assets/testdata/"

gw() { "$REPO/gradlew" --no-daemon -q -p "$APP" "$@"; }
collect() { # variant-name
  rm -rf "$OUT/apk/$1" && mkdir -p "$OUT/apk/$1"
  cp "$APP"/build/outputs/apk/release/*.apk "$OUT/apk/$1/"
}
gw clean assembleRelease -PwithGdal=false && collect baseline
gw clean assembleRelease -PwithGdal=true && collect gdal
gw clean assembleRelease -PwithGdal=true -PlegacyPackaging=true && collect gdal-compressed
gw assembleDebugAndroidTest -PwithGdal=true
mkdir -p "$OUT/apk/androidTest" && cp "$APP"/build/outputs/apk/androidTest/debug/*.apk "$OUT/apk/androidTest/"

{
  for v in baseline gdal gdal-compressed; do
    for abi in "${ABIS[@]}"; do
      f=$(ls "$OUT/apk/$v/"*"$abi"*.apk)
      echo "apk_${v}_${abi}_bytes=$(stat -c %s "$f")"
    done
  done
  for abi in "${ABIS[@]}"; do
    f=$(ls "$OUT/apk/gdal/"*"$abi"*.apk)
    echo "--- entries in gdal $abi APK (name, size, compressed):"
    unzip -v "$f" | awk 'NR>3 && $8 != "" {print $8, $1, $3}' | grep -E "lib/|proj.db|classes" || true
  done
} | tee "$OUT/apk-sizes.txt"
