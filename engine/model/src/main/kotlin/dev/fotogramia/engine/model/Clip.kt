package dev.fotogramia.engine.model

import kotlinx.serialization.Serializable

/**
 * Segmento de un medio colocado en la timeline.
 *
 * [sourceStartUs] y [sourceDurationUs] están en tiempo de fuente; [timelineStartUs] en tiempo
 * de proyecto. La velocidad ([speed] o la curva [speedRamp]) relaciona ambos tiempos a través de
 * [speedMap] (ADR-0015).
 */
@Serializable
data class Clip(
    val id: String,
    val mediaId: String,
    val timelineStartUs: Long,
    val sourceStartUs: Long,
    val sourceDurationUs: Long,
    val speed: Double = 1.0,
    /** Ganancia lineal animable (0 a [MAX_VOLUME]); keyframes en tiempo relativo del clip (ADR-0018). */
    val volume: AnimatedValue = AnimatedValue.of(1f),
    val effects: List<EffectInstance> = emptyList(),
    /** Transición con el clip anterior de la misma pista; exige solapamiento real. */
    val transitionIn: Transition? = null,
    val transform: ClipTransform = ClipTransform.IDENTITY,
    /** Fundidos de audio de entrada y salida, en tiempo de proyecto. */
    val fadeInUs: Long = 0,
    val fadeOutUs: Long = 0,
    /** Solo en pistas de texto, que no usan medio ([mediaId] vacío). */
    val text: TextSpec? = null,
    /** Máscara geométrica y clave de color; solo en pistas de video (ADR-0014). */
    val mask: ClipMask? = null,
    val key: ClipKey? = null,
    /** Recorte de la persona con IA; solo en pistas de video (ADR-0022). */
    val person: PersonMatte? = null,
    /** Curva de velocidad; si existe, sustituye a [speed] (ADR-0015). */
    val speedRamp: SpeedRamp? = null,
    /** Conservar el tono del audio al cambiar la velocidad. */
    val keepPitch: Boolean = true,
    /** Fusión con lo de debajo; solo imágenes en pistas libres (ADR-0017). */
    val blendMode: BlendMode = BlendMode.NORMAL,
    /** Reproducir el tramo al revés, desde un proxy invertido del medio. */
    val reversed: Boolean = false,
    /** Clip de video al que sigue este clip de una pista libre (ADR-0024). */
    val anchor: ClipAnchor? = null,
) {
    init {
        require(timelineStartUs >= 0) { "El clip no puede empezar antes de cero" }
        require(sourceStartUs >= 0) { "El inicio en la fuente no puede ser negativo" }
        require(sourceDurationUs > 0) { "La duración en la fuente debe ser positiva" }
        require(speed > 0.0 && speed.isFinite()) { "La velocidad debe ser positiva" }
        require(speed in SpeedRamp.MIN_SPEED.toDouble()..SpeedRamp.MAX_SPEED.toDouble()) { "Velocidad fuera de rango" }
        require(volume.inRange(0f, MAX_VOLUME)) { "Volumen fuera de rango" }
        require(fadeInUs >= 0 && fadeOutUs >= 0) { "Los fundidos no pueden ser negativos" }
    }

    /** Relación entre tiempo de clip y de fuente; se calcula una vez por instancia. */
    val speedMap: SpeedMap by lazy { SpeedMap(sourceDurationUs, speed, speedRamp) }

    /** `true` si el clip no cambia la velocidad. */
    val isNormalSpeed: Boolean get() = speedRamp == null && speed == 1.0

    val timelineDurationUs: Long
        get() = if (isNormalSpeed) sourceDurationUs else speedMap.timelineDurationUs

    val timelineEndUs: Long
        get() = timelineStartUs + timelineDurationUs

    val sourceEndUs: Long
        get() = sourceStartUs + sourceDurationUs

    fun containsProjectTime(projectUs: Long): Boolean = projectUs in timelineStartUs until timelineEndUs

    /** Tiempo de proyecto a tiempo relativo del clip. */
    fun toClipTime(projectUs: Long): Long = projectUs - timelineStartUs

    /** Tiempo de proyecto a tiempo de fuente, aplicando la velocidad y la reversa. */
    fun toSourceTime(projectUs: Long): Long = sourceAtOffset(sourceOffsetAt(toClipTime(projectUs)))

    /** Desplazamiento de fuente, en orden de reproducción, que se ve en el tiempo de clip [clipUs]. */
    fun sourceOffsetAt(clipUs: Long): Long =
        if (isNormalSpeed) clipUs.coerceIn(0, sourceDurationUs) else speedMap.sourceOffsetAt(clipUs)

    /** Tiempo de fuente del medio para un desplazamiento en orden de reproducción. */
    fun sourceAtOffset(offsetUs: Long): Long = if (reversed) sourceEndUs - offsetUs else sourceStartUs + offsetUs

    /** Aplica [transform] a toda la animación del clip: transformación, efectos y volumen (ADR-0017 y 0018). */
    fun mapAnimation(transform: (AnimatedValue) -> AnimatedValue): Clip =
        copy(
            transform = this.transform.mapAnimated(transform),
            effects = effects.map { it.mapAnimated(transform) },
            volume = transform(volume),
        )

    /** Corre toda la animación [deltaUs] en tiempo de clip. */
    fun animationShifted(deltaUs: Long): Clip {
        if (deltaUs == 0L) return this
        val shifted = mapAnimation { it.shifted(deltaUs) }
        // El karaoke también va en tiempo de clip; las palabras que quedan antes de cero se descartan.
        val spec = text ?: return shifted
        val karaoke = spec.karaoke ?: return shifted
        val words = karaoke.words.mapNotNull { w ->
            if (w.endUs + deltaUs < 0) null else w.copy(startUs = maxOf(0, w.startUs + deltaUs), endUs = w.endUs + deltaUs)
        }
        return shifted.copy(text = spec.copy(karaoke = karaoke.copy(words = words)))
    }

    /** Tiempos de clip con keyframe en la transformación, algún efecto o el volumen, ordenados. */
    val keyframeTimes: List<Long>
        get() = (
            transform.keyframeTimes +
                effects.flatMap { e -> e.params.values.flatMap { v -> v.keyframes.map { it.timeUs } } } +
                volume.keyframes.map { it.timeUs }
            )
            .distinct().sorted()

    /**
     * Tiempo de proyecto en que este clip muestra el instante de fuente [sourceUs]. Fuera del tramo
     * se extrapola con la velocidad del extremo más cercano, como si el clip siguiera.
     */
    fun projectTimeOfSource(sourceUs: Long): Long {
        val offset = if (reversed) sourceEndUs - sourceUs else sourceUs - sourceStartUs
        val clipUs = when {
            offset < 0 -> offset / edgeSpeed(atStart = true)
            offset > sourceDurationUs -> timelineDurationUs + (offset - sourceDurationUs) / edgeSpeed(atStart = false)
            isNormalSpeed -> offset.toDouble()
            else -> speedMap.clipTimeAt(offset).toDouble()
        }
        return timelineStartUs + Math.round(clipUs)
    }

    private fun edgeSpeed(atStart: Boolean): Double = when {
        speedRamp != null -> speedMap.speedAtSource(if (atStart) 0 else sourceDurationUs - 1).toDouble()
        else -> speed
    }

    companion object {
        /** Volumen máximo: el doble del original (+6 dB). */
        const val MAX_VOLUME = 2f
    }
}

