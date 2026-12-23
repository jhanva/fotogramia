package dev.fotogramia.engine.timeline

import android.content.Context
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.PassthroughShaderProgram
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.FrameGrid
import dev.fotogramia.engine.model.FrameRates
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TrackKind
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Decide qué cuadros pasan a una rejilla de cuadros fija y con qué tiempo de presentación (control de
 * cadencia). Un cuadro de entrada con tiempo `p` cae en el cuadro `n` de la rejilla, el mayor con
 * `tiempo(n) <= p + tolerancia`; solo el primero que llega a cada `n` sale, con el tiempo exacto
 * `tiempo(n)`, y los demás se descartan. Así:
 * - la salida nunca supera la frecuencia de la rejilla, por mucho que Media3 entregue (60 cuadros
 *   por segundo a velocidad 2,5 llegan a 150 por segundo);
 * - los tiempos de salida son los de la rejilla y no acumulan desvío, también con fracciones
 *   (30000/1001) y con fuentes de 59,65 cuadros por segundo;
 * - no hay retención de cuadros: no cambia la duración ni hace falta copiar texturas.
 *
 * La tolerancia es la mitad de la separación con el cuadro de entrada anterior, acotada entre un
 * dieciseisavo y la mitad de la duración de un cuadro de la rejilla, más un sesgo de un dieciseisavo
 * (ver `BIAS_DIVISOR`): con entrada densa se elige el
 * cuadro más cercano al instante de la rejilla (error de media separación de entrada) y con entrada
 * más lenta que la rejilla, el redondeo al cuadro más cercano. No limita hacia arriba: una fuente
 * más lenta que la rejilla sale a su propia frecuencia, con huecos, sin duplicar cuadros.
 *
 * Cierre de flujo ([streamEndsUs], solo en la vista previa): el reproductor de Media3 da por terminado
 * un flujo de entrada (un elemento de la secuencia) cuando sale un cuadro con tiempo igual o mayor que
 * el del último cuadro que le entró (`PlaybackVideoGraphWrapper`), y no libera el decodificador de ese
 * elemento hasta que lo da por terminado. Con la rejilla, el último cuadro de entrada de un corte se
 * descarta casi siempre y el último de salida queda unos 27 ms antes (cuatro quintos de cuadro a 2,5x
 * sobre 60 a 30): el flujo nunca termina y la reproducción se detiene al llegar al tercer elemento. Por
 * eso el cuadro de entrada que cierra un flujo (el que queda a menos de una separación y media de su
 * final) sale siempre y con un tiempo no menor que el suyo; ocupa su casilla si estaba libre y si no es
 * un cuadro de más, a menos de un cuadro de la rejilla del anterior. El export no los pasa: no tiene ese
 * reproductor y sus tiempos son exactamente los de la rejilla.
 *
 * No es seguro entre hilos por sí mismo; [CadenceEffect] lo sincroniza.
 */
class CadenceFilter(val grid: FrameGrid, streamEndsUs: List<Long> = emptyList()) {

    /** Final, en tiempo de línea de tiempo, de cada flujo de entrada; ordenado y sin repetidos. */
    private val streamEnds: LongArray = streamEndsUs.distinct().sorted().toLongArray()
    private var lastSlot = NO_SLOT
    private var lastInputUs = NO_TIME
    private var lastOutputUs = NO_TIME

    /** Tiempo de salida del cuadro que llega con [presentationTimeUs], o `null` si se descarta. */
    fun admit(presentationTimeUs: Long): Long? {
        val gapUs = if (lastInputUs == NO_TIME) NO_TIME else presentationTimeUs - lastInputUs
        lastInputUs = presentationTimeUs
        val closesStream = closesStream(presentationTimeUs, gapUs)
        val slot = grid.slotAt(presentationTimeUs, toleranceUs(gapUs) + grid.frameDurationUs / BIAS_DIVISOR)
        val isNewSlot = slot > lastSlot
        if (!isNewSlot && !closesStream) return null
        var outputUs = if (isNewSlot) grid.timeUs(slot) else presentationTimeUs
        if (isNewSlot) lastSlot = slot
        if (closesStream) outputUs = maxOf(outputUs, presentationTimeUs)
        // Estrictamente creciente: los tiempos de salida no se repiten ni retroceden.
        outputUs = maxOf(outputUs, lastOutputUs + 1)
        lastOutputUs = outputUs
        return outputUs
    }

    /** Olvida el estado: tras un salto de la reproducción o al recargar, el siguiente cuadro siempre sale. */
    fun reset() {
        lastSlot = NO_SLOT
        lastInputUs = NO_TIME
        lastOutputUs = NO_TIME
    }

