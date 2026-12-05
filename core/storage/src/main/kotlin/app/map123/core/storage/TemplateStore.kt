package app.map123.core.storage

import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import app.map123.core.model.PointShape
import app.map123.core.model.ProjectAttribute
import app.map123.core.model.ProjectAttributeType
import app.map123.core.model.SyncMeta
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Base64
import java.util.UUID

class TemplateField(val name: String, val type: AttributeType, val choices: List<String> = emptyList())

/** [labelField] is an index in [fields]. Layers are drawn in list order. */
class TemplateLayer(
    val name: String,
    val geometryType: GeometryType,
    val color: Int,
    val fillColor: Int = color,
    val group: String = "",
    val lineWidth: Float = 3f,
    val pointShape: PointShape = PointShape.CIRCLE,
    val pngSymbol: ByteArray? = null,
    val labelField: Int? = null,
    val active: Boolean = true,
    val visible: Boolean = true,
    val fields: List<TemplateField> = emptyList(),
)

/** Definition without a value: every project fills in its own. */
class TemplateAttribute(
    val name: String,
    val type: ProjectAttributeType,
    val choices: List<String> = emptyList(),
    val required: Boolean = false,
    val maxLength: Int = 0,
)

/** The structure of a project without its data (P-05). */
class Template(val name: String, val author: String, val layers: List<TemplateLayer>, val projectAttributes: List<TemplateAttribute> = emptyList())

data class TemplateSummary(val id: String, val name: String, val author: String, val layerCount: Int, val attributeCount: Int, val file: File)

enum class TemplateError { NOT_FOUND, NOT_A_TEMPLATE, TOO_NEW, TOO_LARGE, CORRUPT }

class TemplateException(val error: TemplateError, detail: String = "", cause: Throwable? = null) : IOException("$error $detail", cause)

/** Templates are versioned JSON files, [root]/<id>.json (app-private storage). Imported files are not trusted. */
class TemplateStore(private val root: File) {

    /** By name. Unreadable files are skipped rather than failing the list. */
    fun list(): List<TemplateSummary> = root.listFiles().orEmpty()
        .filter { it.name.endsWith(EXTENSION) && ID.matches(it.name.removeSuffix(EXTENSION)) }
        .mapNotNull { f -> runCatching { summary(f.name.removeSuffix(EXTENSION), TemplateJson.read(f)) }.getOrNull() }
        .sortedWith(compareBy({ it.name.lowercase() }, { it.id }))

    /** Saves layers, fields, styles and project attributes of [db], none of its data. */
    fun save(db: ProjectDb, name: String, author: String): TemplateSummary = add(
        Template(
            name.trim(), author.trim(),
            db.layers().map { l ->
                val fields = db.fields(l.meta.uuid)
                TemplateLayer(
                    l.name, l.geometryType, l.color, l.fillColor, l.group, l.lineWidth, l.pointShape, l.pngSymbol,
                    fields.indexOfFirst { it.meta.uuid == l.labelFieldUuid }.takeIf { it >= 0 }, l.active, l.visible,
                    fields.map { TemplateField(it.name, it.type, it.choices) },
                )
            },
            db.projectAttributes().map { TemplateAttribute(it.name, it.type, it.choices, it.required, it.maxLength) },
        ),
    )

    fun add(template: Template): TemplateSummary {
        require(template.name.isNotBlank()) { "template name must not be blank" }
        val text = TemplateJson.write(template).toByteArray()
        if (text.size > TemplateJson.MAX_BYTES) throw TemplateException(TemplateError.TOO_LARGE)
        val id = UUID.randomUUID().toString()
        if (!root.isDirectory && !root.mkdirs()) throw IOException("cannot create $root")
        val tmp = File(root, "$id.tmp")
        try {
            tmp.writeBytes(text)
            // What cannot be read back is not kept.
            TemplateJson.read(tmp)
            if (!tmp.renameTo(file(id))) throw IOException("cannot write template")
        } finally {
            tmp.delete()
        }
        return summary(id, template)
    }

