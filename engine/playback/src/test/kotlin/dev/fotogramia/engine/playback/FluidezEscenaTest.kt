package dev.fotogramia.engine.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FluidezEscenaTest {

    private fun dibujar(cuadro: Int, ancho: Int, alto: Int): FluidezRaster = FluidezRaster(ancho, alto).also { FluidezEscena.dibujar(it, cuadro) }

    private fun fila(r: FluidezRaster, y: Int): IntArray = r.pixeles.copyOfRange(y * r.ancho, (y + 1) * r.ancho)

    @Test
    fun laBandaSuperiorLlevaElCodigoDelCuadro() {
        for (cuadro in listOf(0, 1, 90, 1234, 3599, 65535)) {
            val r = dibujar(cuadro, 672, 378)
            val y = (378 * FluidezEscena.ALTO_BANDA).toInt() / 2
            assertThat(FluidezCodigo.decodificarFila(fila(r, y))).isEqualTo(cuadro)
        }
    }

    @Test
    fun laEscenaEsDeterministaYCambiaDeUnCuadroAOtro() {
        val a = dibujar(500, 336, 189).pixeles
        val b = dibujar(500, 336, 189).pixeles
        val c = dibujar(501, 336, 189).pixeles
        assertThat(a).isEqualTo(b)
        assertThat(a).isNotEqualTo(c)
    }

    @Test
    fun conRotacionNovenaGradosLaBandaQuedaArribaEnLaPantalla() {
        // Cuadro almacenado apaisado (como la fuente 4K): 378 x 213. En pantalla es vertical: 213 x 378.
        val almacenado = FluidezRaster(378, 213)
        FluidezEscena.dibujar(FluidezLienzoRotado90(almacenado), 2468)
        // Girar 90 grados en sentido horario: (xs, ys) pasa a (alto - 1 - ys, xs).
        val ancho = 213
        val alto = 378
        val pantalla = IntArray(ancho * alto)
        for (ys in 0 until 213) for (xs in 0 until 378) pantalla[xs * ancho + (213 - 1 - ys)] = almacenado.pixeles[ys * 378 + xs]
        val y = (alto * FluidezEscena.ALTO_BANDA).toInt() / 2
        assertThat(FluidezCodigo.decodificarFila(pantalla.copyOfRange(y * ancho, (y + 1) * ancho))).isEqualTo(2468)
    }

    @Test
    fun laRotacionDeclaraElTamanoDePantalla() {
        val l = FluidezLienzoRotado90(FluidezRaster(3840, 2160))
        assertThat(l.ancho).isEqualTo(2160)
        assertThat(l.alto).isEqualTo(3840)
    }

    @Test
    fun elRasterRecortaALosBordes() {
        val r = FluidezRaster(10, 10)
        r.rect(-5, -5, 8, 8, 0xFFFFFFFF.toInt())
        r.rect(8, 8, 10, 10, 0xFF00FF00.toInt())
        r.rect(20, 20, 3, 3, 0xFFFF0000.toInt())
        assertThat(r.pixeles[0]).isEqualTo(0xFFFFFFFF.toInt())
        assertThat(r.pixeles[2 * 10 + 2]).isEqualTo(0xFFFFFFFF.toInt())
        assertThat(r.pixeles[3 * 10 + 3]).isEqualTo(0)
        assertThat(r.pixeles[99]).isEqualTo(0xFF00FF00.toInt())
    }

    @Test
    fun elColorHsvCoincideConLosPrimarios() {
        assertThat(FluidezEscena.hsvAArgb(0f, 1f, 1f)).isEqualTo(0xFFFF0000.toInt())
        assertThat(FluidezEscena.hsvAArgb(120f, 1f, 1f)).isEqualTo(0xFF00FF00.toInt())
        assertThat(FluidezEscena.hsvAArgb(240f, 1f, 1f)).isEqualTo(0xFF0000FF.toInt())
        assertThat(FluidezEscena.hsvAArgb(360f, 1f, 1f)).isEqualTo(0xFFFF0000.toInt())
        assertThat(FluidezEscena.hsvAArgb(0f, 0f, 0.5f)).isEqualTo(0xFF808080.toInt())
    }

    @Test
    fun laEscenaEsLaMismaAOtraResolucionHastaElFiltrado() {
        // La referencia a baja resolución debe parecerse a la escena grande reducida por promedio de bloques.
        val grande = dibujar(777, 1344, 756)
        val chica = dibujar(777, 336, 189)
        val reducida = IntArray(336 * 189)
        for (y in 0 until 189) for (x in 0 until 336) {
            var suma = 0
            for (dy in 0 until 4) for (dx in 0 until 4) suma += FluidezCodigo.luminancia(grande.pixeles[(y * 4 + dy) * 1344 + x * 4 + dx])
            val l = suma / 16
            reducida[y * 336 + x] = (0xFF shl 24) or (l shl 16) or (l shl 8) or l
        }
        val error = FluidezPixeles.errorPorBloques(reducida, chica.pixeles, 336, 189, excluirTexto = false)
        val otroCuadro = FluidezPixeles.errorPorBloques(reducida, dibujar(2000, 336, 189).pixeles, 336, 189, excluirTexto = false)
        assertThat(error).isLessThan(otroCuadro / 4)
    }
}
