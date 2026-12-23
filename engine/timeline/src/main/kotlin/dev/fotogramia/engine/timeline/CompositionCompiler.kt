package dev.fotogramia.engine.timeline

import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.SpeedParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.annotation.OptIn
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.GaussianBlur
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.EffectCatalog
import dev.fotogramia.engine.model.FrameGrid
import dev.fotogramia.engine.model.FrameRates
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.DuckingEnvelope
import dev.fotogramia.engine.model.GainEnvelope
import dev.fotogramia.engine.model.dbToGain
import dev.fotogramia.engine.model.renderEffects
import dev.fotogramia.engine.timeline.audio.MasterProcessor
import dev.fotogramia.engine.timeline.audio.StripConfig
import dev.fotogramia.engine.timeline.audio.StripProcessor
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.rendering.BackgroundFillEffect
import dev.fotogramia.engine.rendering.BlendedImageEffect
import dev.fotogramia.engine.rendering.CatalogEffect
import dev.fotogramia.engine.rendering.LutEffect
import dev.fotogramia.engine.rendering.LayerTransformation
import dev.fotogramia.engine.rendering.MatteEffect
import dev.fotogramia.engine.rendering.OpacityEffect
import dev.fotogramia.engine.rendering.PersonMatteEffect
import dev.fotogramia.engine.rendering.TextLayer
import dev.fotogramia.engine.rendering.TextLayerOverlay
import dev.fotogramia.engine.rendering.TransitionEffect

class CompilationException(message: String) : IllegalArgumentException(message)

/**
 * Resultado de compilar un proyecto: la misma composición sirve para preview y export.
 * [videoSequenceCount] decide el grafo de preview (PoC 1).
 */
@UnstableApi
class CompiledComposition(
    val composition: Composition,
    val videoSequenceCount: Int,
    val hasAudio: Boolean,
)

/**
 * Traduce el documento de proyecto a una [Composition] de Media3 (ADR-0001, ADR-0013). Es la
 * única puerta entre el modelo y Media3.
 *
 * Alcance (Fase 2): pistas de video e imagen con capas, transformaciones, opacidad, recorte,
 * máscaras y claves de color; catálogo de transiciones con solapamiento en la pista principal,
 * con fundido de audio; pistas de audio con
 * volumen y fundidos; texto; fondo sólido, degradado o desenfocado. Lo que aún no se soporta
 * (velocidad distinta de 1) se rechaza con un mensaje explícito en lugar de ignorarse.
 */
@UnstableApi
object CompositionCompiler {

    /** Desenfoque de referencia para un lienzo de 1080 de lado corto; se escala con la resolución. */
    private const val BLUR_REFERENCE_SIDE = 1080f

    /**
     * [hdrMode] es un `Composition.HDR_MODE_*`: el export lo elige según los ajustes (ADR-0020); la
     * vista previa usa el valor por defecto de Media3.
     */
    /**
     * [realtime] es para la vista previa: los efectos caros (recorte de persona) pueden ir un cuadro
     * por detrás en vez de frenar la reproducción. Al exportar se deja en `false`.
     *
     * [cadence] elige dónde se limitan los cuadros a la frecuencia del lienzo (ver [CadenceStrategy]) y
     * solo cuenta con [realtime]: el export siempre usa [CadenceStrategy.EFFECT].
     */
    fun compile(
        project: Project,
        hdrMode: Int = Composition.HDR_MODE_KEEP_HDR,
        realtime: Boolean = false,
        cadence: CadenceStrategy = CadenceStrategy.configured(),
    ): CompiledComposition {
        realtimeEffects.set(realtime)
        cadenceStrategy.set(if (realtime) cadence else CadenceStrategy.EFFECT)
        try {
            return compileVideo(project, hdrMode)
        } finally {
            realtimeEffects.remove()
            cadenceStrategy.remove()
        }
    }

    /** Se lee al crear los efectos de cada clip durante [compile], que es síncrono. */
    private val realtimeEffects = ThreadLocal<Boolean>()

    /** Variante de cadencia de la compilación en curso; ver [compile]. */
    private val cadenceStrategy = ThreadLocal<CadenceStrategy>()

    private fun currentCadence(): CadenceStrategy = cadenceStrategy.get() ?: CadenceStrategy.EFFECT

