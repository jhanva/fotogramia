package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.FrameRates
import dev.fotogramia.engine.model.Project

/** Entrada del historial: el estado tras aplicar un comando y su nombre visible. */
data class HistoryEntry(val label: String, val project: Project)

/**
 * Historial inmutable de deshacer y rehacer basado en instantáneas (ADR-0012). Los proyectos son
 * estructuras inmutables que comparten las partes no modificadas, así que cada entrada cuesta
 * poco memoria. Se limita a [capacity] pasos.
 */
data class EditHistory(
    val current: Project,
    private val undoStack: List<HistoryEntry> = emptyList(),
    private val redoStack: List<HistoryEntry> = emptyList(),
    val capacity: Int = DEFAULT_CAPACITY,
) {
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoLabel: String? get() = undoStack.lastOrNull()?.label
    val redoLabel: String? get() = redoStack.lastOrNull()?.label

    /**
     * Aplica el comando, recoloca los clips anclados (ADR-0024) y lleva la frecuencia del lienzo a la
     * del primer video si está en modo automático; si falla, el historial no cambia
     * y se propaga [EditException].
     */
    fun execute(command: EditCommand): EditHistory {
        val next = FrameRates.follow(Anchors.follow(command.apply(current)))
        if (next == current) return this
        val undo = (undoStack + HistoryEntry(command.label, current)).takeLast(capacity)
        return copy(current = next, undoStack = undo, redoStack = emptyList())
    }

    fun undo(): EditHistory {
        val entry = undoStack.lastOrNull() ?: return this
        return copy(
            current = entry.project,
            undoStack = undoStack.dropLast(1),
            redoStack = redoStack + HistoryEntry(entry.label, current),
        )
    }

    fun redo(): EditHistory {
        val entry = redoStack.lastOrNull() ?: return this
        return copy(
            current = entry.project,
            undoStack = undoStack + HistoryEntry(entry.label, current),
            redoStack = redoStack.dropLast(1),
        )
    }

    companion object {
        const val DEFAULT_CAPACITY = 200
    }
}
