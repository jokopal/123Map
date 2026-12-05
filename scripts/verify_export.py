"""Checks the sample exports written by ExporterTest.writeSamplesForGdal with GDAL/OGR.

Run inside the GDAL image (see verify-export.sh): python3 verify_export.py <export-sample dir>
For every dataset: feature count, geometry types, a few fields/values, geometry validity, and an ogr2ogr
round trip to GeoPackage that must keep the same count and geometry types.
"""
import os
import subprocess
import sys
import zipfile

from osgeo import gdal, ogr, osr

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
check("geojson/Foto.geojson", "Foto", 1, ["POINT"], ("photo", "fix", "acc_h"), {"photo": "foto/titik1.jpg", "name": "titik1.jpg"})

# CSV: points via lat/lon columns, lines/polygons via the WKT column
XY = ("X_POSSIBLE_NAMES=lon", "Y_POSSIBLE_NAMES=lat")
check("csv/Patok_Batas.csv", "Patok_Batas", 3, ["POINT"], POINT_FIELDS, {"Kode Patok": "BPN-01", "fix": "RTK_FIX"}, oo=XY)
check("csv/Jalan.csv", "Jalan", 1, ["LINESTRING"])
check("csv/Bidang_Tanah.csv", "Bidang_Tanah", 2, ["None", "POLYGON"])
check("csv/Tracks.csv", "Tracks", 1, ["LINESTRING"])
check("csv/Foto.csv", "Foto", 1, ["POINT"], ("photo",), {"photo": "foto/titik1.jpg"}, oo=XY)

# GPX 1.1
check("gpx/Contoh_Ekspor.gpx", "waypoints", 4, ["POINT"], ("name", "ele", "time", "fix", "sat", "hdop", "pdop", "m123_fix", "m123_acc_h", "m123_Kode_Patok"),
      {"name": "P1", "fix": "dgps", "m123_fix": "RTK_FIX"})
check("gpx/Contoh_Ekspor.gpx", "tracks", 3, ["MULTILINESTRING"])
check("gpx/Contoh_Ekspor.gpx", "track_points", 12, ["POINT"], ("ele", "time", "m123_acc_h"))

# KML and KMZ (one layer per Folder)
for src in ("kml/Contoh_Ekspor.kml", "/vsizip/" + os.path.join(ROOT, "kmz/Contoh_Ekspor.kmz") + "/doc.kml"):
    check(src, "Patok Batas", 3, ["POINT"], ("Name", "Description"))
    check(src, "Jalan", 1, ["LINESTRING"])
    check(src, "Bidang Tanah", 1, ["POLYGON"])
    check(src, "Tracks", 1, ["LINESTRING"])
    check(src, "Foto", 1, ["POINT"])
with zipfile.ZipFile(os.path.join(ROOT, "kmz/Contoh_Ekspor.kmz")) as z:
    names = z.namelist()
    if names[0] != "doc.kml" or "files/foto/p1.jpg" not in names or "files/foto/titik1.jpg" not in names:
        failures.append(f"kmz entries wrong: {names}")
    else:
        print("OK   kmz: doc.kml first, photo embedded")

# Shapefile, one zip per layer
for name, count, types in (("Patok_Batas", 3, ["POINT"]), ("Jalan", 1, ["LINESTRING"]),
                           ("Bidang_Tanah", 2, ["None", "POLYGON"]), ("Tracks", 1, ["LINESTRING"]), ("Foto", 1, ["POINT"])):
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
check("geopackage/Contoh_Ekspor.gpkg", "m123_photos", 1, ["POINT"], ("path",), {"path": "foto/titik1.jpg"})

ds = gdal.OpenEx(os.path.join(ROOT, "geopackage/Contoh_Ekspor.gpkg"), gdal.OF_VECTOR)
jalan = ds.GetLayerByName("Jalan").GetNextFeature()
columns = [jalan.GetFieldDefnRef(i).GetName() for i in range(jalan.GetFieldCount())]
if "Salah" in columns or "Lebar" in columns or jalan.GetField("Lebar_Jalan") != 4.5:
    failures.append(f"renamed or deleted field in the GeoPackage: {columns}")
attr = ds.GetLayerByName("m123_project_attributes")
if attr is None or attr.GetFeatureCount() != 1 or attr.GetNextFeature().GetField("value") != "Tim A":
    failures.append("project attributes not readable in the GeoPackage")
