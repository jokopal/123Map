package app.map123.spike.geopdf

import org.junit.Test
import java.io.File

/** Prints what the parser sees in each PDF (diagnostics, never fails). */
class DumpTest {
    @Test
    fun dump() {
        val data = File(System.getProperty("geopdf.data") ?: "../data")
        val f = File(data, "real").listFiles { x -> x.name.endsWith(".pdf") }?.firstOrNull() ?: return
        PdfFile.open(f).use { pdf ->
            val p = GeoPdfReader.read(pdf)
            println("${f.name}: pages=${pdf.pageCount()} reconstructed=${pdf.reconstructed} media=${p.mediaBox.toList()} crop=${p.cropBox?.toList()} rotate=${p.rotate} userUnit=${p.userUnit}")
            p.georefs.forEach { g ->
                when (g) {
                    is GeoRef.Iso32000 -> println("  ISO bbox=${g.bbox.toList()} gcps=${g.gcps} epsg=${g.crs.epsg} name=${g.crs.description}\n    wkt=${g.crs.wkt}")
                    is GeoRef.OgcBp -> println("  OGC ctm=${g.ctm} proj=${g.projection}")
                }
            }
        }
    }
}
