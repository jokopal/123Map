package app.map123.core.io.imports

/** Geometry WKT and EWKT ("SRID=4326;POINT (…)"). x is in lon and y in lat. */
internal class WktReader(private val meter: Meter) {
    class BadWkt : Exception()
    class UnsupportedWkt(val type: String) : Exception()

    class Parsed(val srid: Int?, val geometries: List<ImportedGeometry>)

    fun read(text: String): Parsed {
        var t = text.trim()
        var srid: Int? = null
        if (t.startsWith("SRID=", ignoreCase = true)) {
            val end = t.indexOf(';')
            if (end < 0) throw BadWkt()
            srid = t.substring(5, end).trim().toIntOrNull()
            t = t.substring(end + 1)
        }
        val p = Parser(t)
        val out = ArrayList<ImportedGeometry>()
        p.geometry(0, out)
        return Parsed(srid, out)
    }

    private inner class Parser(private val t: String) {
        private var i = 0
        private var hasZ = false

        fun geometry(depth: Int, out: MutableList<ImportedGeometry>) {
            if (depth > 8) throw BadWkt()
            var tag = word().uppercase()
            var flag = ""
            for (suffix in listOf("ZM", "Z", "M")) if (tag.length > suffix.length && tag.endsWith(suffix) && tag.dropLast(suffix.length) in TYPES) {
                flag = suffix
                tag = tag.dropLast(suffix.length)
                break
            }
            if (tag.isEmpty()) throw BadWkt()
            var next = peekWord().uppercase()
            if (next == "Z" || next == "M" || next == "ZM") {
                flag = word().uppercase()
                next = peekWord().uppercase()
            }
            if (tag !in TYPES) {
                if (tag in OTHER_TYPES) throw UnsupportedWkt(tag) else throw BadWkt()
            }
            if (next == "EMPTY") {
                word()
                return
            }
            hasZ = flag != "M" // without a flag a third number is the height
            when (tag) {
                "POINT" -> out += ImportedGeometry.Points(points().take(1))
                "LINESTRING" -> out += ImportedGeometry.Lines(listOf(points()))
                "POLYGON" -> out += ImportedGeometry.Polygons(listOf(list { points() }))
                "MULTIPOINT" -> out += ImportedGeometry.Points(list { if (at('(')) points() else listOf(point()) }.flatten())
                "MULTILINESTRING" -> out += ImportedGeometry.Lines(list { points() })
                "MULTIPOLYGON" -> out += ImportedGeometry.Polygons(list { list { points() } })
                "GEOMETRYCOLLECTION" -> list { geometry(depth + 1, out) }
            }
        }

        private fun points(): List<ImportedPoint> = if (peekWord().equals("EMPTY", true)) { word(); emptyList() } else list { point() }

        private fun <T> list(item: () -> T): List<T> {
            expect('(')
            val out = ArrayList<T>()
            while (true) {
                out += item()
                if (at(',')) i++ else break
            }
            expect(')')
            return out
        }

        private fun point(): ImportedPoint {
            val numbers = DoubleArray(4)
            var n = 0
            while (true) {
                skip()
                val start = i
                while (i < t.length && (t[i].isDigit() || t[i] in "+-.eEnNaA")) i++
                if (i == start) break
                if (n == 4) throw BadWkt()
                numbers[n++] = t.substring(start, i).toDoubleOrNull() ?: throw BadWkt()
            }
            if (n < 2) throw BadWkt()
            meter.vertices(1)
            return ImportedPoint(numbers[1], numbers[0], if (n >= 3 && hasZ) numbers[2].takeIf { it.isFinite() } else null)
        }

        private fun skip() {
            while (i < t.length && t[i].isWhitespace()) i++
        }

        private fun at(c: Char): Boolean {
            skip()
            return i < t.length && t[i] == c
        }

        private fun expect(c: Char) {
            if (!at(c)) throw BadWkt()
            i++
        }

        private fun word(): String = peekWord().also { i += it.length }

        private fun peekWord(): String {
            skip()
            var end = i
            while (end < t.length && t[end].isLetter()) end++
            return t.substring(i, end)
        }
    }

    private companion object {
        val TYPES = setOf("POINT", "LINESTRING", "POLYGON", "MULTIPOINT", "MULTILINESTRING", "MULTIPOLYGON", "GEOMETRYCOLLECTION")
        val OTHER_TYPES = setOf(
            "CIRCULARSTRING", "COMPOUNDCURVE", "CURVEPOLYGON", "MULTICURVE", "MULTISURFACE", "CURVE", "SURFACE", "POLYHEDRALSURFACE", "TIN", "TRIANGLE",
        )
    }
}
