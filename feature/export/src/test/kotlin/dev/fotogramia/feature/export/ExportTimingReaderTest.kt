package dev.fotogramia.feature.export

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class ExportTimingReaderTest {

    /**
     * Cursor sobre tiempos dados, como MediaExtractor con una pista seleccionada: [trackIndex] es -1
     * al agotar las muestras y [timeUs] devuelve -1 en ese punto, igual que `sampleTime`.
     */
    private class FakeCursor(private val track: Int, private val times: List<Long>, private val foreignAt: Int = -1) : SampleCursor {
        private var position = 0
        override val trackIndex: Int
            get() = when {
                position >= times.size -> -1
                position == foreignAt -> track + 1
                else -> track
            }
        override val timeUs: Long get() = if (position < times.size) times[position] else -1L
        override fun advance(): Boolean {
            position++
            return position < times.size
        }
    }

    private val primedAac = List(175) { -36_281L + Math.round(it * 1024 * 1_000_000.0 / 44_100) }

    @Test
    fun `lee todas las muestras de un AAC con cebado negativo`() {
        val read = ExportTimingReader.readTrack(FakeCursor(0, primedAac), 0, declaredCount = 175)
        assertThat(read).hasSize(175)
        assertThat(read.first()).isEqualTo(-36_281)
        assertThat(read.last()).isIn(4_003_990L..4_003_991L)
    }

    @Test
    fun `el fin lo marca el cursor y no un tiempo negativo`() {
        // Regresión: `if (time < 0) break` leía 0 muestras porque la primera está en -36 281 us.
        val read = ExportTimingReader.readTrack(FakeCursor(0, listOf(-36_281, -13_061, 10_158)), 0, null)
        assertThat(read).containsExactly(-36_281L, -13_061L, 10_158L).inOrder()
    }

    @Test
    fun `un tiempo de exactamente -1 es una muestra y no el final`() {
        assertThat(ExportTimingReader.readTrack(FakeCursor(0, listOf(-1L, 20_000L)), 0, 2)).containsExactly(-1L, 20_000L).inOrder()
    }

    @Test
    fun `incluye la última muestra`() {
        assertThat(ExportTimingReader.readTrack(FakeCursor(1, listOf(0L, 33_333L)), 1, 2)).hasSize(2)
    }

    @Test
    fun `una pista vacía sin muestras declaradas devuelve vacío`() {
        assertThat(ExportTimingReader.readTrack(FakeCursor(0, emptyList()), 0, null)).isEmpty()
        assertThat(ExportTimingReader.readTrack(FakeCursor(0, emptyList()), 0, 0)).isEmpty()
    }

    @Test
    fun `una pista vacía con muestras declaradas es una lectura incompleta`() {
        assertThrows(IOException::class.java) { ExportTimingReader.readTrack(FakeCursor(0, emptyList()), 0, 175) }
    }

    @Test
    fun `menos muestras que las declaradas es una lectura incompleta`() {
        assertThrows(IOException::class.java) { ExportTimingReader.readTrack(FakeCursor(0, primedAac.take(100)), 0, 175) }
    }

    @Test
    fun `más muestras que las declaradas también se informa`() {
        assertThrows(IOException::class.java) { ExportTimingReader.readTrack(FakeCursor(0, primedAac), 0, 120) }
    }

    @Test
    fun `una muestra de otra pista corta la lectura y falla`() {
        assertThrows(IOException::class.java) { ExportTimingReader.readTrack(FakeCursor(0, primedAac, foreignAt = 50), 0, null) }
    }

    @Test
    fun `el retardo y el relleno se convierten a microsegundos con la frecuencia de muestreo`() {
        assertThat(ExportTimingReader.samplesToUs(1600, 44_100)).isEqualTo(36_281)
        assertThat(ExportTimingReader.samplesToUs(0, 44_100)).isEqualTo(0)
        assertThat(ExportTimingReader.samplesToUs(-5, 44_100)).isEqualTo(0)
        assertThat(ExportTimingReader.samplesToUs(1600, 0)).isEqualTo(0)
    }

    @Test
    fun `lo leído con cebado se valida como sincronizado de punta a punta`() {
        val video = List(120) { Math.round(it * 1_000_000.0 / 30) }
        val times = SampleTimes(video, primedAac, 44_100, audioDelayUs = ExportTimingReader.samplesToUs(1600, 44_100))
        val validation = ExportValidator.validate(times.videoUs, times.audioUs, true, 30.0, times.audioSampleRate, times.audioDelayUs, times.audioPaddingUs)
        assertThat(validation.ok).isTrue()
        assertThat(validation.sync!!.audioMissing).isFalse()
    }
}