    private fun compileVideo(project: Project, hdrMode: Int): CompiledComposition {
        val errors = ProjectValidator.validate(project)
        if (errors.isNotEmpty()) throw CompilationException("Proyecto inválido: $errors")
        project.tracks.flatMap { it.clips }.firstOrNull { it.reversed && project.mediaById(it.mediaId)?.reversedUri.isNullOrEmpty() }?.let {
            throw CompilationException("Falta el proxy invertido del clip ${it.id}")
        }
        val total = project.durationUs
        // Las imágenes con fusión no entran en el compositor: se dibujan sobre su salida (ADR-0017).
        val videoTracks = project.tracks
            .filter { it.kind == TrackKind.VIDEO && !it.hidden }
            .map { track -> track.copy(clips = track.clips.filter { it.blendMode == BlendMode.NORMAL }) }
            .filter { it.clips.isNotEmpty() }
        if (videoTracks.isEmpty()) throw CompilationException("No hay clips de video visibles")
        val main = project.mainTrack?.takeIf { it in videoTracks }

        val sequences = mutableListOf<EditedMediaItemSequence>()
        val lanes = mutableListOf<VideoLane>()
        val laneEnds = mutableListOf<List<Long>>()
        // De arriba abajo: la última pista de video es la capa superior (entrada 0 del compositor).
        for (track in videoTracks.reversed()) {
            addVideoTrack(project, track, total, Profile.FOREGROUND, sequences, lanes, laneEnds)
        }
        val background = project.background
        if (background is Background.Blur && main != null) {
            addVideoTrack(project, main, total, Profile.Backdrop(background.sigma), sequences, lanes, laneEnds)
        }
        val videoCount = sequences.size
        for (track in project.tracks.filter { it.kind == TrackKind.AUDIO && it.clips.isNotEmpty() }) {
            if (project.trackHasAudibleAudio(track)) sequences += audioSequence(project, track, total)
        }

        val builder = Composition.Builder(sequences)
        if (videoCount > 1) {
            builder.setVideoCompositorSettings(LayerCompositorSettings(project.canvas.width, project.canvas.height, lanes))
        }
        // Los finales de elemento solo importan al reproductor de la vista previa con una secuencia: con
        // dos o más, la cadencia actúa sobre la salida del compositor, que es un solo flujo.
        val streamEnds = if (realtimeEffects.get() == true && videoCount == 1) laneEnds.single() else emptyList()
        builder.setEffects(Effects(masterProcessors(project), compositionEffects(project, streamEnds, videoCount)))
        builder.setHdrMode(hdrMode)
        return CompiledComposition(builder.build(), videoCount, project.hasAudibleAudio)
    }

    /**
     * Solo el sonido del proyecto, para exportar audio (Fase 5): las mismas cadenas de clip, pista
     * y bus maestro que [compile], sin video. Las partes sin sonido de las pistas de video
     * (imágenes, videos mudos o silenciados) quedan como silencio.
     */
    fun compileAudio(project: Project): CompiledComposition {
        val errors = ProjectValidator.validate(project)
        if (errors.isNotEmpty()) throw CompilationException("Proyecto inválido: $errors")
        if (!project.hasAudibleAudio) throw CompilationException("El proyecto no tiene sonido")
        val total = project.durationUs
        val sequences = mutableListOf<EditedMediaItemSequence>()
        for (track in project.tracks.filter { it.kind == TrackKind.VIDEO && project.trackHasAudibleAudio(it) }) {
            val clips = track.clips.filter { it.blendMode == BlendMode.NORMAL }
            if (clips.isEmpty()) continue
            val layout = LaneLayout.of(clips, total)
            audioLane(project, track, layout.top, layout)?.let { sequences += it }
            if (layout.needsSecondLane) audioLane(project, track, layout.bottom, layout)?.let { sequences += it }
        }
        for (track in project.tracks.filter { it.kind == TrackKind.AUDIO && it.clips.isNotEmpty() }) {
            if (project.trackHasAudibleAudio(track)) sequences += audioSequence(project, track, total)
        }
        if (sequences.isEmpty()) throw CompilationException("El proyecto no tiene sonido")
        val builder = Composition.Builder(sequences)
        builder.setEffects(Effects(masterProcessors(project), emptyList()))
        return CompiledComposition(builder.build(), videoSequenceCount = 0, hasAudio = true)
    }

