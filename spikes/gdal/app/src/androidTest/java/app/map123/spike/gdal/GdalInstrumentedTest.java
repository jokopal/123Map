package app.map123.spike.gdal;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Instrumented version of the spike checks (compiled, not run: no emulator on the build host). */
@RunWith(AndroidJUnit4.class)
public class GdalInstrumentedTest {
    @Test
    public void gdalProjChecks() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Context test = InstrumentationRegistry.getInstrumentation().getContext();
        File proj = new File(app.getFilesDir(), "proj");
        File data = new File(app.getCacheDir(), "testdata");
        copyAsset(app.getAssets(), "proj/proj.db", new File(proj, "proj.db"));
        String[] files = {"test.shp", "test.shx", "test.dbf", "test.prj", "test.tif"};
        for (String f : files) {
            copyAsset(test.getAssets(), "testdata/" + f, new File(data, f));
        }
        // Geoid grid sits next to proj.db, on PROJ's search path.
        copyAsset(test.getAssets(), "testdata/us_nga_egm96_15.tif", new File(proj, "us_nga_egm96_15.tif"));
        System.loadLibrary("gdalalljni");
        Log.i("GdalSpike", SpikeChecks.run(proj.getAbsolutePath(), data.getAbsolutePath()));
    }

    private static void copyAsset(AssetManager am, String name, File dst) throws Exception {
        dst.getParentFile().mkdirs();
        try (InputStream in = am.open(name); OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }
}
