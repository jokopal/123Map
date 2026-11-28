#!/usr/bin/env bash
# Functional proof on linux-x86_64: run the same SpikeChecks (used by the Android
# instrumented test) on a JVM against the host-x86_64 build of the identical GDAL/PROJ
# configuration. Requires: build.sh host-x86_64 and make-testdata.sh already run.
set -euo pipefail
SPIKE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$SPIKE/out"
LIB="$OUT/host-x86_64"
CLS="${BUILD_ROOT:-/build}/hostcheck-classes"
rm -rf "$CLS" && mkdir -p "$CLS"
javac -d "$CLS" -cp "$LIB/gdal.jar" \
  "$SPIKE/app/src/main/java/app/map123/spike/gdal/SpikeChecks.java" "$SPIKE/host/HostCheck.java"
# Geoid grids go next to proj.db so PROJ finds them on its search path (gate K-03).
cp "${BUILD_ROOT:-/build}/grids/"*.tif "$LIB/"
# proj.db lives next to the JNI lib in out/host-x86_64; no GDAL_DATA, no system PROJ.
env -u PROJ_DATA -u PROJ_LIB -u GDAL_DATA \
  java -Djava.library.path="$LIB" -cp "$CLS:$LIB/gdal.jar" HostCheck "$LIB" "$OUT/testdata" \
  | tee "$OUT/host-check.txt"
