"""Makes the bundled EGM96 grid and its test references. Run through make-egm96.sh: make_egm96.py <tif> <main resources> <test resources>

The source is us_nga_egm96_15.tif of PROJ-data ("Derived from work by NGA. Public Domain").
"""
import random
import subprocess
import sys

import numpy as np
from osgeo import gdal

gdal.UseExceptions()
TIF, MAIN, TEST = sys.argv[1:4]
OFFSET, SCALE = -108.0, 0.003

ds = gdal.Open(TIF)
grid = ds.GetRasterBand(1).ReadAsArray().astype("f8")
assert grid.shape == (721, 1440) and np.isfinite(grid).all()
grid = np.roll(grid, -720, axis=1)  # from 180°W to 0°E
raw = np.rint((grid - OFFSET) / SCALE)
assert raw.min() >= 0 and raw.max() <= 65535
assert abs(raw * SCALE + OFFSET - grid).max() <= SCALE / 2 + 1e-6
header = (
    "P5\n# Geoid file in PGM format for the GeographicLib::Geoid class\n# Description WGS84 EGM96, 15-minute grid\n"
    "# Source NGA, converted from us_nga_egm96_15.tif of PROJ-data, public domain\n"
    f"# Offset {OFFSET:g}\n# Scale {SCALE:g}\n# Origin 90N 0E\n# AREA_OR_POINT Point\n# Vertical_Datum WGS84\n1440 721\n65535\n"
)
with open(f"{MAIN}/egm96-15.pgm", "wb") as f:
    f.write(header.encode("ascii") + raw.astype(">u2").tobytes())

# A regional grid (West Java) as GDAL writes GTX.
gdal.Translate(f"{TEST}/jabar.gtx", TIF, format="GTX", projWin=[105.875, -5.125, 109.125, -8.125])

# Bilinear undulations by PROJ, from the original grid.
random.seed(96)
pts = [(round(random.uniform(-89.9, 89.9), 6), round(random.uniform(-179.9, 179.9), 6)) for _ in range(300)]
pts += [(round(random.uniform(-8, -5.3), 6), round(random.uniform(106.1, 108.9), 6)) for _ in range(40)]
pts += [(89.999, 12.3), (-89.999, -45.6), (0.1, 179.99), (0.1, -179.99), (45.3, 0.01), (45.3, -0.01), (-6.9147, 107.6098)]
out = subprocess.run(
    ["cct", "-d", "6", "+proj=pipeline", "+step", "+proj=unitconvert", "+xy_in=deg", "+xy_out=rad", "+step", "+proj=vgridshift",
     f"+grids={TIF}", "+multiplier=1", "+step", "+proj=unitconvert", "+xy_in=rad", "+xy_out=deg"],
    input="".join(f"{lo!r} {la!r} 0 0\n" for la, lo in pts), capture_output=True, text=True, check=True).stdout
lines = out.strip().splitlines()
assert len(lines) == len(pts)
with open(f"{TEST}/egm96_bilinear.csv", "w", newline="\n") as f:
    f.write("lat,lon,undulation\n")
    for (la, lo), line in zip(pts, lines):
        f.write(f"{la!r},{lo!r},{line.split()[2]}\n")
