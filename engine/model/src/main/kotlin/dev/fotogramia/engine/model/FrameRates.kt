package dev.fotogramia.engine.model

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Frecuencia de cuadros del lienzo como fracción exacta, y la rejilla de tiempos que define
 * (control de cadencia, Fase 1 de fluidez). Toda la aritmética es entera para que 30000/1001 o
 * 60000/1001 no acumulen error: el cuadro n está en `n * 1e6 * den / num` microsegundos
 * redondeado una sola vez, no sumando una duración de cuadro redondeada.
 */
class FrameGrid(val num: Int, val den: Int) {

    init {
        require(num > 0 && den > 0) { "La frecuencia de cuadros debe ser positiva" }
    }

    val fps: Double get() = num.toDouble() / den

    /** Frecuencia entera más cercana, para APIs que no admiten fracciones (24000/1001 es 24). */
    val roundedFps: Int get() = ((num + den / 2) / den).coerceAtLeast(1)

    /** Duración nominal de un cuadro, redondeada a microsegundos. */
    val frameDurationUs: Long get() = timeUs(1)

    /** Tiempo del cuadro [slot] de la rejilla, en microsegundos, redondeado al más cercano. */
    fun timeUs(slot: Long): Long = (slot * US_PER_SECOND * den + num / 2) / num

    /**
     * Índice del cuadro de la rejilla al que pertenece [ptsUs] cuando se le suma [toleranceUs]: el
     * mayor `n` cuyo instante exacto (`n * den / num` segundos, sin el redondeo de [timeUs]) no pasa
     * de `ptsUs + toleranceUs`.
     */
    fun slotAt(ptsUs: Long, toleranceUs: Long = 0): Long =
        Math.floorDiv((ptsUs + toleranceUs) * num, US_PER_SECOND * den)

    override fun equals(other: Any?): Boolean = other is FrameGrid && other.num.toLong() * den == num.toLong() * other.den

    override fun hashCode(): Int = (num.toLong() * 1_000_003L / den).toInt()

    override fun toString(): String = "$num/$den"

    private companion object {
        const val US_PER_SECOND = 1_000_000L
    }
}

/** Fracción de cuadros por segundo detectada en un medio. */
data class MeasuredFrameRate(val num: Int, val den: Int) {
    val fps: Double get() = num.toDouble() / den
}

/**
 * Frecuencias de cuadros del proyecto: las que ofrece el editor, la detección en los medios, la
 * resolución del modo automático y la decisión de si el export necesita limitar cuadros.
 */
object FrameRates {

    /** Frecuencias que ofrece el editor (además del modo automático). */
    val PRESETS: List<Int> = listOf(24, 25, 30, 50, 60)

    /**
     * Holgura relativa que solo absorbe el error de punto flotante al comparar fracciones
     * equivalentes (60000/2002 frente a 30000/1001). No es un margen de tolerancia: cualquier
     * frecuencia realmente mayor que la del lienzo, por poco que sea, exige limitar cuadros.
     */
    private const val FLOAT_SLACK = 1e-9

    /** Un medio medido por encima de este valor es una medida errónea. */
    private const val MAX_MEASURED_FPS = 1000.0

    /** Estándares con denominador 1001 que se reconocen al medir. */
    private val STANDARD = listOf(
        MeasuredFrameRate(24000, 1001), MeasuredFrameRate(24, 1), MeasuredFrameRate(25, 1),
        MeasuredFrameRate(30000, 1001), MeasuredFrameRate(30, 1), MeasuredFrameRate(48, 1),
        MeasuredFrameRate(50, 1), MeasuredFrameRate(60000, 1001), MeasuredFrameRate(60, 1),
        MeasuredFrameRate(120000, 1001), MeasuredFrameRate(120, 1),
    )

    /**
     * Distancia relativa bajo la cual una medida se considera uno de los estándares. Debe ser menor
     * que la mitad de lo que separa 24 de 23,976 (0,1 %); los tiempos en microsegundos dan una
     * medida con error de millonésimas.
     */
    private const val STANDARD_TOLERANCE = 0.0004

    /**
     * Frecuencia de un medio a partir de los tiempos de presentación de sus muestras de video, en
     * cualquier orden (con cuadros B el orden de lectura no es el de presentación). Usa la mediana
     * de las diferencias entre tiempos consecutivos, que no se deja arrastrar por una muestra
     * suelta. `null` si hay menos de tres tiempos distintos.
     */
    fun measure(presentationTimesUs: List<Long>): MeasuredFrameRate? {
        val sorted = presentationTimesUs.distinct().sorted()
        if (sorted.size < 3) return null
        val deltas = sorted.zipWithNext { a, b -> b - a }.sorted()
        val median = if (deltas.size % 2 == 1) deltas[deltas.size / 2].toDouble() else (deltas[deltas.size / 2 - 1] + deltas[deltas.size / 2]) / 2.0
        if (median <= 0.0) return null
        return fromFps(1_000_000.0 / median)
    }

