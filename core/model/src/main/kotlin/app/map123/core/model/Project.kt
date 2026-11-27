package app.map123.core.model

data class ProjectAttribute(
    val meta: SyncMeta,
    val name: String,
    val value: String,
    val type: ProjectAttributeType,
    val choices: List<String>,
    val required: Boolean,
    val maxLength: Int,
)

data class Project(
    val meta: SyncMeta,
    val name: String,
    val description: String = "",
    val templateName: String = "",
    val templateAuthor: String = "",
    val displayCrs: String = "EPSG:4326",
    val info: Map<String, String> = emptyMap(),
)
