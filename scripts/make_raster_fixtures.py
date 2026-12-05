"""Writes the GeoTIFF fixtures of core:raster (GDAL 3.11.4). Run by make-raster-fixtures.sh.

Colour fixtures are 64 x 48 with r = 4x, g = 5y, b = x + y, so the tests compute the expected pixel themselves.
make_raster_samples.py reuses write() for the bigger samples of verify-raster.sh.
"""
import os
import sys

import numpy as np
from osgeo import gdal, osr

gdal.UseExceptions()
W, H = 64, 48
UTM = (700000.0, 10.0, 0.0, 9320000.0, 0.0, -10.0)
TYPES = {
    "uint8": gdal.GDT_Byte, "uint16": gdal.GDT_UInt16, "int16": gdal.GDT_Int16, "float32": gdal.GDT_Float32,
    "float64": gdal.GDT_Float64, "int32": gdal.GDT_Int32,
}


def srs(epsg):
    s = osr.SpatialReference()
    s.ImportFromEPSG(epsg)
    return s.ExportToWkt()


def rgb(w=W, h=H):
    x, y = np.meshgrid(np.arange(w), np.arange(h))
    return np.stack([(4 * x) & 255, (5 * y) & 255, (x + y) & 255]).astype(np.uint8)


def grey(w=W, h=H):
    x, y = np.meshgrid(np.arange(w), np.arange(h))
    return ((3 * x + y) & 255).astype(np.uint8)[None]


