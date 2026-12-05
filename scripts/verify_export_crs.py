"""Checks the WKT of core:geo (build/crs-wkt, written by CrsTest) with GDAL/PROJ: python3 verify_export_crs.py <dir>

<epsg>.wkt: the parameters (authority code removed) are those of the EPSG code, and gdalsrsinfo names that code.
<epsg>.prj: GDAL identifies the ESRI form, which has no code, as exactly that EPSG code; its parameters agree too.
"""
import os
import re
import subprocess
import sys

from osgeo import osr

osr.UseExceptions()
ROOT = sys.argv[1]
OPTIONS = ["IGNORE_DATA_AXIS_TO_SRS_AXIS_MAPPING=YES", "CRITERION=EQUIVALENT_EXCEPT_AXIS_ORDER_GEOGCRS"]
failures = []
names = sorted(os.listdir(ROOT))
for name in names:
    epsg = int(name.split(".")[0])
    ref = osr.SpatialReference()
    ref.ImportFromEPSG(epsg)
    text = open(os.path.join(ROOT, name)).read()
    bare = osr.SpatialReference()
    if name.endswith(".wkt"):
        bare.ImportFromWkt(re.sub(r',AUTHORITY\["EPSG","\d+"\]', "", text))
        out = subprocess.run(["gdalsrsinfo", "-e", "-o", "epsg", os.path.join(ROOT, name)], capture_output=True, text=True).stdout
        if f"EPSG:{epsg}" not in out.split():
            failures.append(f"{name}: gdalsrsinfo says {out.strip()!r}")
    else:
        bare.ImportFromESRI([text])
        matches = bare.FindMatches()
        best = [(m.GetAuthorityName(None), m.GetAuthorityCode(None), c) for m, c in matches][:3]
        if not best or best[0][:2] != ("EPSG", str(epsg)) or best[0][2] < 90:
            failures.append(f"{name}: identified as {best}")
    if not bare.IsSame(ref, OPTIONS):
        failures.append(f"{name}: not the same CRS as EPSG:{epsg}")
print(f"{len(names)} CRS definitions, {len(failures)} failure(s)")
for f in failures:
    print("  -", f)
sys.exit(1 if failures or len(names) < 300 else 0)