    fun read(id: String): Template = TemplateJson.read(existing(id))

    /** A new project with the structure of the template. Close it when done. */
    fun create(store: ProjectStore, id: String, projectName: String): ProjectDb {
        val template = read(id)
        val db = store.create(projectName)
        try {
            db.transaction {
                db.setTemplate(template.name, template.author)
                template.layers.forEachIndexed { z, t ->
                    val layer = db.addLayer(t.name, t.geometryType, t.color, t.fillColor, t.group)
                    val fields = t.fields.map { db.addField(layer.meta.uuid, it.name, it.type, it.choices) }
                    db.updateLayer(
                        layer.copy(
                            lineWidth = t.lineWidth, pointShape = t.pointShape, pngSymbol = t.pngSymbol, zIndex = z,
                            labelFieldUuid = t.labelField?.let { fields[it].meta.uuid }, active = t.active, visible = t.visible,
                        ),
                    )
                }
                db.saveProjectAttributes(
                    template.projectAttributes.map { ProjectAttribute(SyncMeta("", 0, 0, ""), it.name, "", it.type, it.choices, it.required, it.maxLength) },
                )
            }
            return db
        } catch (e: Throwable) {
            val uuid = db.file.parentFile!!.name
            db.close()
            store.delete(uuid)
            throw e
        }
    }

    /** Adds a template file written by [export]. SW Maps templates: `importTemplate` in core:io. */
    fun import(file: File): TemplateSummary = add(TemplateJson.read(file))

    fun export(id: String, dest: File) {
        existing(id).copyTo(dest, overwrite = true)
    }

    fun delete(id: String): Boolean = file(id).delete()

    private fun file(id: String): File {
        require(ID.matches(id)) { "bad template id" }
        return File(root, id + EXTENSION)
    }

    private fun existing(id: String) = file(id).also { if (!it.isFile) throw TemplateException(TemplateError.NOT_FOUND, id) }

    private fun summary(id: String, t: Template) = TemplateSummary(id, t.name, t.author, t.layers.size, t.projectAttributes.size, file(id))

    private companion object {
        const val EXTENSION = ".json"
        val ID = Regex("[0-9a-fA-F-]{36}")
    }
}

/** The file format. Reading checks everything, so that a project made from it cannot fail halfway. */
internal object TemplateJson {
    const val MAX_BYTES = 20_000_000
    private const val FORMAT = "123map-template"
    private const val VERSION = 1
    private const val MAX_LAYERS = 500
    private const val MAX_FIELDS = 500
    private const val MAX_CHOICES = 1000
    private const val MAX_TEXT = 1000

    /** A row of a SQLite cursor must fit in 2 MB. */
    private const val MAX_PNG = 1_000_000

    fun write(t: Template): String = JSONObject().apply {
        put("format", FORMAT); put("version", VERSION); put("name", t.name); put("author", t.author)
        put("projectAttributes", JSONArray(t.projectAttributes.map { a ->
            JSONObject().put("name", a.name).put("type", a.type.name).put("choices", JSONArray(a.choices)).put("required", a.required).put("maxLength", a.maxLength)
        }))
        put("layers", JSONArray(t.layers.map { l ->
            JSONObject().apply {
                put("name", l.name); put("geometryType", l.geometryType.name); put("color", l.color); put("fillColor", l.fillColor); put("group", l.group)
                put("lineWidth", l.lineWidth.toDouble()); put("pointShape", l.pointShape.name); put("active", l.active); put("visible", l.visible)
                l.pngSymbol?.let { put("pngSymbol", Base64.getEncoder().encodeToString(it)) }
                l.labelField?.let { put("labelField", it) }
                put("fields", JSONArray(l.fields.map { f -> JSONObject().put("name", f.name).put("type", f.type.name).put("choices", JSONArray(f.choices)) }))
            }
        }))
    }.toString(1)

