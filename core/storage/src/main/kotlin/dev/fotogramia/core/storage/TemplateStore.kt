package dev.fotogramia.core.storage

import dev.fotogramia.engine.model.Project
import java.io.File

/** Resumen de una plantilla de proyecto para la lista. */
data class TemplateSummary(
    val id: String,
    val name: String,
    val canvasWidth: Int,
    val canvasHeight: Int,
    val textClipCount: Int,
)

/**
 * Plantillas de proyecto guardadas en [root] con el mismo formato y las mismas garantías que los
 * proyectos (ADR-0004, ADR-0019). Una plantilla es un [Project] sin medios.
 */
class TemplateStore(root: File) {

    private val store = ProjectStore(root)

    fun save(template: Project) {
        require(template.media.isEmpty()) { "Una plantilla no puede guardar medios" }
        store.save(template)
    }

    fun load(id: String): Project = store.load(id).project

    fun list(): List<TemplateSummary> = store.list().filterNot { it.damaged }.map { summary ->
        TemplateSummary(summary.id, summary.name, summary.canvasWidth, summary.canvasHeight, summary.clipCount)
    }

    fun delete(id: String) = store.delete(id)
}