    /**
     * El cuadro que llega con [presentationTimeUs] es el último de su flujo si el siguiente, a una
     * separación de entrada de distancia, caería en el final del flujo o después. Se acepta una
     * separación y media: una rampa de velocidad que frena alarga la separación y no debe dejar un
     * flujo sin cierre; por exceso solo sale algún cuadro de más.
     */
    private fun closesStream(presentationTimeUs: Long, gapUs: Long): Boolean {
        if (streamEnds.isEmpty()) return false
        val found = java.util.Arrays.binarySearch(streamEnds, presentationTimeUs)
        val next = if (found >= 0) found + 1 else -found - 1
        if (next >= streamEnds.size) return false
        val gap = if (gapUs > 0) gapUs else grid.frameDurationUs
        return (streamEnds[next] - presentationTimeUs) * 2 <= gap * 3
    }

    private fun toleranceUs(gapUs: Long): Long {
        val frameUs = grid.frameDurationUs
        val minimum = frameUs / 16
        if (gapUs <= 0) return minimum
        return (gapUs / 2).coerceIn(minimum, frameUs / 2)
    }

    private companion object {
        /**
         * Sesgo a favor de aceptar: una fuente a la misma frecuencia que la rejilla y fuera de fase por
         * medio cuadro dejaría cada instante justo en el borde de una casilla y unos microsegundos de
         * ruido bastarían para duplicar y perder cuadros al azar. Con el sesgo el borde queda a un
         * dieciseisavo de cuadro de cualquier cuadro de entrada habitual.
         */
        const val BIAS_DIVISOR = 16L
        const val NO_SLOT = -1L
        const val NO_TIME = Long.MIN_VALUE
    }
}

/**
 * Dónde se limitan los cuadros de la vista previa a la frecuencia del lienzo. Solo cambia la vista
 * previa: el export siempre usa [EFFECT] (verificado, no se toca).
 *
 * Con una fuente que entrega más cuadros que el lienzo (60 cuadros a 2,5x entregan 150 por segundo a un
 * lienzo de 30), [EFFECT] deja pasar todos hasta el final de la composición: cada cuadro, también los
 * que luego se descartan, cruza la cadena de efectos del clip (escala de 4K al lienzo, color, capas)
 * antes de llegar a [CadenceEffect]. Media3 1.11.1 trae un limitador más temprano:
 * `EditedMediaItem.Builder.setFrameRate` en un elemento de video hace que el renderizador de la
 * secuencia (`SequenceRenderersFactory.TargetFrameRateHelper`) marque como "solo decodificar" los
 * cuadros de entrada del decodificador cuyo tiempo es menor que el esperado (desde Android 14, y solo
 * sin cuadros B) y omita a la salida los que lleguen antes de tiempo. Los tiempos que ve ya incluyen la
 * velocidad del clip (`SpeedChangingMediaSource` los reescribe antes), así que el valor es la
 * frecuencia del lienzo y no depende de la velocidad ni de las rampas.
 *
 * Cada variante es una hipótesis medible en el dispositivo (ver `docs` de la comparación A/B); el valor
 * por defecto es [EFFECT], el comportamiento verificado.
 */
enum class CadenceStrategy(val id: String) {
    /** Solo [CadenceEffect] sobre la salida de la composición. Comportamiento actual. */
    EFFECT("effect"),

    /** Limitador temprano de Media3 en cada elemento y [CadenceEffect] como rejilla exacta y cierre de flujo. */
    EARLY_AND_EFFECT("early+effect"),

    /**
     * Solo el limitador temprano. Sin [CadenceEffect] no hay retiempo ni cierre de flujo propio: solo se
     * quita el efecto con una secuencia de video, un lienzo de frecuencia entera (el limitador de Media3
     * solo admite enteros) y decimación exacta en todos los clips que pasan del lienzo; en otro caso se
     * comporta como [EARLY_AND_EFFECT].
     */
    EARLY_ONLY("early"),
    ;

    val usesEarlyLimiter: Boolean get() = this != EFFECT

    companion object {
        /** Propiedad de la JVM que elige la variante en la vista previa; sin ella, [EFFECT]. */
        const val PROPERTY = "fotogramia.preview.cadence"

        val DEFAULT = EFFECT

        /** Variante de un identificador (`effect`, `early+effect`, `early`); desconocido o vacío da [DEFAULT]. */
        fun parse(value: String?): CadenceStrategy {
            val wanted = value?.trim().orEmpty()
            return values().firstOrNull { it.id.equals(wanted, ignoreCase = true) } ?: DEFAULT
        }

        /** Variante pedida con [PROPERTY]. */
        fun configured(): CadenceStrategy = parse(System.getProperty(PROPERTY))
    }
}

/**
 * Frecuencia entera que se pide al limitador temprano de Media3 para [clip], o `null` si no se limita.
 *
 * Solo se limita cuando el clip entrega exactamente `N` cuadros por cada cuadro del lienzo, con `N` de
 * 2 en adelante (60 cuadros a 2,5x en un lienzo de 30 entregan 150 por segundo: `N` = 5). El limitador
 * de Media3 lleva su propia cuenta de tiempos esperados, a la entrada y a la salida del decodificador,
 * y con una relación no entera ambas cuentas se desfasan y pierde cuadros que ya había aceptado (en el
 * modelo, 50 cuadros a 2,5x en un lienzo de 30 pierden uno de cada diez y dejan pausas de 100 ms);
 * [CadenceFilter] elige el cuadro más cercano de cada casilla y no tiene ese problema. Tampoco se
 * limita con una rampa de velocidad (la relación cambia a lo largo del clip) ni con un medio de
 * frecuencia desconocida (no se sabe `N`).
 */
