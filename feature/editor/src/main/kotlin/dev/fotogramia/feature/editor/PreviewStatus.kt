package dev.fotogramia.feature.editor

import dev.fotogramia.core.designsystem.TimeFormat
import java.util.Locale

/**
 * Tramos de la línea de tiempo ya depurados y su lectura en texto. Es pura (sin Compose) para
 * poder probarla en JVM; lo que dibuja y lo que lee el lector de pantalla salen de aquí.
 *
 * Solo hay tramos donde el motor informó algo: el tiempo sin dato queda sin dibujar y no entra en
 * ninguna suma.
 */
class PreviewStatusMap private constructor(val segments: List<PreviewSegment>, val durationUs: Long) {

    /** Duración cubierta por cada estado, solo los que tienen tiempo. */
    val totals: Map<PreviewSegmentStatus, Long> = PreviewSegmentStatus.entries
        .associateWith { status -> segments.filter { it.status == status }.sumOf { it.endUs - it.startUs } }
        .filterValues { it > 0 }

    /** Estados presentes, en el orden fijo de la leyenda. */
    val statuses: List<PreviewSegmentStatus> get() = totals.keys.toList()

    /** Lectura para el lector de pantalla: "Vista previa: preparado 12.0 s; ... de 40.0 s en total". */
    val description: String = "Vista previa: " + totals.entries.joinToString("; ") { (status, us) ->
        "${status.label.lowercase(Locale.ROOT)} ${seconds(us)}"
    } + ", de ${seconds(durationUs)} de proyecto"

    companion object {
        /**
         * Depura [segments] contra [durationUs]: recorta al proyecto, descarta los vacíos, ordena y,
         * si dos se solapan, el que empieza antes conserva el tiempo en disputa. `null` si no queda
         * ningún tramo, para que no se dibuje ni se anuncie nada.
         */
        fun of(segments: List<PreviewSegment>, durationUs: Long): PreviewStatusMap? {
            if (durationUs <= 0) return null
            val result = ArrayList<PreviewSegment>(segments.size)
            var cursor = 0L
            for (segment in segments.sortedWith(compareBy({ it.startUs }, { it.endUs }))) {
                val start = maxOf(segment.startUs, cursor, 0L)
                val end = minOf(segment.endUs, durationUs)
                if (end <= start) continue
                // Dos tramos contiguos del mismo estado se dibujan como uno solo.
                val last = result.lastOrNull()
                if (last != null && last.status == segment.status && last.endUs == start) {
                    result[result.lastIndex] = last.copy(endUs = end)
                } else {
                    result += PreviewSegment(start, end, segment.status)
                }
                cursor = end
            }
            return if (result.isEmpty()) null else PreviewStatusMap(result, durationUs)
        }

        private fun seconds(us: Long): String = String.format(Locale.ROOT, "%.1f s", us / 1_000_000.0)
    }
}

val PreviewSegmentStatus.label: String
    get() = when (this) {
        PreviewSegmentStatus.READY -> "Preparado"
        PreviewSegmentStatus.REALTIME -> "Tiempo real"
        PreviewSegmentStatus.INSUFFICIENT -> "Rendimiento insuficiente"
        PreviewSegmentStatus.PROCESSING -> "Procesando"
    }

val PreviewMode.label: String
    get() = when (this) {
        PreviewMode.AUTO -> "Automático"
        PreviewMode.PERFORMANCE -> "Rendimiento"
        PreviewMode.QUALITY -> "Calidad"
    }

val PreviewMode.hint: String
    get() = when (this) {
        PreviewMode.AUTO -> "El editor elige según lo que mide en este dispositivo, sin pasar de la resolución elegida."
        PreviewMode.PERFORMANCE -> "Prioriza la fluidez: puede bajar la resolución de la vista previa."
        PreviewMode.QUALITY -> "Prioriza la fidelidad: evita degradar la imagen aunque pierda fluidez."
    }

val PreviewResolution.label: String
    get() = if (shortSidePx == null) "Original" else "${shortSidePx}p"

/** Texto de lo que prepara un prerender. */
fun PrerenderScope.label(): String = when (this) {
    PrerenderScope.Whole -> "el proyecto"
    is PrerenderScope.Range -> "el tramo ${TimeFormat.precise(startUs)} a ${TimeFormat.precise(endUs)}"
}

/** Línea de progreso del prerender: "Preparando el proyecto 42 %", o sin porcentaje si no se mide. */
fun PrerenderState.Running.label(): String {
    val base = "Preparando ${scope.label()}"
    val percent = progress?.let { (it.coerceIn(0f, 1f) * 100).toInt() } ?: return base
    return "$base $percent %"
}

/** Tamaño legible en base 1024: "0 B", "512 KB", "12.4 MB", "1.3 GB". */
fun formatBytes(bytes: Long): String {
    val value = bytes.coerceAtLeast(0)
    if (value < 1024) return "$value B"
    val units = listOf("KB", "MB", "GB", "TB")
    var size = value / 1024.0
    var unit = 0
    while (size >= 1024 && unit < units.lastIndex) {
        size /= 1024
        unit++
    }
    return if (size >= 100) String.format(Locale.ROOT, "%.0f %s", size, units[unit]) else String.format(Locale.ROOT, "%.1f %s", size, units[unit])
}
