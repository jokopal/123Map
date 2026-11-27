import app.map123.spike.gdal.SpikeChecks;

/** linux-x86_64 JVM runner for the same SpikeChecks used by the Android instrumented test. */
public final class HostCheck {
    public static void main(String[] args) {
        System.loadLibrary("gdalalljni");
        System.out.print(SpikeChecks.run(args[0], args[1]));
    }
}