internal fun CadenceStrategy.earlyFrameRate(project: Project, clip: Clip): Int? {
    if (!usesEarlyLimiter) return null
    val media = project.mediaById(clip.mediaId) ?: return null
    if (media.kind != MediaKind.VIDEO || !media.frameRateKnown || clip.speedRamp != null) return null
    val grid = FrameGrid(project.canvas.frameRateNum, project.canvas.frameRateDen)
    val ratio = media.frameRate * clip.speed / grid.fps
    val whole = ratio.roundToInt()
    if (whole < 2 || abs(ratio - whole) > whole * EXACT_DECIMATION_TOLERANCE) return null
    return grid.roundedFps
}

/** Distancia relativa a un entero bajo la cual la relación de cuadros se toma por exacta (59,94 a 2,5x sobre 30 es 4,995). */
private const val EXACT_DECIMATION_TOLERANCE = 0.01

/**
 * Si la composición lleva [CadenceEffect] con esta estrategia. Siempre, salvo con
 * [CadenceStrategy.EARLY_ONLY] cuando el limitador temprano basta: una sola secuencia de video, rejilla
 * de frecuencia entera y todo clip que pasa del lienzo con decimación exacta (ver [earlyFrameRate]).
 */
internal fun CadenceStrategy.keepsCadenceEffect(project: Project, videoSequenceCount: Int): Boolean {
    if (this != CadenceStrategy.EARLY_ONLY) return true
    val grid = FrameGrid(project.canvas.frameRateNum, project.canvas.frameRateDen)
    if (videoSequenceCount != 1 || grid.num % grid.den != 0) return true
    val canvasFps = grid.fps
    return project.tracks.any { track ->
        track.kind == TrackKind.VIDEO && !track.hidden && track.clips.any { clip ->
            val media = project.mediaById(clip.mediaId)
            media != null && media.kind == MediaKind.VIDEO &&
                (!media.frameRateKnown || FrameRates.exceeds(media.frameRate * FrameRates.maxSpeed(clip), canvasFps)) &&
                earlyFrameRate(project, clip) == null
        }
    }
}

/**
 * Efecto de composición que limita los cuadros a la rejilla del lienzo (ver [CadenceFilter]). El
 * estado de la decisión vive en el efecto y no en cada programa: Media3 puede crear un programa
 * nuevo por cada elemento de la secuencia, pero los tiempos de presentación siguen siendo los de
 * la composición y la rejilla debe continuar entre ellos.
 */
@UnstableApi
class CadenceEffect(val grid: FrameGrid, val streamEndsUs: List<Long> = emptyList()) : GlEffect {

    private val filter = CadenceFilter(grid, streamEndsUs)

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = newProgram()

    /** Programa nuevo sobre el estado compartido del efecto; no necesita contexto ni GL. */
    internal fun newProgram(): CadenceShaderProgram = CadenceShaderProgram(filter)

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false

    /**
     * Olvida la rejilla recorrida. Hay que llamarlo antes de entregar la misma composición a otro
     * reproductor: su programa es nuevo y no recibe `flush`, así que tras saltar hacia atrás todos los
     * cuadros caerían en casillas ya usadas y el visor no llegaría a mostrar ninguno.
     */
    fun reset() = synchronized(filter) { filter.reset() }
}

/**
 * Programa de paso: descarta los cuadros que [filter] rechaza y reescribe el tiempo de los demás.
 * No toca la textura, igual que el programa de descarte simple de Media3.
 */
@UnstableApi
class CadenceShaderProgram internal constructor(private val filter: CadenceFilter) : PassthroughShaderProgram() {

    private var outputTimeUs = 0L

    override fun setOutputListener(outputListener: GlShaderProgram.OutputListener) {
        super.setOutputListener(
            object : GlShaderProgram.OutputListener {
                override fun onOutputFrameAvailable(textureInfo: GlTextureInfo, presentationTimeUs: Long) {
                    outputListener.onOutputFrameAvailable(textureInfo, outputTimeUs)
                }

                override fun onCurrentOutputStreamEnded() {
                    outputListener.onCurrentOutputStreamEnded()
                }
            },
        )
    }

    override fun queueInputFrame(glObjectsProvider: GlObjectsProvider, inputTexture: GlTextureInfo, presentationTimeUs: Long) {
        val output = synchronized(filter) { filter.admit(presentationTimeUs) }
        if (output == null) {
            getInputListener().onInputFrameProcessed(inputTexture)
            getInputListener().onReadyToAcceptInputFrame()
            return
        }
        outputTimeUs = output
        super.queueInputFrame(glObjectsProvider, inputTexture, presentationTimeUs)
    }

    override fun flush() {
        synchronized(filter) { filter.reset() }
        super.flush()
    }
}
