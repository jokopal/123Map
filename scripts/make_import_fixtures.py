"""Writes the import test fixtures. Run through make-import-fixtures.sh. All data is invented."""
import json
import os
import shutil
import sqlite3
import subprocess
import sys
import zipfile

OUT = sys.argv[1]
TMP = "/tmp/fx"
shutil.rmtree(TMP, ignore_errors=True)
os.makedirs(TMP)


def run(*args, stdin=None):
    p = subprocess.run(args, capture_output=True, text=True, input=stdin)
    if p.returncode != 0:
        raise SystemExit(f"{args}: {p.stderr}")
    return p.stdout


def ogr(dst, src, *args):
    if os.path.exists(dst):
        os.remove(dst)
    run("ogr2ogr", dst, src, *args)


# ---- CRS reference values: EPSG registry of proj.db, coordinates by cs2cs in the CRS's own datum ----
db = sqlite3.connect("/usr/local/share/proj/proj.db")
where = "auth_name='EPSG' AND deprecated=0"
codes = [r[0] for r in db.execute(
    f"SELECT code FROM projected_crs WHERE {where} AND (code=3857 OR name LIKE 'SRGI2013%' "
    "OR name LIKE 'DGN95%' OR name LIKE 'WGS 84 / UTM zone%') ORDER BY code")]
with open(f"{OUT}/crs_reference.csv", "w", newline="\n") as f:
    f.write("epsg,name,x,y,lon,lat\n")
    for code in codes:
        name, base, conv = db.execute(
            "SELECT name, geodetic_crs_code, conversion_code FROM projected_crs WHERE auth_name='EPSG' AND code=?", (code,)).fetchone()
        if code == 3857:
            pts = [(0, 0), (107.6098, -6.9147), (-179.9, 84.9), (139.5, -8.25)]
        else:
            lon0 = db.execute("SELECT param2_value FROM conversion_table WHERE auth_name='EPSG' AND code=?", (conv,)).fetchone()[0]
            south = name.endswith("S") or "TM-3" in name
            lats = (-0.0005, -6.9147, -11.25) if south else (0.0005, 5.55, 9.75)
            if code == 32648:
                lats += (83.9,)
            if code == 32748:
                lats += (-79.9,)
            pts = [(lon0 + d, la) for la in lats for d in (-3.2, -0.75, 0.0, 2.9)]
            if "TM-3" in name:
                pts.append((lon0 + 1.0, 4.2))
            pts = [p for p in pts if -180 < p[0] < 180]
            if 32600 < code < 32800 and code not in (32648, 32748):
                pts = pts[:2]
        # EPSG geographic CRS axis order is lat, lon.
        txt = run("cs2cs", "-f", "%.6f", f"EPSG:{base}", f"EPSG:{code}", stdin="".join(f"{la!r} {lo!r} 0\n" for lo, la in pts))
        for (lo, la), line in zip(pts, txt.splitlines()):
            x, y = line.split()[:2]
            f.write(f'{code},"{name}",{x},{y},{lo!r},{la!r}\n')
    for code, name in db.execute(f"SELECT code, name FROM geodetic_crs WHERE {where} AND code IN (4326, 4755, 9470) ORDER BY code"):
        f.write(f'{code},"{name}",107.6098,-6.9147,107.6098,-6.9147\n')

# ---- .prj / WKT texts as other software writes them ----
wkt = {}
for code in (4326, 4755, 9470, 32748, 9489, 23834, 23878, 3857, 23888, 4238, 2000, 2263):
    for style in ("wkt_esri", "wkt1", "wkt2"):
        wkt[f"{code}:{style}"] = run("gdalsrsinfo", "-o", style, f"EPSG:{code}").strip()
with open(f"{OUT}/wkt.json", "w", newline="\n") as f:
    json.dump(wkt, f, indent=1, ensure_ascii=True)
    f.write("\n")


# ---- sources (WGS84 lon/lat) ----
def feature(geom, **props):
    return {"type": "Feature", "properties": props, "geometry": geom}


def fc(name, *features):
    path = f"{TMP}/{name}.geojson"
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"type": "FeatureCollection", "name": name, "features": list(features)}, f)
    return path