/**
 * Ancla de un clip de una pista libre a un clip de video del mismo medio (ADR-0024): el instante de
 * fuente con que empieza el clip anclado suena [offsetUs] después del momento en que el clip
 * [clipId] lo muestra. Cuando el clip ancla se mueve, el anclado lo acompaña.
 */
@Serializable
data class ClipAnchor(val clipId: String, val offsetUs: Long = 0)

/**
 * Catálogo de transiciones (ADR-0014). Los nombres son el valor serializado: no se renombran.
 * En cortinillas, empujes y deslizamientos la dirección es el lado por el que entra el clip
 * nuevo: `WIPE_LEFT` lo descubre de izquierda a derecha y `PUSH_UP` lo trae desde arriba.
 */
@Serializable
enum class TransitionType {
    CROSSFADE, DIP_BLACK, DIP_WHITE,
    WIPE_LEFT, WIPE_RIGHT, WIPE_UP, WIPE_DOWN, IRIS, CLOCK, BLINDS,
    PUSH_LEFT, PUSH_RIGHT, PUSH_UP, PUSH_DOWN,
    SLIDE_LEFT, SLIDE_RIGHT, SLIDE_UP, SLIDE_DOWN,
    ZOOM_IN, ZOOM_OUT,
    PIXELATE,
}

/** Categorías del panel de transiciones, en orden de presentación. */
enum class TransitionCategory(val types: List<TransitionType>) {
    BASIC(listOf(TransitionType.CROSSFADE, TransitionType.DIP_BLACK, TransitionType.DIP_WHITE)),
    WIPE(
        listOf(
            TransitionType.WIPE_LEFT, TransitionType.WIPE_RIGHT, TransitionType.WIPE_UP, TransitionType.WIPE_DOWN,
            TransitionType.IRIS, TransitionType.CLOCK, TransitionType.BLINDS,
        ),
    ),
    MOTION(
        listOf(
            TransitionType.PUSH_LEFT, TransitionType.PUSH_RIGHT, TransitionType.PUSH_UP, TransitionType.PUSH_DOWN,
            TransitionType.SLIDE_LEFT, TransitionType.SLIDE_RIGHT, TransitionType.SLIDE_UP, TransitionType.SLIDE_DOWN,
        ),
    ),
    EFFECT(listOf(TransitionType.ZOOM_IN, TransitionType.ZOOM_OUT, TransitionType.PIXELATE)),
    ;

    companion object {
        fun of(type: TransitionType): TransitionCategory = entries.first { type in it.types }
    }
}

@Serializable
data class Transition(
    val type: TransitionType,
    val durationUs: Long,
    val easing: Interpolation = Interpolation.Linear,
) {
    init {
        require(durationUs > 0) { "La transición debe durar más de cero" }
    }
}

/**
 * Efecto aplicado a un clip (ADR-0017). Los parámetros pueden animarse con keyframes en tiempo de
 * clip. [resource] es la URI del archivo que usa el efecto (la tabla de una LUT); vacío si no usa.
 */
@Serializable
data class EffectInstance(
    val effectId: String,
    val params: Map<String, AnimatedValue> = emptyMap(),
    val resource: String = "",
) {
    fun mapAnimated(transform: (AnimatedValue) -> AnimatedValue): EffectInstance =
        copy(params = params.mapValues { (_, value) -> transform(value) })
}
