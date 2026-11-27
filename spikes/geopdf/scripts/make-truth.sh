#!/usr/bin/env bash
# gdalinfo reference ("truth") for every PDF. Runs in ghcr.io/osgeo/gdal:ubuntu-full-3.11.4
# (ubuntu-small has no PDF *read* support: no Poppler/PDFium).
# Usage: make-truth.sh <dir-with-pdfs> [<more dirs>...]   -> writes <name>.gdalinfo.json/.txt next to each PDF
set -euo pipefail
for d in "$@"; do
  for f in "$d"/*.pdf; do
    b="${f%.pdf}"
    gdalinfo -json "$f" > "$b.gdalinfo.json"
    gdalinfo "$f" > "$b.gdalinfo.txt"
    echo "truth: $f"
  done
done
gdalinfo --version
