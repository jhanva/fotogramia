package dev.fotogramia.feature.export

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class ExportValidatorTest {

    /** Tiempos de [count] cuadros a [fps], con un desvío fijo en los pares para simular el redondeo del MP4. */
    private fun regular(count: Int, fps: Double, startUs: Long = 0): List<Long> =
        List(count) { startUs + Math.round(it * 1_000_000.0 / fps) }

    @Test
    fun `una cadencia regular a 30 fps es constante`() {
        val report = ExportValidator.cadence(regular(300, 30.0), 30.0)!!
        assertThat(report.constant).isTrue()
        assertThat(report.effectiveFps).isWithin(0.01).of(30.0)
        assertThat(report.gaps).isEqualTo(0)
        assertThat(report.shortIntervals).isEqualTo(0)
    }

    @Test
    fun `29,97 y 59,94 se miden contra su frecuencia exacta`() {
        assertThat(ExportValidator.cadence(regular(300, 30000.0 / 1001), 30000.0 / 1001)!!.constant).isTrue()
        assertThat(ExportValidator.cadence(regular(600, 60000.0 / 1001), 60000.0 / 1001)!!.constant).isTrue()
    }

    @Test
    fun `un cuadro perdido se detecta como salto`() {
        val times = regular(100, 30.0).toMutableList().also { it.removeAt(50) }
        val report = ExportValidator.cadence(times, 30.0)!!
        assertThat(report.gaps).isEqualTo(1)
        assertThat(report.constant).isFalse()
        assertThat(report.maxDeviation).isWithin(0.01).of(1.0)
    }

    @Test
    fun `un cuadro pegado al anterior se detecta como amontonado`() {
        val times = (regular(100, 30.0) + (50 * 1_000_000L / 30 + 2_000)).sorted()
        val report = ExportValidator.cadence(times, 30.0)!!
        assertThat(report.shortIntervals).isAtLeast(1)
        assertThat(report.constant).isFalse()
    }

    @Test
    fun `exportar a 30 cuando se pidieron 60 no es constante a la frecuencia pedida`() {
        val report = ExportValidator.cadence(regular(300, 30.0), 60.0)!!
        assertThat(report.effectiveFps).isWithin(0.01).of(30.0)
        assertThat(report.constant).isFalse()
        assertThat(ExportValidation(report, null).ok).isFalse()
        assertThat(ExportValidation(report, null).lines().single()).contains("Cadencia irregular")
    }

    @Test
    fun `el orden de decodificación con B-frames no altera la cadencia`() {
        val sorted = regular(60, 30.0)
        // Orden de decodificación típico: I P B B con tiempos de presentación desordenados.
        val shuffled = sorted.chunked(3).flatMap { it.reversed() }
        assertThat(ExportValidator.cadence(shuffled, 30.0)!!.constant).isTrue()
    }

    @Test
    fun `con menos de dos cuadros no hay cadencia que medir`() {
        assertThat(ExportValidator.cadence(emptyList(), 30.0)).isNull()
        assertThat(ExportValidator.cadence(listOf(0L), 30.0)).isNull()
    }

    private fun audio(durationUs: Long, startUs: Long = 0, rate: Int = 48_000): List<Long> {
        val frame = 1_000_000L * 1024 / rate
        return generateSequence(startUs) { it + frame }.takeWhile { it + frame <= startUs + durationUs }.toList()
    }

    @Test
    fun `audio y video alineados quedan sincronizados`() {
        val video = regular(300, 30.0)
        val report = ExportValidator.sync(video, audio(10_000_000), expectAudio = true, targetFps = 30.0)!!
        assertThat(report.inSync).isTrue()
        assertThat(Math.abs(report.startOffsetUs)).isEqualTo(0)
    }

    @Test
    fun `la tolerancia es un cuadro y no baja de un cuadro de audio`() {
        // A 60 fps el cuadro dura 16,7 ms: la tolerancia sube a 21,3 ms, el cuadro de audio AAC.
        val report = ExportValidator.sync(regular(600, 60.0), audio(10_000_000), expectAudio = true, targetFps = 60.0)!!
        assertThat(report.toleranceUs).isEqualTo(1_000_000L * 1024 / 48_000)
        // A 24 fps manda el cuadro de video: 41,7 ms.
        val slow = ExportValidator.sync(regular(240, 24.0), audio(10_000_000), expectAudio = true, targetFps = 24.0)!!
        assertThat(slow.toleranceUs).isEqualTo(41_666)
    }

    @Test
    fun `un audio adelantado más de un cuadro está desfasado`() {
        val video = regular(300, 30.0)
        val late = ExportValidator.sync(video, audio(10_000_000, startUs = 120_000), expectAudio = true, targetFps = 30.0)!!
        assertThat(late.inSync).isFalse()
        assertThat(late.startOffsetUs).isEqualTo(120_000)
        val lines = ExportValidation(null, late).lines()
        assertThat(lines.single()).contains("desfasado")
    }

    @Test
    fun `un audio más corto que el video está desfasado al final`() {
        val report = ExportValidator.sync(regular(300, 30.0), audio(9_500_000), expectAudio = true, targetFps = 30.0)!!
        assertThat(report.inSync).isFalse()
        assertThat(report.endDifferenceUs).isLessThan(-400_000)
    }

    @Test
    fun `falta de audio esperado se informa y sin audio esperado no se evalúa`() {
        val video = regular(30, 30.0)
        val missing = ExportValidator.sync(video, emptyList(), expectAudio = true, targetFps = 30.0)!!
        assertThat(missing.audioMissing).isTrue()
        assertThat(missing.inSync).isFalse()
        assertThat(ExportValidation(null, missing).lines().single()).contains("Falta la pista de audio")
        assertThat(ExportValidator.sync(video, emptyList(), expectAudio = false, targetFps = 30.0)).isNull()
    }

    @Test
    fun `la validación completa agrupa cadencia y sincronía`() {
        val result = ExportValidator.validate(regular(300, 30.0), audio(10_000_000), expectAudio = true, targetFps = 30.0)
        assertThat(result.ok).isTrue()
        assertThat(result.lines()).hasSize(2)
    }

    // --- Cebado y relleno del audio AAC: tiempos efectivos de presentación ---

    /**
     * Audio AAC como lo deja el export en el S23: 175 cuadros de 1024 muestras a 44,1 kHz, el primero en
     * -36 281 us (retardo de 1600 muestras) y el último en 4 003 990 us, para 4 s de video.
     */
    private fun primedAudio(first: Long = -36_281, frames: Int = 175, rate: Int = 44_100): List<Long> =
        List(frames) { first + Math.round(it * 1024 * 1_000_000.0 / rate) }

    private val delayUs = ExportTimingReader.samplesToUs(1600, 44_100)

    @Test
    fun `el cebado declarado no desplaza el inicio y la cola del codificador se admite a cualquier frecuencia`() {
        val audio = primedAudio()
        assertThat(audio.first()).isEqualTo(-36_281)
        assertThat(audio.last()).isIn(4_003_990L..4_003_991L)
        for (fps in listOf(24.0, 25.0, 30.0, 60.0)) {
            val video = regular((4 * fps).toInt(), fps)
            val report = ExportValidator.sync(video, audio, true, fps, 44_100, audioDelayUs = delayUs)!!
            assertWithMessage("$fps fps: $report").that(report.inSync).isTrue()
            assertThat(report.startOffsetUs).isEqualTo(0)
        }
    }

    @Test
    fun `sin tiempos efectivos el mismo archivo se leía como desfasado al inicio`() {
        // El cebado no declarado se informa: el formato no lo respalda, así que no se oculta.
        val report = ExportValidator.sync(regular(120, 30.0), primedAudio(), true, 30.0, 44_100)!!
        assertThat(report.startOffsetUs).isEqualTo(-36_281)
        assertThat(report.inSync).isFalse()
    }

    @Test
    fun `un adelanto del audio mayor que el retardo declarado se informa`() {
        val early = primedAudio(first = -36_281 - 200_000)
        val report = ExportValidator.sync(regular(120, 30.0), early, true, 30.0, 44_100, audioDelayUs = delayUs)!!
        assertThat(report.startOffsetUs).isEqualTo(-200_000)
        assertThat(report.inSync).isFalse()
    }

    @Test
    fun `un audio que empieza tarde se informa aunque haya retardo declarado`() {
        val late = primedAudio(first = 120_000)
        val report = ExportValidator.sync(regular(120, 30.0), late, true, 30.0, 44_100, audioDelayUs = delayUs)!!
        assertThat(report.startOffsetUs).isEqualTo(120_000)
        assertThat(report.inSync).isFalse()
    }

    @Test
    fun `una cola de audio mayor que la tolerancia más el retardo se informa`() {
        // 8 cuadros de audio de más (186 ms) sobre los 27 ms del codificador.
        val long = primedAudio(frames = 183)
        for (fps in listOf(30.0, 60.0)) {
            val report = ExportValidator.sync(regular((4 * fps).toInt(), fps), long, true, fps, 44_100, audioDelayUs = delayUs)!!
            assertWithMessage("$fps fps: $report").that(report.inSync).isFalse()
            assertThat(report.endDifferenceUs).isGreaterThan(report.toleranceUs + delayUs)
        }
    }

    @Test
    fun `un audio más corto no tiene la holgura de la cola`() {
        // Termina 40 ms antes que el video a 60 fps: más allá de la tolerancia de 23 ms.
        val short = primedAudio(frames = 172)
        val report = ExportValidator.sync(regular(240, 60.0), short, true, 60.0, 44_100, audioDelayUs = delayUs)!!
        assertThat(report.endDifferenceUs).isLessThan(-report.toleranceUs)
        assertThat(report.inSync).isFalse()
    }

    @Test
    fun `el relleno declarado se descuenta del final del audio`() {
        val padding = ExportTimingReader.samplesToUs(1200, 44_100)
        val plain = ExportValidator.sync(regular(120, 30.0), primedAudio(), true, 30.0, 44_100, audioDelayUs = delayUs)!!
        val trimmed = ExportValidator.sync(regular(120, 30.0), primedAudio(), true, 30.0, 44_100, delayUs, padding)!!
        assertThat(plain.endDifferenceUs - trimmed.endDifferenceUs).isEqualTo(padding)
        assertThat(Math.abs(trimmed.endDifferenceUs)).isLessThan(100)
        assertThat(trimmed.inSync).isTrue()
    }

    @Test
    fun `los cuadros de video previos al origen no se presentan ni cuentan`() {
        val video = listOf(-33_333L) + regular(120, 30.0)
        val sync = ExportValidator.sync(video, primedAudio(), true, 30.0, 44_100, audioDelayUs = delayUs)!!
        assertThat(sync.startOffsetUs).isEqualTo(0)
        assertThat(sync.inSync).isTrue()
        val cadence = ExportValidator.cadence(video, 30.0)!!
        assertThat(cadence.frames).isEqualTo(120)
        assertThat(cadence.constant).isTrue()
    }

    @Test
    fun `un video que solo trae tiempos negativos no se vacía`() {
        assertThat(ExportValidator.presented(listOf(-66_666L, -33_333L))).hasSize(2)
    }
}
