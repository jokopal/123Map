#!/usr/bin/env bash
# Deterministic GeoPDF test data for spike R-2. Runs inside ghcr.io/osgeo/gdal:ubuntu-small-3.10.3
# (GDAL 3.11 removed OGC_BP *writing*; 3.10 is the last release that can still write it).
# Usage: make-testdata.sh <outdir>
set -euo pipefail
OUT="${1:?outdir}"
mkdir -p "$OUT"
cd "$OUT"
rm -f ./*.pdf ./*.tif ./*.aux.xml

# 1. Brief's base raster: 1024x768, 10 m pixels, UTM 50S.
gdal_create -of GTiff -outsize 1024 768 -bands 3 -burn 200 -a_srs EPSG:32750 \
  -a_ullr 700000 9320000 710240 9312320 base.tif

# 2. The two mandatory variants (brief commands, verbatim).
gdal_translate -q -of PDF -co GEO_ENCODING=ISO32000 base.tif iso.pdf
gdal_translate -q -of PDF -co GEO_ENCODING=OGC_BP   base.tif ogc.pdf

# 3. Robustness variants (same base unless noted).
#    margin: neatline inset from the page edge, so map area != page.
gdal_translate -q -of PDF -co GEO_ENCODING=ISO32000 -co MARGIN=36 base.tif iso_margin.pdf
gdal_translate -q -of PDF -co GEO_ENCODING=OGC_BP   -co MARGIN=36 base.tif ogc_margin.pdf
#    dpi300: page size in points differs from pixel count.
gdal_translate -q -of PDF -co GEO_ENCODING=ISO32000 -co DPI=300 base.tif iso_dpi300.pdf
gdal_translate -q -of PDF -co GEO_ENCODING=OGC_BP   -co DPI=300 base.tif ogc_dpi300.pdf
#    both encodings in one file (seen in the wild).
gdal_translate -q -of PDF -co GEO_ENCODING=BOTH base.tif both.pdf
#    geographic CRS (EPSG:4326), roughly Bandung area.
gdal_create -of GTiff -outsize 800 600 -bands 3 -burn 120 -a_srs EPSG:4326 \
  -a_ullr 107.50 -6.80 107.70 -6.95 base4326.tif
gdal_translate -q -of PDF -co GEO_ENCODING=ISO32000 base4326.tif iso_4326.pdf
gdal_translate -q -of PDF -co GEO_ENCODING=OGC_BP   base4326.tif ogc_4326.pdf
#    uncompressed streams (no FlateDecode anywhere); quarter size to stay small.
gdal_translate -q -of PDF -outsize 25% 25% -co GEO_ENCODING=ISO32000 -co STREAM_COMPRESS=NONE -co COMPRESS=NONE base.tif iso_nocompress.pdf

# 4. Render-cost fixture (NOT committed, ~A1 at 300 dpi): 7016x9933 px RGB raster with
#    non-trivial content so JPEG decode cost is realistic. Page = 594x841 mm at DPI=300.
python3 - <<'PY'
import numpy as np
from osgeo import gdal, osr
W, H = 7016, 9933
drv = gdal.GetDriverByName("GTiff")
ds = drv.Create("a1.tif", W, H, 3, gdal.GDT_Byte, ["TILED=YES", "COMPRESS=DEFLATE"])
ds.SetGeoTransform([700000, 2.0, 0, 9340000, 0, -2.0])
s = osr.SpatialReference(); s.ImportFromEPSG(32750); ds.SetProjection(s.ExportToWkt())
x = np.arange(W, dtype=np.float32)
for y0 in range(0, H, 512):
    y = np.arange(y0, min(H, y0 + 512), dtype=np.float32)[:, None]
    for b in range(3):
        v = 128 + 60*np.sin(x/(37.0+11*b)) * np.cos(y/(53.0+7*b)) + 40*np.sin((x+y)/(400.0+50*b))
        v += ((x.astype(np.int32) ^ y.astype(np.int32)) & 15) * 2  # fine texture
        ds.GetRasterBand(b+1).WriteArray(np.clip(v, 0, 255).astype(np.uint8), 0, y0)
ds = None
PY
gdal_translate -q -of PDF -co GEO_ENCODING=ISO32000 -co DPI=300 -co COMPRESS=JPEG -co JPEG_QUALITY=75 a1.tif a1_raster.pdf
rm -f a1.tif

ls -l
