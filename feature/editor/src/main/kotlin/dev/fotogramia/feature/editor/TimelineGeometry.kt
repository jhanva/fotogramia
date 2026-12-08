package dev.fotogramia.feature.editor

import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.edit.MainTrack
import kotlin.math.roundToLong

/**
 * Conversión entre tiempo de proyecto y píxeles. El cabezal está fijo en el centro: la timeline se
 * desplaza bajo él. Es pura para poder probarla sin Compose.
 */
data class TimelineGeometry(
    val widthPx: Float,
    val pxPerSecond: Float,
    val positionUs: Long,
) {
    val centerX: Float get() = widthPx / 2f
    private val pxPerUs: Float get() = pxPerSecond / 1_000_000f

    fun xOf(timeUs: Long): Float = centerX + (timeUs - positionUs) * pxPerUs

    fun timeAt(x: Float): Long = positionUs + ((x - centerX) / pxPerUs).roundToLong()

    fun durationOf(dx: Float): Long = (dx / pxPerUs).roundToLong()

    fun isVisible(startUs: Long, endUs: Long, marginPx: Float = 0f): Boolean =
        xOf(endUs) >= -marginPx && xOf(startUs) <= widthPx + marginPx

    /** Miniaturas de un clip: posición x de cada una y el tiempo de fuente que representa. */
    fun tiles(clip: Clip, media: MediaRef, tileWidthPx: Float, marginPx: Float): List<Tile> {
        if (tileWidthPx <= 0f) return emptyList()
        val x0 = xOf(clip.timelineStartUs)
        val x1 = xOf(clip.timelineEndUs)
        val first = maxOf(0, ((-marginPx - x0) / tileWidthPx).toInt())
        val result = mutableListOf<Tile>()
        var k = first
        while (true) {
            val x = x0 + k * tileWidthPx
            if (x >= x1 || x >= widthPx + marginPx) break
            val sourceUs = if (media.kind == MediaKind.IMAGE) 0L
            else clip.sourceAtOffset(clip.sourceOffsetAt(durationOf(k * tileWidthPx)))
            result += Tile(x, sourceUs.coerceAtMost(maxOf(0L, media.durationUs - 1)))
            k++
        }
        return result
    }

    data class Tile(val x: Float, val sourceUs: Long)

    companion object {
        const val MIN_PX_PER_SECOND = 6f
        const val MAX_PX_PER_SECOND = 1200f
    }
}

enum class TrimEdge { START, END }

/**
 * Nuevo rango de fuente al arrastrar un borde [deltaUs] en tiempo de timeline. Los videos quedan
 * dentro del medio; las imágenes se alargan libremente. Siempre se respeta la duración mínima.
 * Con velocidad, el arrastre se convierte con la velocidad del borde; en un clip invertido el
 * borde izquierdo (inicio de la reproducción) es el final del tramo de fuente (ADR-0015).
 */
fun trimmedRange(clip: Clip, media: MediaRef, edge: TrimEdge, deltaUs: Long): Pair<Long, Long> {
    val edgeSpeed = if (clip.isNormalSpeed) 1.0
    else clip.speedMap.speedAtSource(if (edge == TrimEdge.START) 0L else clip.sourceDurationUs - 1).toDouble()
    val deltaSource = (deltaUs * edgeSpeed).roundToLong()
    val min = (MainTrack.MIN_CLIP_DURATION_US * edgeSpeed).roundToLong().coerceAtLeast(1)
    val isImage = media.kind == MediaKind.IMAGE
    val start = clip.sourceStartUs
    val end = clip.sourceEndUs
    val maxEnd = if (isImage) Long.MAX_VALUE else media.durationUs
    return when {
        edge == TrimEdge.START && isImage -> start to (clip.sourceDurationUs - deltaSource).coerceAtLeast(min)
        edge == TrimEdge.START && !clip.reversed -> {
            val newStart = (start + deltaSource).coerceIn(0L, end - min)
            newStart to (end - newStart)
        }
        edge == TrimEdge.START -> start to ((end - deltaSource).coerceIn(start + min, maxEnd) - start)
        !clip.reversed -> start to (clip.sourceDurationUs + deltaSource).coerceIn(min, maxEnd - start)
        else -> {
            val newStart = (start - deltaSource).coerceIn(0L, end - min)
            newStart to (end - newStart)
        }
    }
}

/** Índice de destino al soltar un clip arrastrado en [timeUs]: cuenta los demás clips que quedan antes. */
fun dropIndex(clips: List<Clip>, movingId: String, timeUs: Long): Int =
    clips.filter { it.id != movingId }.count { (it.timelineStartUs + it.timelineEndUs) / 2 < timeUs }

/** Recorte de un clip de pista libre: rango de fuente e inicio explícito si cambia. */
data class FreeTrim(val sourceStartUs: Long, val sourceDurationUs: Long, val timelineStartUs: Long?)

/**
 * En una pista libre el extremo que no se arrastra queda quieto. Video y audio recortan la fuente
 * (el comando desplaza el inicio); imágenes y texto ([media] nulo) solo cambian de duración, así
 * que al arrastrar el borde izquierdo se fija un inicio explícito.
 */
fun freeTrimmedRange(clip: Clip, media: MediaRef?, edge: TrimEdge, deltaUs: Long): FreeTrim {
    if (media != null && media.kind != MediaKind.IMAGE) {
        val (start, duration) = trimmedRange(clip, media, edge, deltaUs)
        return FreeTrim(start, duration, null)
    }
    val min = MainTrack.MIN_CLIP_DURATION_US
    return when (edge) {
        TrimEdge.END -> FreeTrim(clip.sourceStartUs, (clip.sourceDurationUs + deltaUs).coerceAtLeast(min), null)
        TrimEdge.START -> {
            val start = (clip.timelineStartUs + deltaUs).coerceIn(0L, clip.timelineEndUs - min)
            FreeTrim(clip.sourceStartUs, clip.timelineEndUs - start, start)
        }
    }
}
