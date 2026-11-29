"""Compares every MBTiles with gdalwarp (exact transformer, bilinear) on the same grid. See verify-raster.sh.

shift: least-squares translation between the two images, over the whole raster and as the worst of 6 x 6 parts, in
output pixels. diff: absolute colour difference over pixels opaque in both. alpha: pixels that only one of them shows,
more than a pixel away from an edge of the reference.
"""
import glob
import os
import sqlite3
import sys

import numpy as np
from osgeo import gdal

gdal.UseExceptions()
ORIGIN = 20037508.342789244
# Parts hold fewer pixels, so the colour loss of WebP moves their estimate more than that of the whole image.
MAX_SHIFT, MAX_PART, MAX_MEAN, MAX_ALPHA = 0.1, 0.3, 2.0, 0.0005
# Reduced levels are averaged twice here and once by gdalwarp.
MAX_MEAN_REDUCED = 3.0


def read(ds):
    return ds.ReadAsArray(resample_alg=gdal.GRIORA_NearestNeighbour).astype(np.float64)


def ours(db, zoom):
    """RGBA of all tiles of a zoom and the geotransform of their grid, straight from the tile table: the MBTiles driver
    of GDAL rounds the bounds to whole pixels but reports them unrounded, up to half a pixel off."""
    rows = {(c, (1 << zoom) - 1 - r): blob for c, r, blob in db.execute("SELECT tile_column, tile_row, tile_data FROM tiles WHERE zoom_level=?", (zoom,))}
    x0, y0 = min(x for x, _ in rows), min(y for _, y in rows)
    nx, ny = max(x for x, _ in rows) - x0 + 1, max(y for _, y in rows) - y0 + 1
    out = np.zeros((4, ny * 256, nx * 256))
    for (x, y), blob in rows.items():
        gdal.FileFromMemBuffer("/vsimem/tile", blob)
        t = read(gdal.Open("/vsimem/tile"))
        if t.ndim == 2 or t.shape[0] not in (3, 4):
            raise SystemExit(f"tile with shape {t.shape}")
        part = out[:, (y - y0) * 256 : (y - y0 + 1) * 256, (x - x0) * 256 : (x - x0 + 1) * 256]
        part[: t.shape[0]] = t
        if t.shape[0] == 3:
            part[3] = 255
    gdal.Unlink("/vsimem/tile")
    side = 2 * ORIGIN / (1 << zoom)
    return (-ORIGIN + x0 * side, side / 256, 0, ORIGIN - y0 * side, 0, -side / 256), nx * 256, ny * 256, out


def reference(tif, gt, w, h, alg):
    src = gdal.Open(tif)
    if src.GetRasterBand(1).GetColorTable():
        src = gdal.Translate("", src, format="MEM", rgbExpand="rgb")
    return read(gdal.Warp("", src, format="MEM", dstSRS="EPSG:3857", outputBounds=(gt[0], gt[3] + h * gt[5], gt[0] + w * gt[1], gt[3]),
                          width=w, height=h, resampleAlg=alg, dstAlpha=src.RasterCount in (1, 3), errorThreshold=0, multithread=True))


def shift(a, b, ok):
    """Translation (dx, dy) that moves b onto a, from one linear solve."""
    gy, gx = np.gradient(b)
    m = ok.copy()
    m[:2], m[-2:], m[:, :2], m[:, -2:] = False, False, False, False
    A = np.stack([gx[m], gy[m], np.ones(m.sum())], 1)
    s, *_ = np.linalg.lstsq(A, (a - b)[m], rcond=None)
    return float(np.hypot(s[0], s[1]))


def erode(m):
    out = m.copy()
    for ax in (0, 1):
        for d in (-1, 1):
            out &= np.roll(m, d, ax)
    return out


