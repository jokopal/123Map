#!/usr/bin/env bash
# Download + verify + extract pinned sources into $BUILD_ROOT/src.
# Usage (in container): fetch.sh   (BUILD_ROOT defaults to /build)
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../versions.env
source "$HERE/../versions.env"
BUILD_ROOT="${BUILD_ROOT:-/build}"
mkdir -p "$BUILD_ROOT/dl" "$BUILD_ROOT/src"

grid() { # url sha256: geoid grids are used as-is, not extracted
  local f="$BUILD_ROOT/grids/$(basename "$1")"
  mkdir -p "$BUILD_ROOT/grids"
  [ -f "$f" ] || curl -fsSL --retry 3 -o "$f" "$1"
  local got; got="$(sha256sum "$f" | cut -d' ' -f1)"
  [ "$got" = "$2" ] || { echo "SHA-256 mismatch for $f: got $got want $2" >&2; exit 1; }
  echo "$(basename "$f") $got"
}

fetch() { # name url sha256
  local name="$1" url="$2" sha="$3" f="$BUILD_ROOT/dl/$(basename "$2")"
  [ -f "$f" ] || curl -fsSL --retry 3 -o "$f" "$url"
  local got; got="$(sha256sum "$f" | cut -d' ' -f1)"
  if [ -n "$sha" ] && [ "$got" != "$sha" ]; then
    echo "SHA-256 mismatch for $name: got $got want $sha" >&2; exit 1
  fi
  echo "$name $got"
  case "$f" in
    *.zip) (cd "$BUILD_ROOT/src" && unzip -qo "$f") ;;
    *) tar -xf "$f" -C "$BUILD_ROOT/src" ;;
  esac
}
fetch gdal   "$GDAL_URL"   "$GDAL_SHA256"
fetch proj   "$PROJ_URL"   "$PROJ_SHA256"
fetch sqlite "$SQLITE_URL" "$SQLITE_SHA256"
fetch expat  "$EXPAT_URL"  "$EXPAT_SHA256"
fetch tiff   "$TIFF_URL"   "$TIFF_SHA256"
grid "$EGM96_URL" "$EGM96_SHA256"
grid "$EGM08_URL" "$EGM08_SHA256"
