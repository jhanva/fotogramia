package dev.fotogramia.feature.export

import java.util.Locale
import kotlin.math.abs

/** Cadencia de los cuadros del video exportado frente a la frecuencia pedida. */
data class CadenceReport(
    val frames: Int,
    val targetFps: Double,
    val effectiveFps: Double,
    /** Intervalos de más de 1,5 cuadros: cuadros perdidos o repartidos a destiempo. */
    val gaps: Int,
    /** Intervalos de menos de medio cuadro: cuadros amontonados. */
    val shortIntervals: Int,
    /** Mayor desvío de un intervalo respecto del periodo, en fracción del periodo. */
    val maxDeviation: Double,
) {
    val constant: Boolean
        get() = gaps == 0 && shortIntervals == 0 && abs(effectiveFps / targetFps - 1.0) <= ExportValidator.RATE_TOLERANCE
}

/** Desfase entre el audio y el video del archivo exportado. */
data class SyncReport(
    /** Primer cuadro de audio menos primer cuadro de video, en microsegundos. */
    val startOffsetUs: Long,
    /** Final del audio menos final del video, en microsegundos. */
    val endDifferenceUs: Long,
    val toleranceUs: Long,
    val audioMissing: Boolean,
    /**
     * Cola de más que se admite al final del audio: el codificador emite su retardo declarado tras
     * la última muestra de entrada. Solo cuenta cuando el audio acaba después del video.
     */
    val endTailAllowanceUs: Long = 0,
) {
    val inSync: Boolean
        get() = !audioMissing &&
            abs(startOffsetUs) <= toleranceUs &&
            endDifferenceUs >= -toleranceUs &&
            endDifferenceUs <= toleranceUs + endTailAllowanceUs
}

/** Resultado de revisar un archivo exportado; nunca impide guardarlo, solo informa. */
data class ExportValidation(val cadence: CadenceReport?, val sync: SyncReport?) {
    val ok: Boolean get() = (cadence?.constant ?: true) && (sync?.inSync ?: true)

    /** Una línea por comprobación, para mostrar tras exportar. */
    fun lines(): List<String> = buildList {
        cadence?.let { c ->
            val fps = String.format(Locale.ROOT, "%.2f", c.effectiveFps)
            val target = String.format(Locale.ROOT, "%.2f", c.targetFps)
            add(
                if (c.constant) {
                    "Cadencia constante: $fps fps (pedidos $target)"
                } else {
                    "Cadencia irregular: $fps fps medidos, $target pedidos, ${c.gaps} saltos y ${c.shortIntervals} cuadros amontonados"
                },
            )
        }
        sync?.let { s ->
            add(
                when {
                    s.audioMissing -> "Falta la pista de audio en el archivo"
                    s.inSync -> "Audio y video sincronizados (${s.startOffsetUs / 1000} ms al inicio, ${s.endDifferenceUs / 1000} ms al final)"
                    else -> "Audio desfasado: ${s.startOffsetUs / 1000} ms al inicio y ${s.endDifferenceUs / 1000} ms al final"
                },
            )
        }
    }
}

/**
 * Criterios de validación sobre los tiempos de las muestras de un MP4, sin dependencias de Android.
 *
 * - Cadencia: la frecuencia efectiva debe estar a menos de un 1 % de la pedida y ningún intervalo
 *   puede pasar de 1,5 cuadros ni bajar de 0,5 (un cuadro perdido da 2 cuadros; uno repetido, 0).
 * - Sincronía: el criterio de la Fase 0 (ROADMAP, PoC 3) es un desfase menor a un cuadro. Como el
 *   audio AAC avanza de 1024 muestras en 1024 (21,3 ms a 48 kHz), la tolerancia no baja de un
 *   cuadro de audio: no se puede alinear con más finura de la que tiene el formato.
 * - Tiempos efectivos: solo cuenta lo que se presenta. Las muestras con tiempo negativo no se
 *   presentan (video) o son cebado del codificador (audio, hasta el retardo declarado por el
 *   formato). Un adelanto del audio mayor que el retardo declarado, o un cebado que el formato no
 *   declara, sí se informa como desfase.
 */
object ExportValidator {

    const val RATE_TOLERANCE = 0.01
    const val GAP_FACTOR = 1.5
    const val SHORT_FACTOR = 0.5
    const val AAC_SAMPLES_PER_FRAME = 1024
    const val DEFAULT_AUDIO_SAMPLE_RATE = 48_000