    /** Carril de una pista de video convertido en solo audio; `null` si no suena en ningún tramo. */
    private fun audioLane(project: Project, track: Track, segments: List<LaneSegment>, layout: LaneLayout): EditedMediaItemSequence? {
        val builder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        var items = 0
        for (segment in segments) {
            when (segment) {
                is LaneSegment.Gap -> builder.addGap(segment.durationUs)
                is LaneSegment.Part -> {
                    val clip = segment.clip
                    val media = project.mediaById(clip.mediaId) ?: throw CompilationException("Medio faltante: ${clip.mediaId}")
                    if (media.kind != MediaKind.VIDEO || !media.hasAudio || clip.volume.isZero) {
                        builder.addGap(segment.durationUs)
                    } else {
                        builder.addItem(
                            timedItem(media, clip, segment.offsetInClipUs, segment.durationUs)
                                .setRemoveVideo(true)
                                .setEffects(Effects(audioProcessors(project, track, clip, layout, segment.offsetInClipUs), emptyList()))
                                .build(),
                        )
                        items++
                    }
                }
            }
        }
        return if (items == 0) null else builder.build()
    }

    /** Perfil de efectos de una pista de video: normal, o fondo desenfocado de la principal. */
    private sealed interface Profile {
        data object FOREGROUND : Profile
        data class Backdrop(val sigma: Float) : Profile
    }

