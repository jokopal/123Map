"""Checks the sample exports written by ExporterTest.writeSamplesForGdal with GDAL/OGR.

Run inside the GDAL image (see verify-export.sh): python3 verify_export.py <export-sample dir>
For every dataset: feature count, geometry types, a few fields/values, geometry validity, and an ogr2ogr
round trip to GeoPackage that must keep the same count and geometry types.
"""
import os
import subprocess
import sys
import zipfile

from osgeo import gdal, osr

gdal.UseExceptions()
ROOT = sys.argv[1]
failures = []
checked = 0


def geom_types(layer):
    types = []
    layer.ResetReading()
    for f in layer:
        g = f.GetGeometryRef()
        types.append(g.GetGeometryName() if g is not None else "None")
    return sorted(set(types))


def check(path, layer_name, count, types, fields=(), values=None, oo=()):
    global checked
    checked += 1
    label = f"{path} :: {layer_name}"
    try:
        ds = gdal.OpenEx(os.path.join(ROOT, path) if not path.startswith("/vsi") else path, gdal.OF_VECTOR, open_options=list(oo))
        lyr = ds.GetLayerByName(layer_name)
        if lyr is None:
            raise AssertionError(f"layer missing; have {[ds.GetLayer(i).GetName() for i in range(ds.GetLayerCount())]}")
        n = lyr.GetFeatureCount()
        if n != count:
            raise AssertionError(f"count {n} != {count}")
        got = geom_types(lyr)
        if got != sorted(types):
            raise AssertionError(f"geometry types {got} != {sorted(types)}")
        defn = lyr.GetLayerDefn()
        names = [defn.GetFieldDefn(i).GetName() for i in range(defn.GetFieldCount())]
        missing = [f for f in fields if f not in names]
        if missing:
            raise AssertionError(f"fields missing {missing}; have {names}")
        lyr.ResetReading()
        for f in lyr:
            g = f.GetGeometryRef()
            if g is not None and not g.IsValid():
                raise AssertionError(f"invalid geometry in feature {f.GetFID()}")
        if values:
            lyr.ResetReading()
            first = lyr.GetNextFeature()
            for k, v in values.items():
                if first.GetField(k) != v:
                    raise AssertionError(f"{k} = {first.GetField(k)!r}, expected {v!r}")
        # ogr2ogr round trip
        out = f"/tmp/rt/{checked}.gpkg"
        src = path if path.startswith("/vsi") else os.path.join(ROOT, path)
        cmd = ["ogr2ogr", "-f", "GPKG", out, src, layer_name, "-nln", "rt"]
        for o in oo:
            cmd += ["-oo", o]
        subprocess.run(cmd, check=True, capture_output=True, text=True)
        rt_ds = gdal.OpenEx(out, gdal.OF_VECTOR)
        rt = rt_ds.GetLayerByName("rt")
        if rt.GetFeatureCount() != count or geom_types(rt) != sorted(types):
            raise AssertionError(f"round trip changed data: {rt.GetFeatureCount()} {geom_types(rt)}")
        print(f"OK   {label}: {count} x {','.join(sorted(types))}; round trip OK")
    except Exception as e:  # report every failure, not only the first
        failures.append(f"{label}: {e}")
        print(f"FAIL {label}: {e}")


os.makedirs("/tmp/rt", exist_ok=True)
POINT_FIELDS = ("name", "uuid", "Kode Patok", "Tinggi", "lat", "lon", "ellips_h", "ortho_h", "fix", "acc_h", "acc_v",
                "sats", "hdop", "pdop", "time", "avg_epochs", "antenna_h", "source")

# GeoJSON (layer name from the "name" member)
check("geojson/Patok_Batas.geojson", "Patok Batas", 3, ["POINT"], POINT_FIELDS,
      {"Kode Patok": "BPN-01", "fix": "RTK_FIX", "avg_epochs": 30, "acc_h": 0.012})
check("geojson/Jalan.geojson", "Jalan", 1, ["LINESTRING"], ("n_vertices", "length_m", "vertices"))
check("geojson/Bidang_Tanah.geojson", "Bidang Tanah", 2, ["None", "POLYGON"], ("area_m2", "perim_m"))
check("geojson/Tracks.geojson", "Tracks", 1, ["LINESTRING"], ("n_vertices", "start", "end"))

