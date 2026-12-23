package dev.fotogramia.engine.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.util.Random

class FluidezAudioTest {

    private val tasa = FluidezAudio.TASA

    private fun audio(segundos: Double): ShortArray = FluidezAudio.generar(0, (segundos * tasa).toInt())

    /** Reproduce el audio [factor] veces más rápido por remuestreo lineal (sin conservar el tono). */
    private fun acelerar(pcm: ShortArray, factor: Double): ShortArray {
        val n = (pcm.size / factor).toInt()
        return ShortArray(n) { i ->
            val x = i * factor
            val a = x.toInt()
            val f = x - a
            (pcm[a] * (1 - f) + pcm[(a + 1).coerceAtMost(pcm.size - 1)] * f).toInt().toShort()
        }
    }

    @Test
    fun hayUnaMarcaCadaMedioSegundoDeFuente() {
        val marcas = FluidezMarcas.detectar(audio(5.0), tasa)
        assertThat(marcas).hasSize(10)
        marcas.forEachIndexed { i, t -> assertThat(t / 1000.0).isWithin(2.0).of(i * 500.0) }
    }

    @Test
    fun lasMarcasSeEncuentranConElTiempoAcelerado() {
        val marcas = FluidezMarcas.detectar(acelerar(audio(10.0), 2.5), tasa)
        assertThat(marcas).hasSize(20)
        marcas.forEachIndexed { i, t -> assertThat(t / 1000.0).isWithin(3.0).of(i * 200.0) }
    }

    @Test
    fun lasMarcasSeEncuentranConRuidoYConDesfaseDelPrimerInstante() {
        val rng = Random(7)
        val pcm = audio(4.0).also { for (i in it.indices) it[i] = (it[i] + rng.nextGaussian() * 600).toInt().coerceIn(-32768, 32767).toShort() }
        val marcas = FluidezMarcas.detectar(pcm, tasa, t0Us = 36_000)
        assertThat(marcas).hasSize(8)
        assertThat(marcas.first() / 1000.0).isWithin(2.0).of(36.0)
        assertThat(marcas[3] / 1000.0).isWithin(2.0).of(1536.0)
    }

    @Test
    fun elSilencioOElRuidoSinMarcasNoDetectaNada() {
        assertThat(FluidezMarcas.detectar(ShortArray(tasa * 2), tasa)).isEmpty()
        val rng = Random(3)
        val ruido = ShortArray(tasa * 2) { (rng.nextGaussian() * 800).toInt().toShort() }
        assertThat(FluidezMarcas.detectar(ruido, tasa)).isEmpty()
        assertThat(FluidezMarcas.detectar(ShortArray(10), tasa)).isEmpty()
    }

    @Test
    fun elAudioGeneradoNoEstaSaturadoNiVacio() {
        val pcm = audio(1.0)
        val pico = pcm.maxOf { kotlin.math.abs(it.toInt()) } / Short.MAX_VALUE.toDouble()
        assertThat(pico).isWithin(0.1).of(0.78)
        assertThat(pcm.count { it.toInt() != 0 }).isGreaterThan(tasa / 2)
        // Generar por tramos da las mismas muestras que de una vez.
        val partes = FluidezAudio.generar(0, 1000) + FluidezAudio.generar(1000, 1000)
        assertThat(partes.toList()).isEqualTo(FluidezAudio.generar(0, 2000).toList())
    }

    @Test
    fun elInstanteDeUnCuadroSale_deUnaRectaPorLosCodigosLeidos() {
        // Un cuadro de código cada 33,33 ms que avanza 5 cuadros: el cuadro 1000 está en 6666,7 ms.
        val lecturas = (0 until 12).map { i -> (6_500_000L + (i * 33_333L)) to (975 + 5 * i) }
        val t = FluidezMarcas.instanteDeCuadro(lecturas, 1000, radio = 15)
        assertThat(t!! / 1000.0).isWithin(0.5).of(6_500.0 + 5 * 33.333)
        assertThat(FluidezMarcas.instanteDeCuadro(lecturas.take(2), 1000, 15)).isNull()
        assertThat(FluidezMarcas.instanteDeCuadro(lecturas.map { it.first to 500 }, 500, 15)).isNull()
    }

    private val tramos = listOf(
        FluidezSincronia.TramoAudio(0, 1_500_000, 5_416_666, 2.5),
        FluidezSincronia.TramoAudio(2_166_666, 10_750_000, 5_416_666, 2.5),
    )