    private fun addVideoTrack(
        project: Project,
        track: Track,
        totalUs: Long,
        profile: Profile,
        sequences: MutableList<EditedMediaItemSequence>,
        lanes: MutableList<VideoLane>,
        laneEnds: MutableList<List<Long>>,
    ) {
        val layout = LaneLayout.of(track.clips, totalUs)
        val withAudio = profile == Profile.FOREGROUND && project.trackHasAudibleAudio(track)
        val types = if (withAudio) setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO) else setOf(C.TRACK_TYPE_VIDEO)
        val audible = withAudio && !track.muted
        sequences += buildLane(project, track, layout.top, layout, types, audible, profile)
        lanes += VideoLane(layout, Lane.TOP)
        laneEnds += partEnds(layout.top)
        if (layout.needsSecondLane) {
            sequences += buildLane(project, track, layout.bottom, layout, types, audible, profile)
            lanes += VideoLane(layout, Lane.BOTTOM)
            laneEnds += partEnds(layout.bottom)
        }
    }

    /**
     * Con pista de audio en la secuencia, Media3 rellena con silencio los clips sin audio (imágenes,
     * videos mudos o silenciados), así que los carriles se mezclan sin huecos de sonido.
     */
    private fun buildLane(
        project: Project,
        track: Track,
        segments: List<LaneSegment>,
        layout: LaneLayout,
        trackTypes: Set<Int>,
        audible: Boolean,
        profile: Profile,
    ): EditedMediaItemSequence {
        val builder = EditedMediaItemSequence.Builder(trackTypes)
        for (segment in segments) {
            when (segment) {
                is LaneSegment.Gap -> builder.addGap(segment.durationUs)
                is LaneSegment.Part -> builder.addItem(videoItem(project, track, segment, layout, audible, profile))
            }
        }
        return builder.build()
    }

    private fun videoItem(
        project: Project,
        track: Track,
        part: LaneSegment.Part,
        layout: LaneLayout,
        audible: Boolean,
        profile: Profile,
    ): EditedMediaItem {
        val clip = part.clip
        val media = project.mediaById(clip.mediaId) ?: throw CompilationException("Medio faltante: ${clip.mediaId}")
        val effects = when (profile) {
            Profile.FOREGROUND -> foregroundEffects(project, part, layout)
            is Profile.Backdrop -> backdropEffects(project, part, layout, profile.sigma)
        }
        return when (media.kind) {
            MediaKind.VIDEO -> {
                val keepAudio = audible && media.hasAudio && !clip.volume.isZero
                val builder = timedItem(media, clip, part.offsetInClipUs, part.durationUs)
                // Limitador temprano de Media3 (solo vista previa y según la variante): descarta antes de la
                // cadena de efectos los cuadros que el lienzo no puede mostrar.
                currentCadence().earlyFrameRate(project, clip)?.let { builder.setFrameRate(it) }
                builder
                    .setRemoveAudio(!keepAudio)
                    .setEffects(Effects(if (keepAudio) audioProcessors(project, track, clip, layout, part.offsetInClipUs) else emptyList(), effects))
                    .build()
            }
            MediaKind.IMAGE -> {
                val item = MediaItem.Builder()
                    .setUri(media.uri)
                    .setImageDurationMs(part.durationUs / 1000)
                    .build()
                EditedMediaItem.Builder(item)
                    .setDurationUs(part.durationUs)
                    .setFrameRate(FrameGrid(project.canvas.frameRateNum, project.canvas.frameRateDen).roundedFps)
                    .setEffects(Effects(emptyList(), effects))
                    .build()
            }
            MediaKind.AUDIO -> throw CompilationException("Un audio no puede ir en una pista de video: ${clip.id}")
        }
    }

    /**
     * Medio recortado al rango de fuente del clip. `CompositionPlayer` exige además la duración
     * completa del medio en el `EditedMediaItem` (`setDurationUs`) para calcular la duración de
     * cada secuencia; el export no la pide (hallazgo en el S23, ver docs/RESEARCH.md).
     */
    @OptIn(ExperimentalApi::class)
    private fun timedItem(media: MediaRef, clip: Clip, offsetUs: Long = 0, durationUs: Long = clip.timelineDurationUs): EditedMediaItem.Builder {
        // Tramo de fuente en orden de reproducción que corresponde a la parte (ADR-0015).
        val fromUs = clip.sourceOffsetAt(offsetUs)
        val toUs = if (offsetUs + durationUs >= clip.timelineDurationUs) clip.sourceDurationUs else clip.sourceOffsetAt(offsetUs + durationUs)
        // En reversa se lee el proxy invertido: el desplazamiento o del tramo [s, e] está en D - e + o.
        val (uri, base) = if (clip.reversed) media.reversedUri to (media.durationUs - clip.sourceEndUs) else media.uri to clip.sourceStartUs
        val item = MediaItem.Builder()
            .setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionUs(base + fromUs)
                    .setEndPositionUs(base + toUs)
                    .build(),
            )
            .build()
        val builder = EditedMediaItem.Builder(item).setDurationUs(media.durationUs)
        if (!clip.isNormalSpeed) {
            val provider = StepSpeedProvider(clip.speedMap.stepsBetween(fromUs, toUs).map { (start, end, speed) -> Triple(start - fromUs, end - fromUs, speed) })
            builder.setSpeed(SpeedParameters(provider, clip.keepPitch))
        }
        return builder
    }

    /**
     * Orden: color (brillo), recorte y volteo de la fuente, máscara y clave de color (en
     * coordenadas del medio), ajuste al lienzo, transformación, opacidad y transiciones, que
     * trabajan en coordenadas del lienzo.
     */
    private fun foregroundEffects(project: Project, part: LaneSegment.Part, layout: LaneLayout): List<Effect> = buildList {
        val clip = part.clip
        val base = effectPtsBase(clip)
        addAll(colorEffects(project, clip))
        addAll(sourceGeometry(clip))
        if (clip.mask != null || clip.key != null) add(MatteEffect(clip.mask, clip.key))
        clip.person?.let { add(PersonMatteEffect(it, realtime = realtimeEffects.get() == true)) }
        add(Presentation.createForWidthAndHeight(project.canvas.width, project.canvas.height, Presentation.LAYOUT_SCALE_TO_FIT))
        if (!clip.transform.isIdentity) {
            add(LayerTransformation(clip.transform, base))
            add(OpacityEffect(clip.transform.opacity, base))
        }
        addAll(transitionEffects(part, layout))
    }

    /** Fondo desenfocado: el mismo clip ampliado hasta cubrir el lienzo, sin transformación. */
    private fun backdropEffects(project: Project, part: LaneSegment.Part, layout: LaneLayout, sigma: Float): List<Effect> = buildList {
        val clip = part.clip
        addAll(colorEffects(project, clip))
        addAll(sourceGeometry(clip))
        add(Presentation.createForWidthAndHeight(project.canvas.width, project.canvas.height, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
        val side = minOf(project.canvas.width, project.canvas.height)
        add(GaussianBlur(sigma * side / BLUR_REFERENCE_SIDE))
        addAll(transitionEffects(part, layout))
    }

    private fun sourceGeometry(clip: Clip): List<Effect> = buildList {
        val crop = clip.transform.crop
        if (!crop.isFull) {
            // Crop usa coordenadas normalizadas con y hacia arriba.
            add(Crop(crop.left * 2 - 1, crop.right * 2 - 1, 1 - crop.bottom * 2, 1 - crop.top * 2))
        }
        if (clip.transform.flipHorizontal || clip.transform.flipVertical) {
            add(
                ScaleAndRotateTransformation.Builder()
                    .setScale(if (clip.transform.flipHorizontal) -1f else 1f, if (clip.transform.flipVertical) -1f else 1f)
                    .build(),
            )
        }
    }

    /**
     * Efectos del catálogo en el orden del clip (ADR-0017), en coordenadas del medio. El radio del
     * desenfoque se escala como el de los demás parámetros en píxeles: referidos a 1080 de lado corto.
     * El filtro de un toque llega ya expandido en los efectos de su receta (ADR-0025).
     */
    private fun colorEffects(project: Project, clip: Clip): List<Effect> = clip.renderEffects.map { instance ->
        val manifest = EffectCatalog.manifest(instance.effectId)
            ?: throw CompilationException("Efecto desconocido: ${instance.effectId}")
        val base = effectPtsBase(clip)
        when (manifest.id) {
            EffectCatalog.LUT -> LutEffect(
                instance.resource,
                instance.params[EffectCatalog.INTENSITY] ?: AnimatedValue.of(1f),
                base,
            )
            EffectCatalog.BLUR -> {
                val sigma = instance.params["sigma"]?.constant ?: manifest.param("sigma")!!.default
                val media = project.mediaById(clip.mediaId)
                val side = media?.let { minOf(it.width, it.height) }?.takeIf { it > 0 } ?: BLUR_REFERENCE_SIDE.toInt()
                GaussianBlur(sigma * side / BLUR_REFERENCE_SIDE)
            }
            else -> CatalogEffect(manifest, instance.params, base)
        }
    }

    /**
     * Transiciones del catálogo (ADR-0014). El cuerpo de un clip con transición de entrada lleva
     * el efecto como entrante, que decide qué se ve; la cola del saliente solo lo lleva cuando
     * también se mueve o se pixela. El fundido simple lo resuelve el compositor.
     */
    private fun transitionEffects(part: LaneSegment.Part, layout: LaneLayout): List<Effect> {
        val clip = part.clip
        if (!part.isTail) {
            val incoming = clip.transitionIn ?: return emptyList()
            if (incoming.type == TransitionType.CROSSFADE) return emptyList()
            return listOf(TransitionEffect(incoming.type, TransitionEffect.Role.INCOMING, effectPtsBase(clip), incoming.durationUs, incoming.easing))
        }
        val outgoing = layout.nextClip(clip)?.transitionIn ?: return emptyList()
        if (!TransitionEffect.affectsOutgoing(outgoing.type)) return emptyList()
        return listOf(TransitionEffect(outgoing.type, TransitionEffect.Role.OUTGOING, part.startUs, outgoing.durationUs, outgoing.easing))
    }

    /**
     * Volumen y fundidos del clip seguidos de la cadena de su pista (ADR-0018). En la pista
     * principal, una transición añade un fundido de audio de su misma duración (entrada en el clip
     * entrante, salida en el saliente) para que los dos sonidos se crucen en lugar de sumarse.
     */
    private fun audioProcessors(project: Project, track: Track, clip: Clip, layout: LaneLayout?, offsetUs: Long = 0): List<AudioProcessor> {
        val transitionIn = clip.transitionIn?.durationUs ?: 0L
        val transitionOut = layout?.nextClip(clip)?.transitionIn?.durationUs ?: 0L
        val envelope = GainEnvelope(
            volume = clip.volume,
            durationUs = clip.timelineDurationUs,
            fadeInUs = maxOf(clip.fadeInUs, transitionIn),
            fadeOutUs = maxOf(clip.fadeOutUs, transitionOut),
        )
        val mixer = track.mixer
        val ducking = mixer.ducking?.let { DuckingEnvelope.of(project, it) }?.takeIf { it.intervals.isNotEmpty() }
        val config = StripConfig(
            clipGain = envelope::gainAt,
            ducking = ducking?.let { d -> { clipUs: Long -> d.gainAt(clip.timelineStartUs + clipUs) } },
            eq = mixer.eq,
            compressor = mixer.compressor,
            // Margen antes del mezclador de Media3, que recorta la suma (ver [MIX_HEADROOM_DB]).
            faderGain = dbToGain(mixer.gainDb - MIX_HEADROOM_DB),
            pan = mixer.pan,
        )
        return listOf(StripProcessor(config, offsetUs))
    }

    /**
     * Bus maestro sobre la mezcla: devuelve el margen de [MIX_HEADROOM_DB], aplica la ganancia
     * maestra y el limitador.
     */
    private fun masterProcessors(project: Project): List<AudioProcessor> {
        if (!project.hasAudibleAudio) return emptyList()
        val master = project.master
        return listOf(MasterProcessor(master.gainDb + MIX_HEADROOM_DB, master.ceilingDb.takeIf { master.limiter }))
    }

    /**
     * El mezclador de Media3 suma en el formato de la primera entrada (PCM de 16 bits al decodificar)
     * y recorta lo que pasa de escala completa antes de los procesadores de la composición. Cada
     * clip sale de su cadena con este margen y el maestro lo devuelve antes del limitador: hasta
     * cuatro pistas a escala completa suman sin recortar (medido en el S23, ADR-0018).
     */
    private const val MIX_HEADROOM_DB = 12f

    private fun audioSequence(project: Project, track: Track, totalUs: Long): EditedMediaItemSequence {
        val builder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        var cursor = 0L
        for (clip in track.clips.sortedBy { it.timelineStartUs }) {
            if (clip.timelineStartUs > cursor) builder.addGap(clip.timelineStartUs - cursor)
            val media = project.mediaById(clip.mediaId) ?: throw CompilationException("Medio faltante: ${clip.mediaId}")
            val item = timedItem(media, clip)
                .setRemoveVideo(true)
                .setRemoveAudio(clip.volume.isZero)
                .setEffects(Effects(audioProcessors(project, track, clip, layout = null), emptyList()))
                .build()
            builder.addItem(item)
            cursor = clip.timelineEndUs
        }
        if (totalUs > cursor) builder.addGap(totalUs - cursor)
        return builder.build()
    }

    /**
     * Cadencia de cuadros, fondo (debajo de todo), imágenes con fusión y texto (encima de todo), sobre
     * la salida del compositor.
     */
    private fun compositionEffects(project: Project, streamEndsUs: List<Long>, videoSequenceCount: Int): List<Effect> = buildList {
        // Primero: lo que se descarta no se rellena ni se dibuja. Solo si algún clip puede entregar más
        // cuadros que el lienzo (frecuencia propia por velocidad); si no, la cadena queda como estaba.
        // Con la variante de solo limitador temprano (ver [CadenceStrategy.EARLY_ONLY]) el efecto sobra.
        if (FrameRates.needsCadence(project) && currentCadence().keepsCadenceEffect(project, videoSequenceCount)) {
            add(CadenceEffect(FrameGrid(project.canvas.frameRateNum, project.canvas.frameRateDen), streamEndsUs))
        }
        when (val background = project.background) {
            // Siempre se rellena: el codificador descarta el alfa sin mezclarlo, y un clip con
            // opacidad parcial sobre el negro por defecto saldría con su color entero (ADR-0016).
            is Background.Solid -> add(BackgroundFillEffect(background.color))
            is Background.Gradient -> add(BackgroundFillEffect(background.startColor, background.endColor, background.angleDegrees))
            is Background.Blur -> Unit
        }
        // Imágenes con fusión, de la pista inferior a la superior, encima de todo el video.
        project.tracks
            .filter { it.kind == TrackKind.VIDEO && !it.hidden }
            .flatMap { track -> track.clips.filter { it.blendMode != BlendMode.NORMAL } }
            .forEach { clip ->
                val media = project.mediaById(clip.mediaId) ?: throw CompilationException("Medio faltante: ${clip.mediaId}")
                add(BlendedImageEffect(media.uri, clip.blendMode, clip.transform, clip.timelineStartUs, clip.timelineEndUs))
            }
        val texts = project.tracks
            .filter { it.kind == TrackKind.TEXT && !it.hidden }
            .flatMap { track -> track.clips }
            .mapNotNull { clip -> clip.text?.let { TextLayer(clip.timelineStartUs, clip.timelineEndUs, it, clip.transform) } }
        if (texts.isNotEmpty()) add(OverlayEffect(listOf(TextLayerOverlay(texts))))
    }

    /**
     * Tiempo de presentación que Media3 entrega a los efectos para el primer cuadro del clip.
     * Las secuencias empiezan en cero y los huecos ocupan tiempo, así que coincide con el inicio
     * en la timeline. Lo verifica la prueba instrumentada de keyframes.
     */
    private fun effectPtsBase(clip: Clip): Long = clip.timelineStartUs

    /**
     * Final, en tiempo de línea de tiempo, de cada elemento de video de un carril: el tiempo con el que
     * llega a los efectos de la composición el último cuadro de cada flujo (ver [CadenceFilter]).
     */
    internal fun partEnds(segments: List<LaneSegment>): List<Long> =
        segments.filterIsInstance<LaneSegment.Part>().map { it.endUs }
}