else:
    print("OK   GeoPackage: columns follow the fields, project attributes readable")

# ---- target CRS: compare every vertex with what ogr2ogr and cs2cs make of the WGS84 export ----


def coords(layer):
    """uuid -> vertices; a polygon's as a sorted set, for ring start and direction are up to the writer."""
    out = {}
    layer.ResetReading()
    for f in layer:
        g = f.GetGeometryRef()
        if g is None:
            out[f.GetField("uuid")] = []
            continue
        polygon = g.GetGeometryName() == "POLYGON"
        ring = g.GetGeometryRef(0) if polygon else g
        points = [ring.GetPoint(i)[:2] for i in range(ring.GetPointCount())]
        out[f.GetField("uuid")] = sorted(set(points)) if polygon else points
    return out


def worst(a, b):
    if a.keys() != b.keys() or any(len(a[k]) != len(b[k]) for k in a):
        raise AssertionError("different features or vertices")
    return max(max(abs(p[0] - q[0]), abs(p[1] - q[1])) for k in a for p, q in zip(a[k], b[k]))


BASE = {32748: 4326, 32749: 4326, 3857: 4326, 23834: 4755, 23878: 4755, 4755: 4755, 9489: 9470, 9470: 9470}


def cs2cs(points, epsg):
    """Positions taken as the target's own datum, which 123Map does not tell from WGS84."""
    if BASE[epsg] == epsg:
        return points
    text = "".join(f"{y!r} {x!r} 0\n" for x, y in points)
    out = subprocess.run(["cs2cs", "-f", "%.6f", f"EPSG:{BASE[epsg]}", f"EPSG:{epsg}"], input=text, capture_output=True, text=True, check=True)
    return [tuple(float(v) for v in line.split()[:2]) for line in out.stdout.splitlines()]


def datum_shift(point, epsg):
    """Degrees that PROJ would move a WGS84 point by, if asked for a datum transformation. Reported, not checked: 123Map
    records that it makes none (PROJ's WGS84 to SRGI2013 goes through a null WGS84 to DGN95 step, accuracy 1.2 m)."""
    text = f"{point[1]!r} {point[0]!r} 0\n"
    out = subprocess.run(["cs2cs", "-f", "%.10f", "EPSG:4326", f"EPSG:{BASE[epsg]}"], input=text, capture_output=True, text=True, check=True)
    y, x = (float(v) for v in out.stdout.split()[:2])
    return max(abs(x - point[0]), abs(y - point[1]))