points = fc(
    "patok",
    feature({"type": "Point", "coordinates": [107.6098, -6.9147]}, name="P1", kode="001", tinggi=701.5, jumlah=3, ket="Désa Cibiru, \"blok A\""),
    feature({"type": "Point", "coordinates": [107.6101, -6.915]}, name="P2", kode="002", tinggi=702.25, jumlah=-4, ket=None),
    feature({"type": "Point", "coordinates": [107.6105, -6.9153]}, name="P3", kode="003", tinggi=None, jumlah=None, ket="baris 1"),
)
lines = fc(
    "jalan",
    feature({"type": "LineString", "coordinates": [[107.6, -6.91, 700.5], [107.61, -6.92, 701.5], [107.62, -6.92, 702.5]]}, name="Ruas 1", lebar=4.5),
    feature({"type": "MultiLineString", "coordinates": [[[107.6, -6.93, 1], [107.61, -6.93, 1]], [[107.62, -6.93, 1], [107.63, -6.94, 1]]]},
            name="Ruas 2", lebar=3),
)
polygons = fc(
    "bidang",
    feature({"type": "Polygon", "coordinates": [
        [[107.60, -6.92], [107.62, -6.92], [107.62, -6.90], [107.60, -6.90], [107.60, -6.92]],
        [[107.605, -6.915], [107.605, -6.905], [107.615, -6.905], [107.615, -6.915], [107.605, -6.915]]]}, name="Bidang 1", luas=2.5),
    feature({"type": "MultiPolygon", "coordinates": [
        [[[107.63, -6.92], [107.64, -6.92], [107.64, -6.91], [107.63, -6.92]]],
        [[[107.65, -6.92], [107.67, -6.92], [107.67, -6.90], [107.65, -6.90], [107.65, -6.92]],
         [[107.655, -6.915], [107.655, -6.905], [107.665, -6.905], [107.655, -6.915]]]]}, name="Bidang 2", luas=7),
)

# ---- GeoJSON ----
ogr(f"{OUT}/patok_rfc7946.geojson", points, "-f", "GeoJSON", "-lco", "RFC7946=YES", "-lco", "COORDINATE_PRECISION=9")
ogr(f"{OUT}/bidang_32748.geojson", polygons, "-f", "GeoJSON", "-t_srs", "EPSG:32748", "-lco", "COORDINATE_PRECISION=4")
ogr(f"{OUT}/jalan_3d.geojson", lines, "-f", "GeoJSON", "-lco", "COORDINATE_PRECISION=9")

# ---- KML / GPX ----
ogr(f"{OUT}/patok.kml", points, "-f", "KML", "-dsco", "NameField=name")
ogr(f"{OUT}/jalan.kml", lines, "-f", "KML", "-dsco", "NameField=name", "-dsco", "AltitudeMode=absolute")
ogr(f"{OUT}/bidang.kml", polygons, "-f", "KML", "-dsco", "NameField=name")
ogr(f"{OUT}/jalan.gpx", lines, "-f", "GPX", "-dsco", "GPX_USE_EXTENSIONS=YES", "-nlt", "MULTILINESTRING", "-lco", "FORCE_GPX_TRACK=YES")
ogr(f"{OUT}/patok.gpx", points, "-f", "GPX", "-dsco", "GPX_USE_EXTENSIONS=YES", "-nln", "waypoints")


# ---- Shapefiles ----
def shp(name, src, *args):
    d = f"{TMP}/{name}"
    os.makedirs(d)
    run("ogr2ogr", "-f", "ESRI Shapefile", f"{d}/{name}.shp", src, *args)
    return d


def zip_dirs(path, *dirs, prefix="", skip=()):
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        for d in dirs:
            for n in sorted(os.listdir(d)):
                if not n.endswith(tuple(skip)) or not skip:
                    z.write(os.path.join(d, n), prefix + n)


p8 = shp("patok_utf8", points, "-lco", "ENCODING=UTF-8")
zip_dirs(f"{OUT}/shp_patok_utf8.zip", p8)
p12 = shp("patok_cp1252", points, "-lco", "ENCODING=CP1252")
zip_dirs(f"{OUT}/shp_patok_cp1252.zip", p12)
zip_dirs(f"{OUT}/shp_patok_nocpg.zip", p12, skip=(".cpg",))
jz = shp("jalan_tm3", lines, "-s_srs", "EPSG:4755", "-t_srs", "EPSG:23834", "-lco", "SHPT=ARCZ")
bu = shp("bidang_utm", polygons, "-t_srs", "EPSG:32748")
zip_dirs(f"{OUT}/shp_dua_layer.zip", jz, bu, prefix="data proyek/")
zip_dirs(f"{OUT}/shp_tanpa_prj.zip", bu, skip=(".prj",))
zip_dirs(f"{OUT}/shp_id74.zip", shp("patok_id74", points, "-a_srs", "EPSG:23888"))
zip_dirs(f"{OUT}/shp_patok_zm.zip", shp("patok_zm", points, "-lco", "SHPT=POINTZM", "-a_srs", "EPSG:9470"))
shutil.rmtree(f"{OUT}/shp_lepas", ignore_errors=True)
shutil.copytree(bu, f"{OUT}/shp_lepas")

