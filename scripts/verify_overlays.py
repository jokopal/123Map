"""Reads every overlay with GDAL: feature count, geometry kind, validity, WGS84 range. See verify-import.sh."""
import glob
import os
import sys

from osgeo import gdal

gdal.UseExceptions()
KIND = {"POINT": "POINT", "LINE": "LINESTRING", "POLYGON": "POLYGON"}
bad = 0
files = sorted(glob.glob(os.path.join(sys.argv[1], "*.geojson")))
for path in files:
    features, with_geometry, kind = open(path[:-8] + ".expected").read().split()
    problems = []
    ds = gdal.OpenEx(path, gdal.OF_VECTOR)  # the layer lives only as long as this
    layer = ds.GetLayer(0)
    n = g = 0
    for f in layer:
        n += 1
        geometry = f.GetGeometryRef()
        if geometry is None:
            continue
        g += 1
        name = geometry.GetGeometryName().replace("MULTI", "")
        if name != KIND[kind]:
            problems.append(f"{name} in a {kind} layer")
        if not geometry.IsValid():
            problems.append(f"invalid geometry in feature {f.GetFID()}")
        w, e, s, north = geometry.GetEnvelope()
        if w < -180 or e > 180 or s < -90 or north > 90:
            problems.append("outside WGS84")
    if n != int(features):
        problems.append(f"{n} features, expected {features}")
    # Incomplete lines and polygons have no valid GeoJSON geometry, so fewer is allowed, more is not.
    if g > int(with_geometry):
        problems.append(f"{g} geometries, at most {with_geometry}")
    print(("FAIL " if problems else "ok   ") + os.path.basename(path), f"{n} features, {g}/{with_geometry} geometries", *problems)
    bad += bool(problems)
print(f"{len(files)} overlays, {bad} failures")
sys.exit(1 if bad or not files else 0)
