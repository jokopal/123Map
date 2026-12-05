package app.map123.core.io.imports

import app.map123.core.io.imports.swmaps.PROJECT_ATTRIBUTES
import app.map123.core.io.imports.swmaps.SwMapsReader
import app.map123.core.storage.Template
import app.map123.core.storage.TemplateAttribute
import app.map123.core.storage.TemplateError
import app.map123.core.storage.TemplateException
import app.map123.core.storage.TemplateField
import app.map123.core.storage.TemplateLayer
import app.map123.core.storage.TemplateStore
import app.map123.core.storage.TemplateSummary
import java.io.File

/** [warnings]: what a SW Maps template holds that ours does not. */
data class TemplateImport(val summary: TemplateSummary, val warnings: List<ImportWarning>)

/**
 * Adds a template file (P-05): one of ours, or a SW Maps template (`.swmt`), told by the content. [displayName] is the
 * name the user sees. Throws [TemplateException] or, for a SW Maps file that cannot be read, [ImportException].
 */
fun TemplateStore.importTemplate(file: File, displayName: String, defaultColor: Int): TemplateImport {
    if (!SwMapsReader.canRead(file)) return TemplateImport(import(file), emptyList())
    val result = SwMapsReader.read(file, displayName)
    // A project has data; importing it as one is what keeps that.
    if (result.layers.any { it.features.isNotEmpty() }) throw TemplateException(TemplateError.NOT_A_TEMPLATE, "SW Maps project")
    val name = result.templateName.trim().ifEmpty { displayName.substringBeforeLast('.').trim() }.ifEmpty { "SW Maps" }
    val layers = result.layers.map { l ->
        val color = (l.color ?: defaultColor) or 0xFF000000.toInt()
        TemplateLayer(
            l.name.ifBlank { "Layer" }, l.geometryType, color, (color and 0x00FFFFFF) or ProjectImporter.FILL_ALPHA,
            fields = l.fields.map { TemplateField(it.name, it.type, it.choices) },
        )
    }
    val attributes = result.projectAttributes.map { TemplateAttribute(it.name, it.type, it.choices, it.required, it.maxLength) }
    val summary = add(Template(name, result.templateAuthor.trim(), layers, attributes))
    return TemplateImport(summary, result.warnings.filterNot { it.detail.startsWith("$PROJECT_ATTRIBUTES:") })
}
