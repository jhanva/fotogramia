package dev.fotogramia.engine.model

/**
 * Plantilla de estilo de texto (ADR-0019): estilo, animaciones y posición. Al aplicarla se
 * conserva el contenido del clip.
 */
data class TextTemplate(
    val id: String,
    val name: String,
    val spec: TextSpec,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
) {
    /** El estilo de la plantilla con el contenido [content]. */
    fun applyTo(content: String): TextSpec = spec.copy(content = content)

    /** Transformación con la posición de la plantilla sobre [base]. */
    fun place(base: ClipTransform): ClipTransform =
        base.copy(offsetX = AnimatedValue.of(offsetX), offsetY = AnimatedValue.of(offsetY))
}

object TextTemplates {
    private const val YELLOW = 0xFFFFD54F.toInt()
    private const val BOX = 0xCC000000.toInt()
    private const val CYAN = 0xFF4DD0E1.toInt()

    val all: List<TextTemplate> = listOf(
        TextTemplate(
            "titulo", "Título",
            TextSpec(
                "", bold = true, sizeFraction = 0.11f, strokeWidth = 0.06f, shadow = true,
                animationIn = TextAnimation(TextAnimationType.POP, 500_000),
                animationOut = TextAnimation(TextAnimationType.FADE, 400_000),
            ),
        ),
        TextTemplate(
            "subtitulo", "Subtítulo",
            TextSpec(
                "", sizeFraction = 0.05f, backgroundColor = BOX,
                animationIn = TextAnimation(TextAnimationType.FADE, 250_000),
                animationOut = TextAnimation(TextAnimationType.FADE, 250_000),
            ),
            offsetY = -0.38f,
        ),
        TextTemplate(
            "rotulo", "Rótulo inferior",
            TextSpec(
                "", font = TextFont.CONDENSED, bold = true, sizeFraction = 0.06f, align = TextAlignment.START,
                backgroundColor = BOX, color = YELLOW,
                animationIn = TextAnimation(TextAnimationType.SLIDE, 500_000),
                animationOut = TextAnimation(TextAnimationType.WIPE, 400_000),
            ),
            offsetX = -0.22f, offsetY = -0.3f,
        ),
        TextTemplate(
            "cita", "Cita",
            TextSpec(
                "", font = TextFont.SERIF, italic = true, sizeFraction = 0.07f, shadow = true,
                animationIn = TextAnimation(TextAnimationType.TYPEWRITER, 1_500_000),
                animationOut = TextAnimation(TextAnimationType.FADE, 500_000),
            ),
        ),
        TextTemplate(
            "neon", "Neón",
            TextSpec(
                "", bold = true, sizeFraction = 0.09f, color = CYAN, strokeColor = 0xFF006064.toInt(), strokeWidth = 0.08f,
                shadow = true, animationIn = TextAnimation(TextAnimationType.ZOOM, 400_000), loop = TextLoopType.PULSE,
            ),
        ),
        TextTemplate(
            "palabras", "Palabra a palabra",
            TextSpec(
                "", bold = true, sizeFraction = 0.08f, strokeWidth = 0.05f,
                animationIn = TextAnimation(TextAnimationType.WORDS, 1_200_000),
                animationOut = TextAnimation(TextAnimationType.DROP, 400_000),
            ),
        ),
    )

    fun byId(id: String): TextTemplate? = all.firstOrNull { it.id == id }
}

/**
 * Plantillas de proyecto (ADR-0019): lienzo, fondo, mezcla maestra y clips de texto con sus
 * estilos y animaciones, sin medios. Así una plantilla no guarda rutas a fotos o videos del
 * usuario y sirve en cualquier proyecto.
 */
object ProjectTemplates {

    /** Plantilla a partir de [project]: quita los medios y deja solo las pistas de texto con sus clips. */
    fun fromProject(project: Project, id: String, name: String): Project = Project(
        id = id,
        name = name.trim().ifEmpty { project.name },
        canvas = project.canvas,
        background = project.background.takeUnless { it is Background.Blur } ?: Background.DEFAULT,
        master = project.master,
        tracks = listOf(Track(NewProject.MAIN_TRACK_ID, TrackKind.VIDEO)) +
            project.tracks.filter { it.kind == TrackKind.TEXT && it.clips.isNotEmpty() }.map { it.copy(hidden = false, locked = false) },
    )

    /** Proyecto nuevo con la estructura de [template]. */
    fun instantiate(template: Project, id: String, name: String): Project =
        template.copy(id = id, name = name.trim().ifEmpty { template.name })
}