    /**
     * Cuadros de video que se presentan: los de tiempo no negativo. Un MP4 con B-frames o con lista
     * de edición puede traer cuadros previos al origen que se decodifican y no se muestran. Si todos
     * son negativos se devuelven tal cual para no vaciar la pista.
     */
    internal fun presented(videoPtsUs: List<Long>): List<Long> =
        videoPtsUs.filter { it >= 0 }.ifEmpty { videoPtsUs }

    /** `null` si hay menos de dos cuadros: no hay intervalos que medir. */
    fun cadence(videoPtsUs: List<Long>, targetFps: Double): CadenceReport? {
        val presented = presented(videoPtsUs)
        if (presented.size < 2 || targetFps <= 0.0) return null
        val sorted = presented.sorted()
        val period = 1_000_000.0 / targetFps
        var gaps = 0
        var shorts = 0
        var maxDeviation = 0.0
        for (i in 1 until sorted.size) {
            val delta = (sorted[i] - sorted[i - 1]).toDouble()
            if (delta > period * GAP_FACTOR) gaps++
            if (delta < period * SHORT_FACTOR) shorts++
            maxDeviation = maxOf(maxDeviation, abs(delta - period) / period)
        }
        val spanSeconds = (sorted.last() - sorted.first()) / 1_000_000.0
        val effective = if (spanSeconds > 0) (sorted.size - 1) / spanSeconds else 0.0
        return CadenceReport(sorted.size, targetFps, effective, gaps, shorts, maxDeviation)
    }

    /**
     * Compara el inicio y el final del audio con los del video, con tiempos efectivos de presentación.
     *
     * - Video: el inicio es el primer cuadro presentado; el final suma un periodo al último.
     * - Audio, inicio: un primer tiempo negativo es cebado hasta [audioDelayUs] (el retardo que declara
     *   el formato); el audio empieza entonces en 0. Si adelanta más que el retardo, la diferencia
     *   se informa; un primer tiempo positivo se informa entero.
     * - Audio, final: último tiempo más la duración de un cuadro de audio ([audioSampleRate] en Hz),
     *   menos el relleno declarado [audioPaddingUs]. El codificador emite además su retardo tras la
     *   última muestra de entrada, por lo que un audio más largo se admite hasta la tolerancia más
     *   [audioDelayUs]; uno más corto, solo hasta la tolerancia.
     *
     * Con [expectAudio] y sin muestras de audio informa la falta. `null` si no se espera audio ni
     * lo hay, o si no hay cuadros de video.
     */
    fun sync(
        videoPtsUs: List<Long>,
        audioPtsUs: List<Long>,
        expectAudio: Boolean,
        targetFps: Double,
        audioSampleRate: Int = DEFAULT_AUDIO_SAMPLE_RATE,
        audioDelayUs: Long = 0,
        audioPaddingUs: Long = 0,
    ): SyncReport? {
        if (videoPtsUs.isEmpty() || targetFps <= 0.0) return null
        val periodUs = (1_000_000.0 / targetFps).toLong()
        val audioFrameUs = 1_000_000L * AAC_SAMPLES_PER_FRAME / audioSampleRate.coerceAtLeast(1)
        val tolerance = maxOf(periodUs, audioFrameUs)
        if (audioPtsUs.isEmpty()) {
            return if (expectAudio) SyncReport(0, 0, tolerance, audioMissing = true) else null
        }
        val delayUs = audioDelayUs.coerceAtLeast(0)
        val presentedVideo = presented(videoPtsUs)
        val videoStart = presentedVideo.min()
        val videoEnd = presentedVideo.max() + periodUs
        val firstAudio = audioPtsUs.min()
        val lastAudio = audioPtsUs.max()
        val audioStart = if (firstAudio < 0) minOf(0L, firstAudio + delayUs) else firstAudio
        val audioEnd = lastAudio + audioFrameUs - audioPaddingUs.coerceAtLeast(0)
        return SyncReport(
            startOffsetUs = audioStart - videoStart,
            endDifferenceUs = audioEnd - videoEnd,
            toleranceUs = tolerance,
            audioMissing = false,
            endTailAllowanceUs = delayUs,
        )
    }

    fun validate(
        videoPtsUs: List<Long>,
        audioPtsUs: List<Long>,
        expectAudio: Boolean,
        targetFps: Double,
        audioSampleRate: Int = DEFAULT_AUDIO_SAMPLE_RATE,
        audioDelayUs: Long = 0,
        audioPaddingUs: Long = 0,
    ): ExportValidation = ExportValidation(
        cadence = cadence(videoPtsUs, targetFps),
        sync = sync(videoPtsUs, audioPtsUs, expectAudio, targetFps, audioSampleRate, audioDelayUs, audioPaddingUs),
    )
}