wgs = gdal.OpenEx(os.path.join(ROOT, "geopackage/Contoh_Ekspor.gpkg"), gdal.OF_VECTOR)
TABLES = ("Patok_Batas", "Jalan", "Bidang_Tanah", "tracks", "m123_photos")
for epsg in sorted(int(d) for d in os.listdir(os.path.join(ROOT, "crs"))):
    geographic = BASE[epsg] == epsg
    tolerance = 1e-9 if geographic else 1e-5
    reference = f"/tmp/rt/ref_{epsg}.gpkg"
    subprocess.run(["ogr2ogr", "-f", "GPKG", "-s_srs", f"EPSG:{BASE[epsg]}", "-t_srs", f"EPSG:{epsg}", reference, os.path.join(ROOT, "geopackage/Contoh_Ekspor.gpkg"), *TABLES],
                   check=True, capture_output=True, text=True)
    ref = gdal.OpenEx(reference, gdal.OF_VECTOR)
    shift = datum_shift((107.6099, -6.9148), epsg)
    if shift > 1e-9:
        print(f"NOTE EPSG:{epsg}: the datum is taken as WGS84; PROJ would shift by about {shift * 111000:.2f} m")
    own = gdal.OpenEx(f"{ROOT}/crs/{epsg}/geopackage/Contoh_Ekspor.gpkg", gdal.OF_VECTOR)
    for table in TABLES:
        name = {"tracks": "Tracks", "m123_photos": "Foto"}.get(table, table)
        shp = gdal.OpenEx(f"/vsizip/{ROOT}/crs/{epsg}/shapefile/{name}.zip", gdal.OF_VECTOR)
        expected = coords(ref.GetLayerByName(table))
        for kind, layer in (("gpkg", own.GetLayerByName(table)), ("shp", shp.GetLayer(0))):
            checked += 1
            label = f"EPSG:{epsg} {kind} {table}"
            try:
                srs = layer.GetSpatialRef()
                if srs is None or srs.GetAuthorityCode(None) != str(epsg):
                    raise AssertionError(f"CRS read as {None if srs is None else (srs.GetName(), srs.GetAuthorityCode(None))}")
                got = coords(layer)
                d = worst(got, expected)
                if table != "Bidang_Tanah":
                    plain = coords(wgs.GetLayerByName(table))
                    flat = cs2cs([p for k in sorted(plain) for p in plain[k]], epsg)
                    d = max(d, worst({0: [p for k in sorted(got) for p in got[k]]}, {0: flat}))
                if d > tolerance:
                    raise AssertionError(f"off by {d}")
                print(f"OK   {label}: largest difference from PROJ {d:.1e}")
            except Exception as e:
                failures.append(f"{label}: {e}")
                print(f"FAIL {label}: {e}")
    # CSV: the x/y columns of points, the second WKT column of lines
    checked += 1
    try:
        pts = gdal.OpenEx(f"{ROOT}/crs/{epsg}/csv/Patok_Batas.csv", gdal.OF_VECTOR,
                          open_options=[f"X_POSSIBLE_NAMES=x_{epsg}", f"Y_POSSIBLE_NAMES=y_{epsg}"])
        d = worst(coords(pts.GetLayer(0)), coords(ref.GetLayerByName("Patok_Batas")))
        csv = gdal.OpenEx(f"{ROOT}/crs/{epsg}/csv/Jalan.csv", gdal.OF_VECTOR)
        line = csv.GetLayer(0).GetNextFeature()
        if line.GetGeometryRef() is None or abs(line.GetGeometryRef().GetPoint(0)[0] - 107.6098) > 1e-9:
            raise AssertionError("the WKT column is no longer WGS84")
        g = ogr.CreateGeometryFromWkt(line.GetField(f"wkt_{epsg}"))
        d = max(d, worst({0: g.GetPoints()}, {0: next(iter(coords(ref.GetLayerByName("Jalan")).values()))}))
        if d > (1e-9 if geographic else 1e-4):
            raise AssertionError(f"off by {d}")
        print(f"OK   EPSG:{epsg} csv: largest difference {d:.1e}")
    except Exception as e:
        failures.append(f"EPSG:{epsg} csv: {e}")
        print(f"FAIL EPSG:{epsg} csv: {e}")

# ---- DXF (EPSG:32748): what GDAL reads must be where the checked 32748 GeoPackage puts it ----


