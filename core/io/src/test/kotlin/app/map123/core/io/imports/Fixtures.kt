package app.map123.core.io.imports

import java.io.File

/** Files under src/test/resources/imports/, written by scripts/make-import-fixtures.sh. */
internal object Fixtures {
    fun bytes(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/imports/$name")) { "fixture $name missing" }.use { it.readBytes() }

    fun text(name: String): String = bytes(name).toString(Charsets.UTF_8)

    /** Copies the fixture to [dir] under [asName] (default: its own file name). */
    fun copy(name: String, dir: File, asName: String = name.substringAfterLast('/')): File =
        File(dir.apply { mkdirs() }, asName).apply { writeBytes(bytes(name)) }
}
