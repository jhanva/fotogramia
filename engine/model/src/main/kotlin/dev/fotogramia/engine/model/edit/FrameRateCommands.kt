package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.FrameRates
import dev.fotogramia.engine.model.MeasuredFrameRate
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectSanity

/**
 * Fija la frecuencia de cuadros del lienzo en una de las [FrameRates.PRESETS] y sale del modo
 * automático. Ninguna otra edición cambia la frecuencia de un proyecto con frecuencia fija.
 */
data class SetFrameRate(val fps: Int) : EditCommand {
    override val label = "Cuadros por segundo"

    override fun apply(project: Project): Project {
        if (fps !in FrameRates.PRESETS) throw EditException("Frecuencia no admitida: $fps")
        return project.copy(canvas = project.canvas.copy(frameRateNum = fps, frameRateDen = 1, frameRateAuto = false))
    }
}

/**
 * Pone la frecuencia en modo automático: sigue al primer video del proyecto (`FrameRates.follow`,
 * que el historial aplica tras cada edición). Sin videos con frecuencia conocida conserva la actual.
 */
data object SetFrameRateAuto : EditCommand {
    override val label = "Cuadros por segundo automáticos"

    override fun apply(project: Project): Project =
        FrameRates.follow(project.copy(canvas = project.canvas.copy(frameRateAuto = true)))
}

/** Frecuencia medida de un medio: [uri] identifica el archivo que se midió, para no aplicarla a otro. */
data class MeasuredMedia(val mediaId: String, val uri: String, val rate: MeasuredFrameRate)

/**
 * Pone la frecuencia en modo automático y, en el mismo paso de deshacer, anota la frecuencia de
 * los videos importados antes de medirla. Las medidas se tomaron sin bloquear la edición, así que
 * se aplican sobre el proyecto actual y solo a los medios que siguen sin medida y con el mismo
 * archivo: un medio que mientras tanto se midió, se reemplazó o se borró no se toca, y ninguna otra
 * edición hecha durante la medición se pierde.
 */
data class SetFrameRateAutoMeasured(val measured: List<MeasuredMedia>) : EditCommand {
    override val label = SetFrameRateAuto.label

    override fun apply(project: Project): Project {
        val byId = measured.associateBy { it.mediaId }
        val media = project.media.map { ref ->
            val found = byId[ref.id]
            if (found == null || ref.kind != MediaKind.VIDEO || ref.frameRateKnown || ref.uri != found.uri || !found.rate.isSane()) {
                ref
            } else {
                ref.copy(frameRateNum = found.rate.num, frameRateDen = found.rate.den)
            }
        }
        return SetFrameRateAuto.apply(project.copy(media = media))
    }

    private fun MeasuredFrameRate.isSane() =
        num > 0 && den > 0 && num <= ProjectSanity.MAX_FRAME_RATE.toLong() * MAX_MEDIA_FACTOR * den

    private companion object {
        /** Mismo tope que `ProjectSanity` admite para la frecuencia de un medio. */
        const val MAX_MEDIA_FACTOR = 4
    }
}
