package dev.fotogramia.engine.timeline

import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.rendering.KeyframedBrightnessEffect
import dev.fotogramia.engine.rendering.WipeMaskEffect

class CompilationException(message: String) : IllegalArgumentException(message)

/** Resultado de compilar un proyecto: la misma composición sirve para preview y export. */
@UnstableApi
class CompiledComposition(val composition: Composition, val layout: LaneLayout, val hasAudio: Boolean)

/**
 * Traduce el documento de proyecto a una [Composition] de Media3 (ADR-0001). Es la única
 * puerta entre el modelo y Media3.
 *
 * Alcance actual (Fase 1): una pista de video con clips de video o imagen a velocidad 1 y su
 * audio, fundidos y cortinillas con solapamiento real y brillo animable. Durante una transición
 * el audio de ambos clips suena a la vez (el fundido de audio llega en la Fase 2). Lo demás se
 * rechaza con un mensaje explícito en lugar de ignorarse.
 */
@UnstableApi
object CompositionCompiler {

    const val EFFECT_BRIGHTNESS = "brightness"
    const val PARAM_AMOUNT = "amount"

    fun compile(project: Project): CompiledComposition {
        val errors = ProjectValidator.validate(project)
        if (errors.isNotEmpty()) throw CompilationException("Proyecto inválido: $errors")
        val videoTracks = project.tracks.filter { it.kind == TrackKind.VIDEO && !it.hidden }
        if (videoTracks.size != 1) {
            throw CompilationException("La Fase 0 compila exactamente una pista de video visible")
        }
        val track = videoTracks.single()
        val clips = track.clips
        if (clips.isEmpty()) throw CompilationException("La pista de video no tiene clips")
        clips.firstOrNull { it.speed != 1.0 }?.let {
            throw CompilationException("Velocidad distinta de 1 aún no soportada: ${it.id}")
        }

        val layout = LaneLayout.of(clips, project.durationUs)
        val withAudio = project.hasAudibleAudio
        val trackTypes = if (withAudio) setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO) else setOf(C.TRACK_TYPE_VIDEO)
        val top = buildLane(project, layout.top, layout, trackTypes, track.muted)
        val composition = if (layout.needsSecondLane) {
            val bottom = buildLane(project, layout.bottom, layout, trackTypes, track.muted)
            Composition.Builder(top, bottom)
                .setVideoCompositorSettings(
                    TransitionCompositorSettings(project.canvas.width, project.canvas.height, layout),
                )
                .build()
        } else {
            Composition.Builder(top).build()
        }
        return CompiledComposition(composition, layout, withAudio)
    }

    /**
     * Con pista de audio en la secuencia, Media3 rellena con silencio los clips sin audio (imágenes,
     * videos mudos o silenciados), así que los dos carriles se mezclan sin huecos de sonido.
     */
    private fun buildLane(
        project: Project,
        segments: List<LaneSegment>,
        layout: LaneLayout,
        trackTypes: Set<Int>,
        muted: Boolean,
    ): EditedMediaItemSequence {
        val builder = EditedMediaItemSequence.Builder(trackTypes)
        for (segment in segments) {
            when (segment) {
                is LaneSegment.Gap -> builder.addGap(segment.durationUs)
                is LaneSegment.ClipSegment -> builder.addItem(editedItem(project, segment.clip, layout, muted))
            }
        }
        return builder.build()
    }

    private fun editedItem(project: Project, clip: Clip, layout: LaneLayout, muted: Boolean): EditedMediaItem {
        val media = project.mediaById(clip.mediaId)
            ?: throw CompilationException("Medio faltante: ${clip.mediaId}")
        val effects = mutableListOf<Effect>(
            Presentation.createForWidthAndHeight(
                project.canvas.width,
                project.canvas.height,
                Presentation.LAYOUT_SCALE_TO_FIT,
            ),
        )
        effects += clipEffects(clip)
        wipeMask(clip, layout)?.let { effects += it }

        return when (media.kind) {
            MediaKind.VIDEO -> {
                val item = MediaItem.Builder()
                    .setUri(media.uri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionUs(clip.sourceStartUs)
                            .setEndPositionUs(clip.sourceEndUs)
                            .build(),
                    )
                    .build()
                EditedMediaItem.Builder(item)
                    .setRemoveAudio(muted || !media.hasAudio || clip.volume == 0f)
                    .setEffects(Effects(emptyList(), effects))
                    .build()
            }
            MediaKind.IMAGE -> {
                val item = MediaItem.Builder()
                    .setUri(media.uri)
                    .setImageDurationMs(clip.timelineDurationUs / 1000)
                    .build()
                EditedMediaItem.Builder(item)
                    .setDurationUs(clip.timelineDurationUs)
                    .setFrameRate(project.canvas.frameRateNum / project.canvas.frameRateDen)
                    .setEffects(Effects(emptyList(), effects))
                    .build()
            }
            MediaKind.AUDIO -> throw CompilationException("Un audio no puede ir en una pista de video: ${clip.id}")
        }
    }

    private fun clipEffects(clip: Clip): List<Effect> = clip.effects.map { instance ->
        when (instance.effectId) {
            EFFECT_BRIGHTNESS -> KeyframedBrightnessEffect(
                amount = instance.params[PARAM_AMOUNT]
                    ?: throw CompilationException("El brillo necesita el parámetro $PARAM_AMOUNT"),
                clipPtsStartUs = effectPtsBase(clip),
            )
            else -> throw CompilationException("Efecto desconocido: ${instance.effectId}")
        }
    }

    /**
     * Cortinilla: siempre se enmascara el clip del carril superior. Si ese clip es el entrante
     * aparece desde la izquierda; si es el saliente desaparece descubriendo el inferior.
     */
    private fun wipeMask(clip: Clip, layout: LaneLayout): WipeMaskEffect? {
        if (!layout.isOnTopLane(clip)) return null
        val incoming = clip.transitionIn
        if (incoming?.type == TransitionType.WIPE_LEFT) {
            return WipeMaskEffect(effectPtsBase(clip), incoming.durationUs, incoming.easing, revealing = true)
        }
        val next = layout.nextClip(clip) ?: return null
        val outgoing = next.transitionIn
        if (outgoing?.type == TransitionType.WIPE_LEFT) {
            val start = effectPtsBase(clip) + (next.timelineStartUs - clip.timelineStartUs)
            return WipeMaskEffect(start, outgoing.durationUs, outgoing.easing, revealing = false)
        }
        return null
    }

    /**
     * Tiempo de presentación que Media3 entrega a los efectos para el primer cuadro del clip.
     * Las secuencias empiezan en cero y los huecos ocupan tiempo, así que coincide con el inicio
     * en la timeline. Lo verifica la prueba instrumentada de keyframes.
     */
    private fun effectPtsBase(clip: Clip): Long = clip.timelineStartUs
}
