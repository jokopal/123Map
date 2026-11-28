#!/usr/bin/env bash
# Build SQLite -> expat -> PROJ -> GDAL (static, minimal drivers) + GDAL SWIG Java JNI lib
# for one target, then copy stripped outputs to spikes/gdal/out/<target>.
#
# Usage (inside the 123map-gdal-spike container, repo at /work, build volume at /build):
#   build.sh android-arm64-v8a | android-x86_64 | android-armeabi-v7a | host-x86_64
set -euo pipefail
TARGET="${1:?target}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SPIKE="$(cd "$HERE/.." && pwd)"
# shellcheck source=../versions.env
source "$SPIKE/versions.env"
BUILD_ROOT="${BUILD_ROOT:-/build}"
SRC="$BUILD_ROOT/src"
B="$BUILD_ROOT/$TARGET"
P="$B/prefix"
OUT="$SPIKE/out/$TARGET"
JOBS="${JOBS:-$(nproc)}"
mkdir -p "$B" "$P" "$OUT"

COMMON=(-G Ninja -DCMAKE_BUILD_TYPE=MinSizeRel -DCMAKE_INSTALL_PREFIX="$P"
        -DCMAKE_POSITION_INDEPENDENT_CODE=ON
        -DCMAKE_C_FLAGS="-ffunction-sections -fdata-sections"
        -DCMAKE_CXX_FLAGS="-ffunction-sections -fdata-sections")
case "$TARGET" in
  android-*)
    ABI="${TARGET#android-}"
    NDK="${ANDROID_NDK_HOME:?}"
    COMMON+=(-DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake"
             -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static
             -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON)
    STRIP="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
    SYSROOT_INC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/include"
    # jni.h comes from the NDK sysroot; GDAL only needs the headers, never libjvm.
    JNI_ARGS=(-DJAVA_INCLUDE_PATH="$SYSROOT_INC" -DJAVA_INCLUDE_PATH2="$SYSROOT_INC"
              -DJAVA_JVM_LIBRARY=NotNeeded)
    ;;
  host-x86_64)
    STRIP=strip
    JNI_ARGS=()
    ;;
  *) echo "unknown target $TARGET" >&2; exit 2 ;;
esac

step() { echo; echo "=== [$TARGET] $1 $(date -u +%H:%M:%S)"; }
T0=$(date +%s)

step sqlite
cmake -S "$SPIKE/cmake/sqlite" -B "$B/sqlite" "${COMMON[@]}" -DSQLITE_SRC="$SRC/sqlite-amalgamation-$SQLITE_VERSION"
cmake --build "$B/sqlite" -j "$JOBS" && cmake --install "$B/sqlite"

step expat
cmake -S "$SRC/expat-$EXPAT_VERSION" -B "$B/expat" "${COMMON[@]}" \
  -DEXPAT_SHARED_LIBS=OFF -DEXPAT_BUILD_TOOLS=OFF -DEXPAT_BUILD_EXAMPLES=OFF \
  -DEXPAT_BUILD_TESTS=OFF -DEXPAT_BUILD_DOCS=OFF -DEXPAT_BUILD_PKGCONFIG=OFF
cmake --build "$B/expat" -j "$JOBS" && cmake --install "$B/expat"

SQLITE_ARGS=(-DSQLite3_INCLUDE_DIR="$P/include" -DSQLite3_LIBRARY="$P/lib/libsqlite3.a")

step tiff
# ONE libtiff shared by PROJ (geoid grids, gate K-03) and GDAL (GTiff). Only DEFLATE is needed:
# PROJ-data grids are DEFLATE; zlib comes from the system (Android: libz.so, a stable NDK API).
cmake -S "$SRC/tiff-$TIFF_VERSION" -B "$B/tiff" "${COMMON[@]}" \
  -DBUILD_SHARED_LIBS=OFF -Dtiff-tools=OFF -Dtiff-tests=OFF -Dtiff-contrib=OFF -Dtiff-docs=OFF \
  -Dzlib=ON -Dlibdeflate=OFF -Djpeg=OFF -Dold-jpeg=OFF -Djbig=OFF -Dlerc=OFF -Dlzma=OFF -Dzstd=OFF -Dwebp=OFF \
  -Dpixarlog=OFF -Dcxx=OFF
cmake --build "$B/tiff" -j "$JOBS" && cmake --install "$B/tiff"
TIFF_ARGS=(-DTIFF_INCLUDE_DIR="$P/include" -DTIFF_LIBRARY="$P/lib/libtiff.a")

step proj
cmake -S "$SRC/proj-$PROJ_VERSION" -B "$B/proj" "${COMMON[@]}" "${SQLITE_ARGS[@]}" "${TIFF_ARGS[@]}" \
  -DBUILD_SHARED_LIBS=OFF -DENABLE_CURL=OFF -DENABLE_TIFF=ON -DBUILD_APPS=OFF \
  -DBUILD_TESTING=OFF -DBUILD_EXAMPLES=OFF -DEMBED_RESOURCE_FILES=OFF \
  -DEXE_SQLITE3=/usr/bin/sqlite3
cmake --build "$B/proj" -j "$JOBS" && cmake --install "$B/proj"
TP=$(date +%s)

step gdal
# GDAL only adds swig/ (bindings) when BUILD_SHARED_LIBS=ON. We want ONE JNI .so with libgdal
# linked statically (single c++_static copy, dead-code stripping), so lift that guard.
# Idempotent one-line source patch; swig/java links whatever GDAL target exists.
perl -0pi -e 's/if \(BUILD_SHARED_LIBS\)\n  add_subdirectory\(swig\)/if (TRUE) # spike R-1: bindings also for static libgdal\n  add_subdirectory(swig)/' \
  "$SRC/gdal-$GDAL_VERSION/gdal.cmake"
