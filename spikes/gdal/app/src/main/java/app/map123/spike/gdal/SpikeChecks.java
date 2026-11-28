package app.map123.spike.gdal;

import org.gdal.gdal.Dataset;
import org.gdal.gdal.gdal;
import org.gdal.ogr.DataSource;
import org.gdal.ogr.ogr;
import org.gdal.osr.CoordinateTransformation;
import org.gdal.osr.SpatialReference;
import org.gdal.osr.osr;

/**
 * The three functional checks of spike R-1. Shared by the Android instrumented test and
 * the linux-x86_64 JVM check (host/HostCheck.java) so both run identical code.
 */
public final class SpikeChecks {
    /** {@code echo "106.8 -6.2" | gdaltransform -s_srs EPSG:4326 -t_srs EPSG:32750 -output_xy}
     *  in ghcr.io/osgeo/gdal:ubuntu-small-3.11.4 (see scripts/make-testdata.sh). */
    public static final double REF_E = -634315.920236183;
    public static final double REF_N = 9303694.46473685;
    public static final double TOL_M = 0.001;
    /** Orthometric height of h_ell = 0 m at (lat -6.2, lon 106.8), from {@code cs2cs} in the same GDAL image
     *  with the same PROJ-data grids (gate K-03, docs/spikes/2026-gdal-android.md). */
    public static final double REF_H_EGM96 = -18.0758;
    public static final double REF_H_EGM2008 = -17.8259;
    public static final String[] REQUIRED_DRIVERS = {
        "GTiff", "GPKG", "ESRI Shapefile", "KML", "GeoJSON", "GPX", "CSV", "MBTiles", "SQLite", "MVT", "PNG", "JPEG"
    };

    private SpikeChecks() {}

    /** Run all checks; returns a human-readable report, throws AssertionError on failure. */
    public static String run(String projDataDir, String dataDir) {
        StringBuilder r = new StringBuilder();
        osr.SetPROJSearchPath(projDataDir);
        gdal.AllRegister();
        ogr.RegisterAll();
        r.append("GDAL ").append(gdal.VersionInfo("RELEASE_NAME"))
         .append(", PROJ ").append(osr.GetPROJVersionMajor()).append('.')
         .append(osr.GetPROJVersionMinor()).append('.').append(osr.GetPROJVersionMicro()).append('\n');
        r.append("GDAL raster drivers: ").append(gdal.GetDriverCount())
         .append(", OGR drivers: ").append(ogr.GetDriverCount()).append('\n');
        for (String d : REQUIRED_DRIVERS) {
            boolean ok = gdal.GetDriverByName(d) != null || ogr.GetDriverByName(d) != null;
            check(ok, "driver missing: " + d);
        }
        r.append("required drivers present: ").append(String.join(", ", REQUIRED_DRIVERS)).append('\n');

        DataSource ds = ogr.Open(dataDir + "/test.shp", 0);
        check(ds != null, "cannot open test.shp: " + gdal.GetLastErrorMsg());
        long n = ds.GetLayer(0).GetFeatureCount();
        ds.delete();
        check(n == 3, "test.shp feature count " + n + " != 3");
        r.append("test.shp feature count = ").append(n).append('\n');

        Dataset tif = gdal.Open(dataDir + "/test.tif");
        check(tif != null, "cannot open test.tif: " + gdal.GetLastErrorMsg());
        int w = tif.getRasterXSize();
        int h = tif.getRasterYSize();
        tif.delete();
        check(w == 64 && h == 48, "test.tif size " + w + "x" + h + " != 64x48");
        r.append("test.tif size = ").append(w).append('x').append(h).append('\n');

        SpatialReference src = new SpatialReference();
        src.ImportFromEPSG(4326);
        src.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER);
        SpatialReference dst = new SpatialReference();
        dst.ImportFromEPSG(32750);
        dst.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER);
        CoordinateTransformation ct = osr.CreateCoordinateTransformation(src, dst);
        check(ct != null, "cannot create transformation: " + gdal.GetLastErrorMsg());
        double[] p = ct.TransformPoint(106.8, -6.2);
        double de = Math.abs(p[0] - REF_E);
        double dn = Math.abs(p[1] - REF_N);
        r.append(String.format(java.util.Locale.ROOT,
            "EPSG:4326->32750 (lat -6.2, lon 106.8) = E %.6f N %.6f; |dE| %.2e m |dN| %.2e m%n",
            p[0], p[1], de, dn));
        check(de <= TOL_M && dn <= TOL_M, "transform differs from gdaltransform by more than 1 mm");
        r.append(geoid(projDataDir, "us_nga_egm96_15.tif", "EPSG:4326+5773", "EGM96", REF_H_EGM96));
        r.append(geoid(projDataDir, "us_nga_egm08_25.tif", "EPSG:4326+3855", "EGM2008", REF_H_EGM2008));
        r.append("ALL CHECKS PASSED\n");
        return r.toString();
    }

    /**
     * K-03: PROJ (built with libtiff) applies a GeoTIFF geoid grid from the search path. Skipped, and reported
     * as such, when the grid file is not there (EGM2008 is 80 MB and downloaded on demand in the app).
     */
    public static String geoid(String projDataDir, String grid, String target, String name, double expected) {
        if (!new java.io.File(projDataDir, grid).isFile()) return "geoid " + name + ": SKIPPED (" + grid + " not present)\n";
        SpatialReference src = new SpatialReference();
        src.ImportFromEPSG(4979);
        src.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER);
        SpatialReference dst = new SpatialReference();
        check(dst.SetFromUserInput(target) == 0, "cannot parse " + target);
        dst.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER);
        CoordinateTransformation ct = osr.CreateCoordinateTransformation(src, dst);
        check(ct != null, "cannot create geoid transformation: " + gdal.GetLastErrorMsg());
        double[] p = ct.TransformPoint(106.8, -6.2, 0.0);
        double d = Math.abs(p[2] - expected);
        check(d <= TOL_M, String.format(java.util.Locale.ROOT, "geoid %s: H = %.4f m, expected %.4f m (grid not applied?)", name, p[2], expected));
        return String.format(java.util.Locale.ROOT, "geoid %s OK: H = %.4f m (expected %.4f, |d| %.1e m)%n", name, p[2], expected, d);
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