    fun read(file: File): Template {
        if (!file.isFile) throw FileNotFoundException("no such file: ${file.name}")
        if (file.length() > MAX_BYTES) throw TemplateException(TemplateError.TOO_LARGE)
        try {
            val text = file.readBytes().decodeToString().trimStart('\uFEFF').trimStart()
            if (!text.startsWith("{")) throw TemplateException(TemplateError.NOT_A_TEMPLATE)
            return read(JSONObject(text))
        } catch (e: JSONException) {
            throw TemplateException(TemplateError.CORRUPT, e.message.orEmpty().take(200), e)
        } catch (e: IllegalArgumentException) { // enum names, base64, require
            throw TemplateException(TemplateError.CORRUPT, e.message.orEmpty().take(200), e)
        } catch (e: StackOverflowError) {
            throw TemplateException(TemplateError.CORRUPT, "nesting", e)
        } catch (e: OutOfMemoryError) {
            throw TemplateException(TemplateError.TOO_LARGE, "memory", e)
        }
    }

    private fun read(o: JSONObject): Template {
        if (o.opt("format") != FORMAT) throw TemplateException(TemplateError.NOT_A_TEMPLATE)
        val version = o.getInt("version")
        if (version > VERSION) throw TemplateException(TemplateError.TOO_NEW, "$version")
        require(version >= 1) { "version $version" }
        val name = text(o, "name")
        require(name.isNotBlank()) { "no name" }
        return Template(
            name, text(o, "author"),
            objects(o, "layers", MAX_LAYERS).map(::layer),
            objects(o, "projectAttributes", MAX_FIELDS).map { a ->
                val length = a.optInt("maxLength", 0)
                require(length >= 0) { "maxLength" }
                TemplateAttribute(text(a, "name"), ProjectAttributeType.valueOf(a.getString("type")), choices(a), a.optBoolean("required"), length)
            },
        )
    }

    private fun layer(o: JSONObject): TemplateLayer {
        val fields = objects(o, "fields", MAX_FIELDS).map { TemplateField(text(it, "name"), AttributeType.valueOf(it.getString("type")), choices(it)) }
        val label = if (o.isNull("labelField")) null else o.getInt("labelField").also { require(it in fields.indices) { "labelField" } }
        val png = if (o.isNull("pngSymbol")) null else Base64.getDecoder().decode(o.getString("pngSymbol")).also { require(it.size <= MAX_PNG) { "pngSymbol" } }
        val width = o.optDouble("lineWidth", 3.0)
        require(width in 0.0..100.0) { "lineWidth" } // NaN as well
        val color = o.getInt("color")
        return TemplateLayer(
            text(o, "name"), GeometryType.valueOf(o.getString("geometryType")), color, o.optInt("fillColor", color), text(o, "group"), width.toFloat(),
            PointShape.valueOf(o.optString("pointShape", PointShape.CIRCLE.name)), png, label, o.optBoolean("active", true), o.optBoolean("visible", true), fields,
        )
    }

    private fun objects(o: JSONObject, key: String, max: Int): List<JSONObject> {
        val a = if (o.isNull(key)) return emptyList() else o.getJSONArray(key)
        require(a.length() <= max) { "too many $key" }
        return List(a.length()) { a.getJSONObject(it) }
    }

    private fun choices(o: JSONObject): List<String> {
        val a = if (o.isNull("choices")) return emptyList() else o.getJSONArray("choices")
        require(a.length() <= MAX_CHOICES) { "too many choices" }
        return List(a.length()) { a.getString(it).also { s -> require(s.length <= MAX_TEXT) { "choice too long" } } }
    }

    private fun text(o: JSONObject, key: String): String =
        (if (o.isNull(key)) "" else o.getString(key)).also { require(it.length <= MAX_TEXT) { "$key too long" } }
}