grep -q "spike R-1: bindings also for static libgdal" "$SRC/gdal-$GDAL_VERSION/gdal.cmake"
# Everything static, linked into one JNI library. --exclude-libs hides the static archives'
# symbols so --gc-sections can drop what the SWIG wrappers do not reach.
cmake -S "$SRC/gdal-$GDAL_VERSION" -B "$B/gdal" "${COMMON[@]}" "${SQLITE_ARGS[@]}" "${TIFF_ARGS[@]}" "${JNI_ARGS[@]}" \
  -DCMAKE_SHARED_LINKER_FLAGS="-Wl,--gc-sections -Wl,--exclude-libs,ALL" \
  -DCMAKE_CXX_STANDARD_LIBRARIES="$P/lib/libtiff.a $P/lib/libsqlite3.a -lz -lm" \
  -DCMAKE_C_STANDARD_LIBRARIES="$P/lib/libtiff.a $P/lib/libsqlite3.a -lz -lm" \
  -DBUILD_SHARED_LIBS=OFF -DGDAL_OBJECT_LIBRARIES_POSITION_INDEPENDENT_CODE=ON \
  -DPROJ_DIR="$P/lib/cmake/proj" \
  -DGDAL_USE_EXTERNAL_LIBS=OFF -DGDAL_USE_INTERNAL_LIBS=ON \
  -DGDAL_USE_SQLITE3=ON -DGDAL_USE_EXPAT=ON \
  -DGDAL_USE_TIFF=ON -DGDAL_USE_TIFF_INTERNAL=OFF -DGDAL_USE_ZLIB=ON -DGDAL_USE_ZLIB_INTERNAL=OFF \
  -DEXPAT_INCLUDE_DIR="$P/include" -DEXPAT_LIBRARY="$P/lib/libexpat.a" \
  -DGDAL_USE_LERC_INTERNAL=OFF -DGDAL_USE_QHULL_INTERNAL=OFF -DGDAL_USE_OPENCAD_INTERNAL=OFF \
  -DGDAL_BUILD_OPTIONAL_DRIVERS=OFF -DOGR_BUILD_OPTIONAL_DRIVERS=OFF \
  -DGDAL_ENABLE_DRIVER_GTIFF=ON -DGDAL_ENABLE_DRIVER_VRT=ON \
  -DGDAL_ENABLE_DRIVER_PNG=ON -DGDAL_ENABLE_DRIVER_JPEG=ON -DGDAL_ENABLE_DRIVER_MBTILES=ON \
  -DOGR_ENABLE_DRIVER_SHAPE=ON -DOGR_ENABLE_DRIVER_GEOJSON=ON -DOGR_ENABLE_DRIVER_KML=ON \
  -DOGR_ENABLE_DRIVER_GPX=ON -DOGR_ENABLE_DRIVER_CSV=ON -DOGR_ENABLE_DRIVER_SQLITE=ON \
  -DOGR_ENABLE_DRIVER_GPKG=ON -DOGR_ENABLE_DRIVER_MVT=ON \
  -DBUILD_APPS=OFF -DBUILD_TESTING=OFF -DENABLE_GNM=OFF \
  -DBUILD_PYTHON_BINDINGS=OFF -DBUILD_CSHARP_BINDINGS=OFF \
  -DBUILD_JAVA_BINDINGS=ON -DGDAL_JAVA_GENERATE_JAVADOC=OFF
cmake --build "$B/gdal" -j "$JOBS"
T1=$(date +%s)

step collect
JNI="$B/gdal/swig/java/libgdalalljni.so"
cp "$JNI" "$OUT/libgdalalljni.unstripped.so"
"$STRIP" --strip-unneeded -o "$OUT/libgdalalljni.so" "$JNI"
cp "$P/share/proj/proj.db" "$OUT/proj.db"
cp "$B/gdal/swig/java/gdal.jar" "$OUT/gdal.jar"
rm -rf "$OUT/gdal-data" && cp -r "$SRC/gdal-$GDAL_VERSION/data" "$OUT/gdal-data"
grep -E "^(GDAL_ENABLE_DRIVER|OGR_ENABLE_DRIVER)_[A-Z0-9_]+:BOOL=ON" "$B/gdal/CMakeCache.txt" | sort > "$OUT/enabled-drivers.txt"
{
  echo "target=$TARGET"
  echo "build_seconds_total=$((T1 - T0))"
  echo "build_seconds_gdal=$((T1 - TP))"
  echo "jobs=$JOBS"
  echo "libgdalalljni_unstripped_bytes=$(stat -c %s "$OUT/libgdalalljni.unstripped.so")"
  echo "libgdalalljni_stripped_bytes=$(stat -c %s "$OUT/libgdalalljni.so")"
  echo "libgdalalljni_stripped_gzip9_bytes=$(gzip -9c "$OUT/libgdalalljni.so" | wc -c)"
  echo "libtiff_a_bytes=$(stat -c %s "$P/lib/libtiff.a")"
  echo "tiff_symbols_in_so=$(nm -D --defined-only "$JNI" 2>/dev/null | grep -c ' TIFF' || true)"
  echo "proj_db_bytes=$(stat -c %s "$OUT/proj.db")"
  echo "proj_db_gzip9_bytes=$(gzip -9c "$OUT/proj.db" | wc -c)"
  echo "gdal_jar_bytes=$(stat -c %s "$OUT/gdal.jar")"
  echo "needed=$(readelf -d "$OUT/libgdalalljni.so" | grep NEEDED | sed 's/.*\[\(.*\)\]/\1/' | tr '\n' ' ')"
} | tee "$OUT/sizes.txt"