# CSV: points via lat/lon columns, lines/polygons via the WKT column
XY = ("X_POSSIBLE_NAMES=lon", "Y_POSSIBLE_NAMES=lat")
check("csv/Patok_Batas.csv", "Patok_Batas", 3, ["POINT"], POINT_FIELDS, {"Kode Patok": "BPN-01", "fix": "RTK_FIX"}, oo=XY)
check("csv/Jalan.csv", "Jalan", 1, ["LINESTRING"])
check("csv/Bidang_Tanah.csv", "Bidang_Tanah", 2, ["None", "POLYGON"])
check("csv/Tracks.csv", "Tracks", 1, ["LINESTRING"])

# GPX 1.1
check("gpx/Contoh_Ekspor.gpx", "waypoints", 3, ["POINT"], ("name", "ele", "time", "fix", "sat", "hdop", "pdop", "m123_fix", "m123_acc_h", "m123_Kode_Patok"),
      {"name": "P1", "fix": "dgps", "m123_fix": "RTK_FIX"})
check("gpx/Contoh_Ekspor.gpx", "tracks", 3, ["MULTILINESTRING"])
check("gpx/Contoh_Ekspor.gpx", "track_points", 12, ["POINT"], ("ele", "time", "m123_acc_h"))

# KML and KMZ (one layer per Folder)
for src in ("kml/Contoh_Ekspor.kml", "/vsizip/" + os.path.join(ROOT, "kmz/Contoh_Ekspor.kmz") + "/doc.kml"):
    check(src, "Patok Batas", 3, ["POINT"], ("Name", "Description"))
    check(src, "Jalan", 1, ["LINESTRING"])
    check(src, "Bidang Tanah", 1, ["POLYGON"])
    check(src, "Tracks", 1, ["LINESTRING"])
with zipfile.ZipFile(os.path.join(ROOT, "kmz/Contoh_Ekspor.kmz")) as z:
    names = z.namelist()
    if names[0] != "doc.kml" or "files/foto/p1.jpg" not in names:
        failures.append(f"kmz entries wrong: {names}")
    else:
        print("OK   kmz: doc.kml first, photo embedded")

# Shapefile, one zip per layer
for name, count, types in (("Patok_Batas", 3, ["POINT"]), ("Jalan", 1, ["LINESTRING"]),
                           ("Bidang_Tanah", 2, ["None", "POLYGON"]), ("Tracks", 1, ["LINESTRING"])):
    zpath = os.path.join(ROOT, f"shapefile/{name}.zip")
    with zipfile.ZipFile(zpath) as z:
        exts = sorted(n.rsplit(".", 1)[1] for n in z.namelist())
        if exts != ["cpg", "dbf", "prj", "shp", "shx"]:
            failures.append(f"{name}.zip has {exts}")
    fields = ("Kode_Patok", "Keterangan", "Keterang_2", "acc_h", "avg_epochs") if name == "Patok_Batas" else ()
    values = {"Keterangan": "Batas desa Cibiru – Cileunyi", "avg_epochs": 30} if name == "Patok_Batas" else None
    check(f"/vsizip/{zpath}", name, count, types, fields, values)
ds = gdal.OpenEx(f"/vsizip/{ROOT}/shapefile/Patok_Batas.zip", gdal.OF_VECTOR)
srs = ds.GetLayer(0).GetSpatialRef()
wgs84 = osr.SpatialReference()
wgs84.ImportFromEPSG(4326)
if srs is None or not srs.IsSame(wgs84, ["IGNORE_DATA_AXIS_TO_SRS_AXIS_MAPPING=YES", "CRITERION=EQUIVALENT_EXCEPT_AXIS_ORDER_GEOGCRS"]):
    failures.append(f"shapefile CRS is not WGS84: {None if srs is None else srs.ExportToWkt()}")
else:
    print("OK   shapefile .prj is WGS84 (EPSG:4326)")

# GeoPackage clean copy
check("geopackage/Contoh_Ekspor.gpkg", "Patok_Batas", 3, ["POINT"])
check("geopackage/Contoh_Ekspor.gpkg", "Jalan", 1, ["LINESTRING"])
check("geopackage/Contoh_Ekspor.gpkg", "Bidang_Tanah", 2, ["None", "POLYGON"])
check("geopackage/Contoh_Ekspor.gpkg", "tracks", 1, ["LINESTRING"])

print(f"\n{checked} layer checks, {len(failures)} failure(s)")
if failures:
    for f in failures:
        print("  -", f)
    sys.exit(1)
