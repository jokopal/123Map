"""Writes the samples of verify-raster.sh: one 1500 x 1200 scene in every compression and layout, plus other CRSs.

Every sample holds smooth waves with fine detail, so a shift of a fraction of a pixel shows in the comparison.
"""
import os
import sys

import numpy as np
from osgeo import gdal

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from make_raster_fixtures import write  # noqa: E402

gdal.UseExceptions()
W, H = 1500, 1200
UTM = (700000.0, 2.5, 0.0, 9320000.0, 0.0, -2.5)
BIG = ["TILED=YES"]


def scene(w=W, h=H):
    x, y = np.meshgrid(np.arange(w, dtype=np.float64), np.arange(h, dtype=np.float64))
    bands = [128 + 70 * np.sin(x / (23 + 5 * b)) * np.cos(y / (31 + 3 * b)) + 40 * np.sin((x + (b + 1) * y) / 90) for b in range(3)]
    # Sharp blocks: edges tell position best.
    grid = (((x // 100) + (y // 100)) % 2 == 0) & (x % 100 > 60) & (y % 100 > 60)
    return np.clip(np.stack([np.where(grid, 30 + 80 * b, v) for b, v in enumerate(bands)]), 0, 255).astype(np.uint8)


def main(out):
    s = scene()
    dem = (s[0].astype(np.float32) * 3 + 100)
    alpha = np.full((1, H, W), 255, np.uint8)
    yy, xx = np.ogrid[:H, :W]
    alpha[0][(xx - 750) ** 2 + (yy - 600) ** 2 > 550 ** 2] = 0

    def make(name, data, opts=(), **kw):
        write(out, name, data, opts, **{"gt": UTM, **kw})

    make("none_strip", s)
    make("lzw_strip", s, ["COMPRESS=LZW"])
    make("lzw_pred2_tiled", s, ["COMPRESS=LZW", "PREDICTOR=2", *BIG])
    make("deflate_strip", s, ["COMPRESS=DEFLATE", "PREDICTOR=2"])
    make("deflate_tiled", s, ["COMPRESS=DEFLATE", *BIG])
    make("packbits", s, ["COMPRESS=PACKBITS"])
    make("planar2", s, ["COMPRESS=DEFLATE", "INTERLEAVE=BAND", *BIG])
    make("jpeg_ycbcr", s, ["COMPRESS=JPEG", "PHOTOMETRIC=YCBCR", "JPEG_QUALITY=90", *BIG])
    make("jpeg_rgb", s, ["COMPRESS=JPEG", "PHOTOMETRIC=RGB", "JPEG_QUALITY=90"])
    make("bigtiff_be", s, ["BIGTIFF=YES", "ENDIANNESS=BIG", "COMPRESS=LZW", *BIG])
    make("grey", s[:1], ["COMPRESS=LZW"])
    make("rgba", np.concatenate([s, alpha]), ["ALPHA=YES", "PHOTOMETRIC=RGB", "COMPRESS=DEFLATE", *BIG])
    make("mask", s, ["COMPRESS=DEFLATE", *BIG], mask=alpha[0], config={"GDAL_TIFF_INTERNAL_MASK": "YES"})
    hole = np.where(alpha == 0, 0, np.maximum(s, 1))
    make("nodata", hole, ["COMPRESS=DEFLATE"], nodata=0)
    make("u16", (dem * 50).astype(np.uint16)[None], ["COMPRESS=DEFLATE", "PREDICTOR=2", *BIG])
    make("f32", np.where(alpha[0] == 0, -9999, dem)[None].astype(np.float32), ["COMPRESS=DEFLATE", "PREDICTOR=3", *BIG], nodata=-9999)
    make("rotated", s, ["COMPRESS=DEFLATE", *BIG], gt=(700000.0, 2.1, 0.9, 9320000.0, 0.9, -2.1))
    make("geographic", s, ["COMPRESS=DEFLATE", *BIG], gt=(107.5, 0.00002, 0, -6.8, 0, -0.00002), epsg=4326)
    make("geographic_point", s, ["COMPRESS=DEFLATE", *BIG], gt=(107.5, 0.00002, 0, -6.8, 0, -0.00002), epsg=4326, after=lambda ds: ds.SetMetadataItem("AREA_OR_POINT", "Point"))
    make("mercator", s, ["COMPRESS=DEFLATE", *BIG], gt=(11967000.0, 2.6, 0, -760000.0, 0, -2.6), epsg=3857)
    # Far from the equator and from the central meridian, large pixels: the projection bends inside a tile.
    make("utm_far", s, ["COMPRESS=DEFLATE", *BIG], gt=(250000.0, 400.0, 0, 7100000.0, 0, -400.0), epsg=32633)
    idx = (s[0] // 16) * 16 + s[1] // 16

    def palette(ds):
        c = gdal.ColorTable()
        for i in range(256):
            c.SetColorEntry(i, (i & 0xF0, (i & 15) * 16, 255 - i, 255))
        ds.GetRasterBand(1).SetColorTable(c)

    make("palette", idx[None].astype(np.uint8), ["PHOTOMETRIC=PALETTE", "COMPRESS=LZW"], after=palette)
    src = os.path.join(out, "none_strip.tif")
    gdal.Translate(os.path.join(out, "cog.tif"), src, options="-of COG -co COMPRESS=DEFLATE -co BLOCKSIZE=256 -co OVERVIEWS=IGNORE_EXISTING")
    for name in os.listdir(out):
        if name.endswith(".aux.xml"):
            os.remove(os.path.join(out, name))
    print(len([f for f in os.listdir(out) if f.endswith(".tif")]), "samples")


if __name__ == "__main__":
    main(sys.argv[1])