# ---- GeoPackage ----
g = f"{OUT}/campur.gpkg"
ogr(g, points, "-f", "GPKG", "-nln", "patok")
run("ogr2ogr", "-update", g, polygons, "-nln", "bidang", "-t_srs", "EPSG:32748", "-nlt", "PROMOTE_TO_MULTI")
run("ogr2ogr", "-update", g, lines, "-nln", "jalan", "-s_srs", "EPSG:4755", "-t_srs", "EPSG:23834", "-nlt", "PROMOTE_TO_MULTI")
run("ogr2ogr", "-update", g, points, "-nln", "id74", "-a_srs", "EPSG:23888")
ogr(f"{OUT}/id74.gpkg", points, "-f", "GPKG", "-nln", "id74", "-a_srs", "EPSG:23888")

# ---- CSV ----
ogr(f"{OUT}/patok_xy.csv", points, "-f", "CSV", "-lco", "GEOMETRY=AS_XY")
ogr(f"{OUT}/patok_utm_semicolon.csv", points, "-f", "CSV", "-lco", "GEOMETRY=AS_XY", "-lco", "SEPARATOR=SEMICOLON", "-t_srs", "EPSG:32748")
ogr(f"{OUT}/bidang_wkt.csv", polygons, "-f", "CSV", "-lco", "GEOMETRY=AS_WKT")
ogr(f"{OUT}/patok_yx_tab.csv", points, "-f", "CSV", "-lco", "GEOMETRY=AS_YX", "-lco", "SEPARATOR=TAB", "-lco", "WRITE_BOM=YES")
# ---- FlatGeobuf and MapInfo MIF/MID (I-08) ----
ogr(f"{OUT}/patok.fgb", points, "-f", "FlatGeobuf")
ogr(f"{OUT}/bidang_32748.fgb", polygons, "-f", "FlatGeobuf", "-t_srs", "EPSG:32748", "-lco", "SPATIAL_INDEX=NO")
ogr(f"{OUT}/jalan_3d.fgb", lines, "-f", "FlatGeobuf", "-dim", "XYZ")
for mif_name, src, extra in (("mif_patok", points, ()), ("mif_bidang_32748", polygons, ("-t_srs", "EPSG:32748"))):
    d = f"{TMP}/{mif_name}"
    os.makedirs(d, exist_ok=True)
    run("ogr2ogr", "-f", "MapInfo File", f"{d}/{mif_name}.mif", src, "-dsco", "FORMAT=MIF", *extra)
    zip_dirs(f"{OUT}/{mif_name}.zip", d)

# ---- DXF: GDAL's own writer (R2000 template), an independent writer for the DXF reader ----
from osgeo import ogr, osr  # noqa: E402

wgs84 = osr.SpatialReference()
wgs84.ImportFromEPSG(4326)
utm = osr.SpatialReference()
utm.ImportFromEPSG(32748)
for s in (wgs84, utm):
    s.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
to_utm = osr.CoordinateTransformation(wgs84, utm)
dxf_path = f"{OUT}/gambar_32748.dxf"
if os.path.exists(dxf_path):
    os.remove(dxf_path)
dxf = ogr.GetDriverByName("DXF").CreateDataSource(dxf_path)
entities = dxf.CreateLayer("entities")


def put(layer, wkt, style=None):
    f = ogr.Feature(entities.GetLayerDefn())
    f.SetField("Layer", layer)
    g = ogr.CreateGeometryFromWkt(wkt)
    g.Transform(to_utm)
    f.SetGeometry(g)
    if style:
        f.SetStyleString(style)
    entities.CreateFeature(f)


for label, lon, lat in (("P1", 107.6098, -6.9147), ("P2", 107.6101, -6.915), ("Désa 3", 107.6105, -6.9153)):
    put("PATOK", f"POINT ({lon} {lat})")
    put("PATOK", f"POINT ({lon} {lat})", f'LABEL(f:"Arial",t:"{label}",s:2g)')
put("JALAN", "LINESTRING (107.6 -6.91,107.61 -6.92,107.62 -6.92)")
put("BIDANG", "POLYGON ((107.60 -6.92,107.62 -6.92,107.62 -6.90,107.60 -6.90,107.60 -6.92))")
dxf = entities = None

for n in sorted(os.listdir(OUT)):
    print(n, os.path.getsize(f"{OUT}/{n}"))