    /** Fracción para [fps]: un estándar si está a menos de 0,04 %, o la medida con centésimas. */
    fun fromFps(fps: Double): MeasuredFrameRate? {
        if (!fps.isFinite() || fps <= 0.0 || fps > MAX_MEASURED_FPS) return null
        STANDARD.firstOrNull { abs(it.fps - fps) / it.fps < STANDARD_TOLERANCE }?.let { return it }
        val hundredths = (fps * 100).roundToInt().coerceAtLeast(1)
        val divisor = gcd(hundredths, 100)
        return MeasuredFrameRate(hundredths / divisor, 100 / divisor)
    }

    /** Frecuencia de las [PRESETS] más cercana a [fps] en proporción (24 está más cerca de 25 que de 30). */
    fun nearestPreset(fps: Double): Int {
        require(fps > 0.0 && fps.isFinite()) { "La frecuencia debe ser positiva" }
        return PRESETS.minBy { abs(ln(it / fps)) }
    }

    /**
     * Frecuencia del modo automático: la del primer clip de video con medida conocida, empezando por
     * la pista principal y siguiendo el orden de la línea de tiempo, llevada al preset más cercano.
     * `null` si ningún video tiene medida: el lienzo se queda como está.
     */
    fun autoFor(project: Project): Int? = referenceVideo(project)?.let { nearestPreset(it.frameRate) }

    /** Primer medio de video con frecuencia conocida usado por un clip: el que manda en el modo automático. */
    fun referenceVideo(project: Project): MediaRef? {
        val ordered = project.tracks
            .filter { it.kind == TrackKind.VIDEO }
            .sortedBy { if (project.isMainTrack(it.id)) 0 else 1 }
            .flatMap { track -> track.clips.sortedBy { it.timelineStartUs } }
        for (clip in ordered) {
            val media = project.mediaById(clip.mediaId) ?: continue
            if (media.kind == MediaKind.VIDEO && media.frameRateKnown) return media
        }
        return null
    }

    /** Videos de frecuencia desconocida (importados antes de medirla) que algún clip usa. */
    fun unmeasuredVideos(project: Project): List<MediaRef> {
        val used = project.tracks.flatMapTo(HashSet()) { track -> track.clips.map { it.mediaId } }
        return project.media.filter { it.kind == MediaKind.VIDEO && !it.frameRateKnown && it.id in used }
    }

    /** Algún clip usa un video de frecuencia desconocida (importado antes de medirla). */
    fun hasUnmeasuredVideo(project: Project): Boolean = unmeasuredVideos(project).isNotEmpty()

    /**
     * Si el lienzo está en modo automático, lo lleva a la frecuencia de [autoFor]; en cualquier otro
     * caso devuelve [project] sin cambios. Lo ejecuta el historial tras cada edición.
     */
    fun follow(project: Project): Project {
        if (!project.canvas.frameRateAuto) return project
        val fps = autoFor(project) ?: return project
        val canvas = project.canvas
        if (canvas.frameRateNum == fps && canvas.frameRateDen == 1) return project
        return project.copy(canvas = canvas.copy(frameRateNum = fps, frameRateDen = 1))
    }

    /** Velocidad máxima que alcanza el clip, que multiplica la frecuencia con la que Media3 entrega cuadros. */
    fun maxSpeed(clip: Clip): Double = clip.speedRamp?.points?.maxOfOrNull { it.speed.toDouble() } ?: clip.speed

    /**
     * [deliveredFps] cuadros por segundo superan a los [canvasFps] del lienzo. Sin margen: un medio
     * de 30,01 en un lienzo de 30 o de 30 en uno de 29,97 también excede. Solo se perdona el error
     * de punto flotante de comparar fracciones equivalentes.
     */
    fun exceeds(deliveredFps: Double, canvasFps: Double): Boolean = deliveredFps > canvasFps * (1.0 + FLOAT_SLACK)

    /**
     * El export y la vista previa necesitan limitar cuadros a la rejilla del lienzo: algún clip de
     * video visible puede entregar más cuadros por segundo de los que fija el lienzo, por su
     * frecuencia propia multiplicada por su velocidad (comparación exacta, ver [exceeds]). Un medio
     * sin frecuencia medida (importado antes de medirla) se limita siempre: no se sabe si es de 24
     * o de 60, y el límite cumple el tope elegido sin reimportar; con una fuente que no pasa del
     * lienzo la rejilla deja pasar todos los cuadros ([dev.fotogramia.engine.timeline.CadenceFilter]).
     */
    fun needsCadence(project: Project): Boolean {
        val canvasFps = project.canvas.frameRateNum.toDouble() / project.canvas.frameRateDen
        for (track in project.tracks) {
            if (track.kind != TrackKind.VIDEO || track.hidden) continue
            for (clip in track.clips) {
                val media = project.mediaById(clip.mediaId) ?: continue
                if (media.kind != MediaKind.VIDEO) continue
                if (!media.frameRateKnown) return true
                if (exceeds(media.frameRate * maxSpeed(clip), canvasFps)) return true
            }
        }
        return false
    }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
}