    @Test
    fun lasMarcasEsperadasSalenDeLosTramosDelProyecto() {
        val marcas = FluidezSincronia.marcasEsperadas(tramos, 60)
        // Tramo 1: marcas a 1,5 s hasta 6,5 s de fuente (11 marcas); la de 6,9 s ya no está.
        val primeras = marcas.takeWhile { it.proyectoUs < 2_166_666 }
        assertThat(primeras.first().cuadro).isEqualTo(90)
        assertThat(primeras.first().proyectoUs).isEqualTo(0)
        assertThat(primeras.map { it.proyectoUs / 1000 }.zipWithNext { a, b -> b - a }.toSet()).containsExactly(200L)
        assertThat(marcas.first { it.proyectoUs >= 2_166_666 }.cuadro).isEqualTo(30 * 22)
    }

    @Test
    fun elDesfaseEntreAudioYVideoSeMideConSuSigno() {
        val marcas = FluidezSincronia.marcasEsperadas(tramos, 60)
        val esperado = marcas.map { it.proyectoUs }
        // El video está en su instante; el audio llega 40 ms tarde, alternando 1 ms más y 1 ms menos (dispersión de 2 ms respecto a la mediana).
        val audio = esperado.mapIndexed { i, t -> t + 40_000 + (if (i % 2 == 0) 1_000 else -1_000) }
        val r = FluidezSincronia.comparar(esperado, esperado.map { it }, audio, 150_000)
        assertThat(r.esperadas).isEqualTo(marcas.size)
        assertThat(r.emparejadas).isEqualTo(marcas.size)
        assertThat(r.sesgoMs).isWithin(1.1).of(40.0)
        assertThat(r.variacionP95Ms).isWithin(0.2).of(2.0)
        assertThat(r.marcasDeMas).isEqualTo(0)
        // Con el audio adelantado el signo se invierte.
        val adelantado = FluidezSincronia.comparar(esperado, esperado, esperado.map { it - 25_000 }, 150_000)
        assertThat(adelantado.sesgoMs).isWithin(0.1).of(-25.0)
    }

    @Test
    fun lasMarcasQueFaltanOSobranSeInforman() {
        val esperado = listOf(0L, 200_000, 400_000, 600_000)
        val video = listOf(0L, 200_000, null, 600_000)
        val audio = listOf(1_000L, 201_000, 900_000, 5_000_000)
        val r = FluidezSincronia.comparar(esperado, video, audio, 150_000)
        assertThat(r.emparejadas).isEqualTo(2)
        assertThat(r.sinVideo).isEqualTo(1)
        assertThat(r.sinAudio).isEqualTo(2)
        assertThat(r.marcasDeMas).isEqualTo(2)
        assertThat(r.json()).contains("\"emparejadas\":2")
    }

    @Test
    fun deLaGeneracionALaSincroniaDeExtremoAExtremo() {
        // El audio del escenario real (7 cortes a 2,5x) con el tiempo estirado, y el video en su instante exacto.
        val g = FluidezGeometria(60, 7, 2.5, 15, 30, 4.0, 1.5, "fuente")
        val tramos = g.clips.map { FluidezSincronia.TramoAudio(it.timelineStartUs, it.sourceStartUs, it.sourceDurationUs, 2.5) }
        val marcas = FluidezSincronia.marcasEsperadas(tramos, 60)
        assertThat(marcas.size).isAtLeast(7 * 8)
        // Audio de la línea de tiempo: cada marca esperada (ráfaga de 10 ms) más el fondo, a su instante.
        val total = (15.0 * tasa).toInt()
        val pcm = ShortArray(total)
        val rafaga = FluidezAudio.generar(0, (FluidezAudio.DURACION_MARCA_MS / 2.5 * tasa / 1000).toInt())
        marcas.forEach { m ->
            val inicio = (m.proyectoUs * tasa / 1_000_000L).toInt()
            for (i in rafaga.indices) if (inicio + i < total) pcm[inicio + i] = rafaga[i]
        }
        val detectadas = FluidezMarcas.detectar(pcm, tasa)
        assertThat(detectadas).hasSize(marcas.size)
        val r = FluidezSincronia.comparar(marcas.map { it.proyectoUs }, marcas.map { it.proyectoUs }, detectadas, 100_000)
        assertThat(r.emparejadas).isEqualTo(marcas.size)
        assertThat(r.absMaxMs).isLessThan(2.5)
    }
}