def dxf_check():
    global checked
    checked += 1
    ds = gdal.OpenEx(os.path.join(ROOT, "dxf/Contoh_Ekspor.dxf"), gdal.OF_VECTOR)
    lyr = ds.GetLayer(0)
    by_layer = {}
    for f in lyr:
        g = f.GetGeometryRef()
        kind = "TEXT" if f.GetField("Text") else g.GetGeometryName()
        pts = [g.GetPoint(i) for i in range(g.GetPointCount())] if g.GetGeometryName() != "POLYGON" else \
            [g.GetGeometryRef(0).GetPoint(i) for i in range(g.GetGeometryRef(0).GetPointCount())]
        by_layer.setdefault(f.GetField("Layer"), []).append((kind, pts, f.GetField("Text"), f.GetStyleString()))
    want = {"PATOK_BATAS": "Patok_Batas", "JALAN": "Jalan", "BIDANG_TANAH": "Bidang_Tanah", "TRACKS": "tracks", "FOTO": "m123_photos"}
    if sorted(by_layer) != sorted(want):
        raise AssertionError(f"layers {sorted(by_layer)}")
    ref = gdal.OpenEx(f"{ROOT}/crs/32748/geopackage/Contoh_Ekspor.gpkg", gdal.OF_VECTOR)
    worst_d = 0.0
    for dxf_layer, table in want.items():
        expected = [v for v in coords(ref.GetLayerByName(table)).values() if v]
        shapes = [e for e in by_layer[dxf_layer] if e[0] != "TEXT"]
        texts = [e for e in by_layer[dxf_layer] if e[0] == "TEXT"]
        if len(shapes) != len(expected) or len(texts) != len(expected):
            raise AssertionError(f"{dxf_layer}: {len(shapes)} shapes, {len(texts)} texts, expected {len(expected)} of each")
        for (kind, pts, _, _), exp in zip(shapes, expected):
            got = [p[:2] for p in pts]
            if table == "Bidang_Tanah":
                got = sorted(set(got))
            if len(got) != len(exp):
                raise AssertionError(f"{dxf_layer}: {len(got)} vertices, expected {len(exp)}")
            worst_d = max([worst_d] + [max(abs(a[0] - b[0]), abs(a[1] - b[1])) for a, b in zip(got, exp)])
    if worst_d > 1e-4:
        raise AssertionError(f"off by {worst_d}")
    z = by_layer["PATOK_BATAS"][0][1][0][2]
    if abs(z - 687.245) > 1e-9:
        raise AssertionError(f"point height {z}")
    if [e[2] for e in by_layer["PATOK_BATAS"] if e[0] == "TEXT"] != ["P1", "P2", "P3"]:
        raise AssertionError("texts of PATOK_BATAS")
    closed = [e for e in by_layer["BIDANG_TANAH"] if e[0] != "TEXT"][0]
    if closed[0] not in ("POLYGON", "LINESTRING") or closed[1][0] != closed[1][-1] and closed[0] == "LINESTRING":
        raise AssertionError(f"polygon read as {closed[0]} {closed[1]}")
    print(f"OK   dxf: 5 layers, positions within {worst_d:.1e} m of the checked GeoPackage, polygon read as closed {closed[0]}")
    print(f"     styles: " + ", ".join(f"{k}={by_layer[k][0][3]}" for k in ("PATOK_BATAS", "JALAN", "BIDANG_TANAH")))
    ds = gdal.OpenEx(os.path.join(ROOT, "dxf-text/Contoh_Ekspor.dxf"), gdal.OF_VECTOR)
    # GDAL decodes the ISO-8859-1 letters and "^ ", but not AutoCAD's \U+XXXX.
    texts = [f.GetField("Text") for f in ds.GetLayer(0) if f.GetField("Layer") == "TEKS" and f.GetField("Text")]
    if texts != ["Tugu é \\U+2013 ^J \\P 100%"]:
        raise AssertionError(f"text decoded as {texts!r}")
    print(f"OK   dxf: escaped text decoded by GDAL as {texts[0]!r}")


try:
    dxf_check()
except Exception as e:
    failures.append(f"dxf: {e}")
    print(f"FAIL dxf: {e}")

# ---- SWMZ: stock SQLite opens the database of the archive, with SwMapsV2Writer's tables ----


def swmz_check():
    global checked
    checked += 1
    import sqlite3
    import tempfile
    import zipfile
    with zipfile.ZipFile(os.path.join(ROOT, "swmz/Contoh_Ekspor.swmz")) as z:
        names = z.namelist()
        if names != ["Projects/Contoh_Ekspor.swm2"]:
            raise AssertionError(f"entries {names}")
        data = z.read(names[0])
    with tempfile.NamedTemporaryFile(suffix=".swm2", delete=False) as t:
        t.write(data)
    c = sqlite3.connect(t.name)
    integrity = c.execute("PRAGMA integrity_check").fetchone()[0]
    version = c.execute("PRAGMA user_version").fetchone()[0]
    tables = sorted(r[0] for r in c.execute("SELECT name FROM sqlite_master WHERE type = 'table'"))
    want = ["attribute_fields", "attribute_values", "external_layers", "feature_layers", "features", "layer_style", "photos", "points",
            "project_attributes", "project_info", "tracks"]
    counts = {n: c.execute(f"SELECT count(*) FROM {n}").fetchone()[0] for n in ("feature_layers", "features", "points", "photos", "tracks")}
    c.close()
    os.remove(t.name)
    if integrity != "ok" or version != 115 or tables != want:
        raise AssertionError(f"integrity {integrity}, user_version {version}, tables {tables}")
    # 3 points, 1 line of 3, polygons of 4 and 1, a photo point, a track of 4
    if counts != {"feature_layers": 3, "features": 6, "points": 16, "photos": 1, "tracks": 1}:
        raise AssertionError(f"rows {counts}")
    print(f"OK   swmz: integrity ok, user_version 115, SwMapsV2Writer's 11 tables, rows {counts}")


try:
    swmz_check()
except Exception as e:
    failures.append(f"swmz: {e}")
    print(f"FAIL swmz: {e}")

print(f"\n{checked} layer checks, {len(failures)} failure(s)")
if failures:
    for f in failures:
        print("  -", f)
    sys.exit(1)
