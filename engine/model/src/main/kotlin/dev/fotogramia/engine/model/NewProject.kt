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

    fun create(id: String, name: String, preset: CanvasPreset, frameRate: Int = 30): Project = Project(
        id = id,
        name = name.trim().ifEmpty { "Proyecto sin título" },
        canvas = Canvas(preset.width, preset.height, frameRate, 1),
        tracks = listOf(Track(MAIN_TRACK_ID, TrackKind.VIDEO)),
    )
}