def rgba(w=W, h=H):
    a = np.full((1, h, w), 255, np.uint8)
    a[0, : h // 4] = 0
    a[0, h // 4 : h // 2] = 128
    return np.concatenate([rgb(w, h), a])


def write(out, name, data, opts=(), gt=UTM, epsg=32750, nodata=None, after=None, mask=None, config=None):
    path = os.path.join(out, name + ".tif")
    if os.path.exists(path):
        os.remove(path)
    for k, v in (config or {}).items():
        gdal.SetConfigOption(k, v)
    bands, h, w = data.shape
    ds = gdal.GetDriverByName("GTiff").Create(path, w, h, bands, TYPES[data.dtype.name], list(opts))
    if gt:
        ds.SetGeoTransform(gt)
    if epsg:
        ds.SetProjection(epsg if isinstance(epsg, str) else srs(epsg))
    if after:
        after(ds)
    for b in range(bands):
        if nodata is not None:
            ds.GetRasterBand(b + 1).SetNoDataValue(nodata)
        ds.GetRasterBand(b + 1).WriteArray(data[b])
    if mask is not None:
        ds.CreateMaskBand(gdal.GMF_PER_DATASET)
        ds.GetRasterBand(1).GetMaskBand().WriteArray(mask)
    ds.FlushCache()
    ds = None
    for k in config or {}:
        gdal.SetConfigOption(k, None)
    return path


TILED = ["TILED=YES", "BLOCKXSIZE=32", "BLOCKYSIZE=16"]


def pixels(out):
    write(out, "rgb_none", rgb())
    write(out, "rgb_none_onestrip", rgb(), ["BLOCKYSIZE=48"])
    write(out, "rgb_lzw", rgb(), ["COMPRESS=LZW"])
    write(out, "rgb_lzw_pred2_tiled", rgb(), ["COMPRESS=LZW", "PREDICTOR=2", *TILED])
    write(out, "rgb_deflate_pred2_tiled", rgb(), ["COMPRESS=DEFLATE", "PREDICTOR=2", *TILED])
    write(out, "rgb_deflate", rgb(), ["COMPRESS=DEFLATE"])
    write(out, "rgb_packbits", rgb(), ["COMPRESS=PACKBITS"])
    write(out, "rgb_planar2", rgb(), ["INTERLEAVE=BAND", "COMPRESS=LZW", "PREDICTOR=2", *TILED])
    write(out, "rgb_jpeg_ycbcr", rgb(), ["COMPRESS=JPEG", "PHOTOMETRIC=YCBCR", "JPEG_QUALITY=95", "TILED=YES", "BLOCKXSIZE=32", "BLOCKYSIZE=32"])
    write(out, "rgb_jpeg_rgb", rgb(), ["COMPRESS=JPEG", "PHOTOMETRIC=RGB", "JPEG_QUALITY=95"])
    write(out, "grey_jpeg", grey(), ["COMPRESS=JPEG", "JPEG_QUALITY=95"])
    write(out, "rgba_jpeg", rgba(), ["COMPRESS=JPEG", "PHOTOMETRIC=RGB", "ALPHA=YES"])
    write(out, "rgb_bigtiff", rgb(), ["BIGTIFF=YES", "COMPRESS=LZW", *TILED])
    write(out, "rgb_bigendian", rgb(), ["ENDIANNESS=BIG", "COMPRESS=LZW", *TILED])
    write(out, "rgb_zstd", rgb(), ["COMPRESS=ZSTD"])
    write(out, "cmyk", rgba(), ["PHOTOMETRIC=CMYK"])
    write(out, "rgb_nodata0", rgb(), nodata=0)
    write(out, "rgba", rgba(), ["PHOTOMETRIC=RGB", "ALPHA=YES", "COMPRESS=LZW"])
    premultiplied = rgba()
    premultiplied[:3] = (premultiplied[:3].astype(np.uint16) * premultiplied[3] // 255).astype(np.uint8)
    write(out, "rgba_premultiplied", premultiplied, ["PHOTOMETRIC=RGB", "ALPHA=PREMULTIPLIED", "COMPRESS=LZW"])
    write(out, "grey_alpha", np.concatenate([grey(), rgba()[3:4]]), ["ALPHA=YES", "COMPRESS=DEFLATE"])
    write(out, "grey", grey(), ["COMPRESS=LZW"])
    write(out, "grey_whiteiszero", grey(), ["PHOTOMETRIC=MINISWHITE", "COMPRESS=LZW"])
    write(out, "grey_1bit", grey() // 128, ["NBITS=1"])
    write(out, "grey_4bit", grey() // 16, ["NBITS=4"])

    def palette(ds):
        t = gdal.ColorTable()
        for i in range(256):
            t.SetColorEntry(i, (255 - i, i, (7 * i) & 255, 255))
        ds.GetRasterBand(1).SetColorTable(t)

    write(out, "palette", grey(), ["PHOTOMETRIC=PALETTE", "COMPRESS=LZW"], after=palette)
    x, y = np.meshgrid(np.arange(W), np.arange(H))
    dem = 1000 + 10 * x + y
    u16 = dem.astype(np.uint16)
    u16[0, :8] = 65535
    write(out, "u16_nodata", u16[None], ["COMPRESS=LZW", "PREDICTOR=2"], nodata=65535)
    write(out, "u16_bigendian_pred2", dem.astype(np.uint16)[None], ["ENDIANNESS=BIG", "COMPRESS=DEFLATE", "PREDICTOR=2"])
    write(out, "i16_negative", (dem - 2000).astype(np.int16)[None], ["COMPRESS=PACKBITS"])
    f32 = dem.astype(np.float32) / 4
    f32[0, :8] = -9999
    f32[1, :8] = np.nan
    write(out, "f32_nodata", f32[None], ["COMPRESS=DEFLATE"], nodata=-9999)
    write(out, "f32_pred3", (dem / 4).astype(np.float32)[None], ["COMPRESS=LZW", "PREDICTOR=3", *TILED])
    write(out, "f64", (dem / 4).astype(np.float64)[None], ["COMPRESS=DEFLATE"])
    write(out, "u16_rgb", rgb().astype(np.uint16) * 100, ["COMPRESS=DEFLATE", "PHOTOMETRIC=RGB"])
    write(out, "multiband_grey", np.concatenate([rgb(), grey(), grey()]), ["PHOTOMETRIC=MINISBLACK", "COMPRESS=DEFLATE"])
    mask = np.full((H, W), 255, np.uint8)
    mask[:, :16] = 0
    write(out, "rgb_mask", rgb(), ["COMPRESS=DEFLATE"], mask=mask, config={"GDAL_TIFF_INTERNAL_MASK": "YES"})

    # Overviews hold their own flat colours, so a test sees which level was read.
    path = write(out, "overviews", np.full((3, 256, 256), 200, np.uint8), ["COMPRESS=DEFLATE", "TILED=YES", "BLOCKXSIZE=64", "BLOCKYSIZE=64"])
    ds = gdal.Open(path, gdal.GA_Update)
    ds.BuildOverviews("NEAREST", [2, 4])
    for b in range(3):
        for i, v in enumerate((100, 50)):
            o = ds.GetRasterBand(b + 1).GetOverview(i)
            o.WriteArray(np.full((o.YSize, o.XSize), v, np.uint8))
    ds = None

    path = os.path.join(out, "sparse.tif")
    ds = gdal.GetDriverByName("GTiff").Create(path, 64, 64, 3, gdal.GDT_Byte, ["SPARSE_OK=TRUE", "TILED=YES", "BLOCKXSIZE=32", "BLOCKYSIZE=32"])
    ds.SetGeoTransform(UTM)
    ds.SetProjection(srs(32750))
    ds.WriteRaster(0, 0, 32, 32, bytes([90]) * (32 * 32 * 3))
    ds = None


def georeferencing(out):
    geo = (107.5, 0.001, 0.0, -6.8, 0.0, -0.001)
    write(out, "geo_4326", rgb(), gt=geo, epsg=4326)
    write(out, "geo_4326_point", rgb(), gt=geo, epsg=4326, after=lambda ds: ds.SetMetadataItem("AREA_OR_POINT", "Point"))
    write(out, "rotated", rgb(), gt=(700000.0, 8.0, 3.0, 9320000.0, 3.0, -8.0))
    write(out, "merc_3857", rgb(), gt=(11967000.0, 5.0, 0.0, -760000.0, 0.0, -5.0), epsg=3857)
    write(out, "no_georef", rgb(), gt=None, epsg=None)
    write(out, "no_crs", rgb(), epsg=None)
    write(out, "lambert", rgb(), epsg=2154)
    tm = (
        'PROJCS["custom",GEOGCS["WGS 84",DATUM["WGS_1984",SPHEROID["WGS 84",6378137,298.257223563]],PRIMEM["Greenwich",0],'
        'UNIT["degree",0.0174532925199433]],PROJECTION["Transverse_Mercator"],PARAMETER["latitude_of_origin",0],'
        'PARAMETER["central_meridian",117],PARAMETER["scale_factor",0.9996],PARAMETER["false_easting",500000],'
        'PARAMETER["false_northing",10000000],UNIT["metre",1]]'
    )
    write(out, "custom_utm", rgb(), epsg=tm)

    def gcps(ds):
        corners = ((0, 0), (W, 0), (W, H), (0, H))
        ds.SetGCPs([gdal.GCP(UTM[0] + UTM[1] * px, UTM[3] + UTM[5] * py, 0, px, py) for px, py in corners], srs(32750))

    write(out, "gcps", rgb(), gt=None, epsg=None, after=gcps)


def main(out):
    pixels(out)
    georeferencing(out)
    for f in sorted(os.listdir(out)):
        if f.endswith(".aux.xml"):
            os.remove(os.path.join(out, f))
        elif f.endswith(".tif"):
            print(f, os.path.getsize(os.path.join(out, f)))


if __name__ == "__main__":
    main(sys.argv[1])
