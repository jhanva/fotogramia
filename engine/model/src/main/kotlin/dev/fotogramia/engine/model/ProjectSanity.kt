package dev.fotogramia.engine.model

/**
 * Límites de un documento leído del disco (Fase 5). [ProjectValidator] revisa la coherencia de
 * la edición; esto revisa que los valores sean razonables antes de usarlos, para que un archivo
 * dañado o manipulado no lleve a reservar memoria sin límite ni a abrir URI arbitrarias.
 */
object ProjectSanity {
    const val MAX_CANVAS_SIDE = 8192
    const val MAX_FRAME_RATE = 240
    const val MAX_TRACKS = 64
    const val MAX_CLIPS = 5000
    const val MAX_MEDIA = 2000
    const val MAX_MEDIA_SIDE = 65536
    const val MAX_NAME_LENGTH = 256

    /** 24 horas: ningún proyecto ni medio de un editor de móvil dura más. */
    const val MAX_DURATION_US = 24L * 60 * 60 * 1_000_000

    /** Esquemas de URI que puede guardar un proyecto: medios elegidos y archivos propios. */
    val ALLOWED_SCHEMES = setOf("content", "file")

    /** Problemas encontrados; vacío si el documento es razonable. */
    fun problems(project: Project): List<String> {
        val problems = mutableListOf<String>()
        val canvas = project.canvas
        if (canvas.width !in 2..MAX_CANVAS_SIDE || canvas.height !in 2..MAX_CANVAS_SIDE) problems += "Lienzo fuera de rango"
        if (canvas.frameRateNum <= 0 || canvas.frameRateDen <= 0 || canvas.frameRateNum > MAX_FRAME_RATE.toLong() * canvas.frameRateDen) {
            problems += "Cuadros por segundo fuera de rango"
        }
        if (project.name.length > MAX_NAME_LENGTH) problems += "Nombre demasiado largo"
        if (project.tracks.size > MAX_TRACKS) problems += "Demasiadas pistas"
        if (project.tracks.any { it.name.length > MAX_NAME_LENGTH }) problems += "Nombre de pista demasiado largo"
        if (project.tracks.sumOf { it.clips.size } > MAX_CLIPS) problems += "Demasiados clips"
        if (project.media.size > MAX_MEDIA) problems += "Demasiados medios"
        for (media in project.media) {
            if (media.durationUs !in 0..MAX_DURATION_US) problems += "Duración inválida en ${media.id}"
            if (media.frameRateNum < 0 || media.frameRateDen < 1 || media.frameRateNum > MAX_FRAME_RATE.toLong() * 4 * media.frameRateDen) {
                problems += "Cuadros por segundo inválidos en ${media.id}"
            }
            if (media.width !in 0..MAX_MEDIA_SIDE || media.height !in 0..MAX_MEDIA_SIDE) problems += "Tamaño inválido en ${media.id}"
            if (!allowedUri(media.uri) || (media.reversedUri.isNotEmpty() && !allowedUri(media.reversedUri))) problems += "URI no admitida en ${media.id}"
        }
        for (clip in project.tracks.flatMap { it.clips }) {
            if (clip.timelineStartUs > MAX_DURATION_US || clip.sourceStartUs > MAX_DURATION_US || clip.sourceDurationUs > MAX_DURATION_US) {
                problems += "Tiempos fuera de rango en ${clip.id}"
            }
            if (clip.anchor != null && clip.anchor.offsetUs !in -MAX_DURATION_US..MAX_DURATION_US) problems += "Ancla fuera de rango en ${clip.id}"
            // El recurso de un filtro es el id de su receta (ADR-0025), no una URI.
            if (clip.effects.any { !it.isFilter && it.resource.isNotEmpty() && !allowedUri(it.resource) }) problems += "Recurso no admitido en ${clip.id}"
        }
        return problems
    }

    /** El esquema en minúsculas está en [ALLOWED_SCHEMES]. */
    fun allowedUri(uri: String): Boolean = uri.substringBefore(':', "").lowercase() in ALLOWED_SCHEMES
}