def compare(a, ref):
    bands = ref.shape[0] - 1
    ra, aa = ref[-1] / max(ref[-1].max(), 1) * 255, a[3]
    colour = a[:3]
    rc = ref[:bands]
    if bands == 1:
        colour = colour[:1]
        if rc.max() > 255 or rc.min() < 0:  # stretched: undo the linear part where it is not clamped
            fit = (aa == 255) & (ra == 255) & (colour[0] > 8) & (colour[0] < 247)
            k = np.polyfit(rc[0][fit], colour[0][fit], 1)
            rc = np.clip(np.polyval(k, rc), 0, 255)
    both = erode(erode((ra == 255) & (aa == 255)))
    lum_a, lum_r = colour.mean(0), rc.mean(0)
    whole = shift(lum_a, lum_r, both)
    h, w = lum_a.shape
    worst = 0.0
    for j in range(6):
        for i in range(6):
            part = np.zeros_like(both)
            part[j * h // 6 : (j + 1) * h // 6, i * w // 6 : (i + 1) * w // 6] = True
            part &= both
            if part.sum() > 10000:
                worst = max(worst, shift(lum_a, lum_r, part))
    d = np.abs(colour - rc)[:, both]
    inner, outer = erode(ra > 127), erode(ra <= 127)
    alpha = ((inner & (aa <= 127)) | (outer & (aa > 127))).sum() / ra.size
    return whole, worst, d.mean(), np.percentile(d, 99), alpha, both.mean()


def main(folder):
    bad = 0
    print(f"{'sample':24}{'size':>12}{'shift':>8}{'worst':>8}{'diff':>7}{'p99':>6}{'alpha':>9}{'common':>8}  tiles")
    files = sorted(glob.glob(os.path.join(folder, "*.mbtiles")))
    for path in files:
        name = os.path.basename(path)[:-8]
        tif = os.path.join(folder, name.split("__")[0] + ".tif")
        db = sqlite3.connect(path)
        formats = {}
        for (blob,) in db.execute("SELECT tile_data FROM tiles"):
            k = "png" if blob[1:4] == b"PNG" else "webp" if blob[8:12] == b"WEBP" else "?"
            formats[k] = formats.get(k, 0) + 1
        zmin, zmax = db.execute("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles").fetchone()
        meta = dict(db.execute("SELECT name, value FROM metadata"))
        problems = []
        ds = gdal.Open(path)  # GDAL accepts the file, and finds it where its bounds say
        west, north = ds.GetGeoTransform()[0], ds.GetGeoTransform()[3]
        if ds.RasterCount != 4 or not (-ORIGIN < west < ORIGIN and -ORIGIN < north < ORIGIN):
            problems.append("GDAL driver")
        if (int(meta["minzoom"]), int(meta["maxzoom"])) != (zmin, zmax) or "?" in formats:
            problems.append("metadata")
        # The native level against bilinear, the next one against an average.
        for zoom, alg in [(zmax, "average" if "__reduced" in name else "bilinear")] + ([(zmax - 1, "average")] if zmax > zmin else []):
            gt, w, h, a = ours(db, zoom)
            r = compare(a, reference(tif, gt, w, h, alg))
            label = name + ("" if zoom == zmax else f" z{zoom}")
            limit = MAX_MEAN_REDUCED if zoom != zmax or "__reduced" in name else MAX_MEAN
            p = list(problems)
            if not (r[0] < MAX_SHIFT and r[1] < MAX_PART):
                p.append("position")
            if not r[2] < limit:
                p.append("colour")
            if not r[4] < MAX_ALPHA:
                p.append("alpha")
            if r[5] < 0.1:
                p.append("too little in common")
            print(f"{label:24}{w:>6}x{h:<5}{r[0]:>8.3f}{r[1]:>8.3f}{r[2]:>7.2f}{r[3]:>6.1f}{r[4]:>9.6f}{r[5]:>8.2f}  {formats if zoom == zmax else ''} {'FAIL ' + ', '.join(p) if p else 'ok'}")
            bad += bool(p)
    print(f"{len(files)} files, {bad} failures")
    sys.exit(1 if bad or not files else 0)


main(sys.argv[1])
