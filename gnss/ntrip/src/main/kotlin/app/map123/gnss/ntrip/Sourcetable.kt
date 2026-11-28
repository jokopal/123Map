package app.map123.gnss.ntrip

/** One STR record of an NTRIP sourcetable. */
data class SourcetableEntry(
    val mountpoint: String,
    val identifier: String,
    val format: String,
    val formatDetails: String,
    val navSystem: String,
    val network: String,
    val country: String,
    val lat: Double?,
    val lon: Double?,
    /** True when the caster expects the rover's GGA (network/VRS mountpoints). */
    val needsGga: Boolean,
)

object Sourcetable {
    fun parse(text: String): List<SourcetableEntry> = text.lineSequence()
        .map { it.trim() }
        .filter { it.startsWith("STR;") }
        .mapNotNull { line ->
            val f = line.split(';')
            val mount = f.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            SourcetableEntry(
                mountpoint = mount,
                identifier = f.getOrElse(2) { "" },
                format = f.getOrElse(3) { "" },
                formatDetails = f.getOrElse(4) { "" },
                navSystem = f.getOrElse(6) { "" },
                network = f.getOrElse(7) { "" },
                country = f.getOrElse(8) { "" },
                lat = f.getOrNull(9)?.toDoubleOrNull(),
                lon = f.getOrNull(10)?.toDoubleOrNull(),
                needsGga = f.getOrNull(11) == "1",
            )
        }
        .toList()
}
