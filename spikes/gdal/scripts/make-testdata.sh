#!/usr/bin/env bash
# Generate test.shp (3 polygons), test.tif (64x48) and the gdaltransform reference value
# with the official GDAL image. Runs inside ghcr.io/osgeo/gdal:ubuntu-small-<GDAL_VERSION>.
# Usage: make-testdata.sh <outdir>
set -euo pipefail
OUT="${1:?outdir}"
mkdir -p "$OUT"
cd "$OUT"
rm -f test.* reference.txt
cat > polys.csv <<'CSV'
id,name,WKT
1,a,"POLYGON((106.80 -6.20,106.81 -6.20,106.81 -6.21,106.80 -6.21,106.80 -6.20))"
2,b,"POLYGON((106.82 -6.20,106.83 -6.20,106.83 -6.21,106.82 -6.21,106.82 -6.20))"
3,c,"POLYGON((106.84 -6.20,106.85 -6.20,106.85 -6.21,106.84 -6.21,106.84 -6.20))"
CSV
ogr2ogr -f "ESRI Shapefile" test.shp polys.csv -a_srs EPSG:4326 -oo GEOM_POSSIBLE_NAMES=WKT -oo KEEP_GEOM_COLUMNS=NO -nlt POLYGON
rm polys.csv
gdal_create -of GTiff -outsize 64 48 -bands 1 -ot Byte -burn 7 -a_srs EPSG:32748 \
  -a_ullr 700000 9315000 700640 9314520 test.tif
# gdaltransform uses x=lon, y=lat for EPSG:4326 (traditional GIS order).
echo "106.8 -6.2" | gdaltransform -s_srs EPSG:4326 -t_srs EPSG:32750 -output_xy > reference.txt
{ gdalinfo --version; ogrinfo -so -al test.shp | grep -E "Feature Count|Geometry"; gdalinfo test.tif | grep "Size is"; cat reference.txt; } | tee testdata-info.txt
