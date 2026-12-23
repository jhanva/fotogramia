package dev.fotogramia.engine.model

/** Formatos de lienzo ofrecidos al crear un proyecto (sección de proyectos de la especificación). */
enum class CanvasPreset(val label: String, val width: Int, val height: Int, val featured: Boolean = true) {
    VERTICAL("9:16", 1080, 1920),
    HORIZONTAL("16:9", 1920, 1080),
    SQUARE("1:1", 1080, 1080),
    PORTRAIT("4:5", 1080, 1350),
    CLASSIC("3:4", 1080, 1440, featured = false),
    CINEMA("21:9", 2520, 1080, featured = false),
}

object NewProject {
    /** Identificador de la pista principal magnética que tiene todo proyecto nuevo. */
    const val MAIN_TRACK_ID = "main"

    fun create(id: String, name: String, preset: CanvasPreset, frameRate: Int = 30, frameRateAuto: Boolean = false): Project = Project(
        id = id,
        name = name.trim().ifEmpty { "Proyecto sin título" },
        canvas = Canvas(preset.width, preset.height, frameRate, 1, frameRateAuto),
        tracks = listOf(Track(MAIN_TRACK_ID, TrackKind.VIDEO)),
    )
}

/** Límites de un lienzo de tamaño libre (Fase 5): lados pares entre [MIN_SIDE] y [MAX_SIDE]. */
object CanvasLimits {
    const val MIN_SIDE = 240
    const val MAX_SIDE = 4096

    /**
     * Tamaño válido a partir de lo que escribió el usuario: números enteros dentro de los límites,
     * redondeados hacia abajo a par como piden los codificadores. `null` si no es válido.
     */
    fun parse(width: String, height: String): Pair<Int, Int>? {
        val w = width.trim().toIntOrNull() ?: return null
        val h = height.trim().toIntOrNull() ?: return null
        if (w !in MIN_SIDE..MAX_SIDE || h !in MIN_SIDE..MAX_SIDE) return null
        return (w - w % 2) to (h - h % 2)
    }
}
