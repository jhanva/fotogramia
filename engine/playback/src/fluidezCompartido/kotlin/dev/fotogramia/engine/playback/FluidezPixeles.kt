package dev.fotogramia.engine.playback

import java.util.Locale
import kotlin.math.abs

/*
 * Fidelidad de píxeles del preview frente a la escena sintética. La fuente es una escena conocida
 * ([FluidezEscena]) y cada cuadro dice cuál es por su código, así que el cuadro exacto que debería verse
 * se puede dibujar a la resolución de la copia y compararse. La comparación es por bloques (media de
 * luminancia de bloques de lado fijo) para no medir el filtro de escalado de la GPU ni los bordes de
 * los rectángulos, sino color y geometría: una fuente 4K comprimida, un proxy o un prerender dan un
 * error base distinto de cero y lo que importa es compararlo entre variantes y ver que no crece.
 */
internal data class FluidezFidelidadPixeles(
    val muestras: Int,
    /** Copias que no se pudieron leer o cuyo código no se pudo decodificar: no se comparan. */
    val descartadas: Int,
    /** Error de bloques (0 a 255, luminancia) medio de las muestras. */
    val errorMedio: Double,
    val errorP95: Double,
    val errorMax: Double,
) {
    fun resumen(): String = String.format(
        Locale.ROOT, "fidelidadPixeles[muestras=%d descartadas=%d error medio=%.2f p95=%.2f max=%.2f (luminancia 0-255, bloques)]",
        muestras, descartadas, errorMedio, errorP95, errorMax,
    )

    fun json(): String = String.format(
        Locale.ROOT, "{\"muestras\":%d,\"descartadas\":%d,\"errorMedio\":%.3f,\"errorP95\":%.3f,\"errorMax\":%.3f}",
        muestras, descartadas, errorMedio, errorP95, errorMax,
    )
}

internal object FluidezPixeles {

    /** Lado, en píxeles de la copia, de los bloques de la comparación. */
    const val BLOQUE = 8

    /** Fracción del alto, desde arriba, que ocupan los rótulos del escenario con texto. */
    val FRANJA_TEXTO = 0.08f..0.42f

    /** Escena que debe verse para el cuadro [cuadro], a [ancho] x [alto] píxeles de pantalla. */
    fun referencia(cuadro: Int, ancho: Int, alto: Int): IntArray {
        val lienzo = FluidezRaster(ancho, alto)
        FluidezEscena.dibujar(lienzo, cuadro)
        return lienzo.pixeles
    }

    /**
     * Error medio, entre 0 y 255, de las luminancias medias por bloque de [real] y [esperado] (ambos
     * ARGB de [ancho] x [alto]). No cuenta la banda del código (arriba) ni, con [excluirTexto], la franja
     * de los rótulos.
     */
    fun errorPorBloques(real: IntArray, esperado: IntArray, ancho: Int, alto: Int, excluirTexto: Boolean, bloque: Int = BLOQUE): Double {
        require(real.size == ancho * alto && esperado.size == real.size) { "Los arreglos no miden $ancho x $alto" }
        val desdeFila = ((FluidezEscena.ALTO_BANDA + 0.01f) * alto).toInt()
        val franja = if (excluirTexto) (FRANJA_TEXTO.start * alto).toInt()..(FRANJA_TEXTO.endInclusive * alto).toInt() else IntRange.EMPTY
        var suma = 0.0
        var cuenta = 0
        var y0 = 0
        while (y0 + bloque <= alto) {
            val centroFila = y0 + bloque / 2
            if (y0 >= desdeFila && centroFila !in franja) {
                var x0 = 0
                while (x0 + bloque <= ancho) {
                    suma += abs(mediaLuminancia(real, ancho, x0, y0, bloque) - mediaLuminancia(esperado, ancho, x0, y0, bloque))
                    cuenta++
                    x0 += bloque
                }
            }
            y0 += bloque
        }
        return if (cuenta > 0) suma / cuenta else 0.0
    }

    private fun mediaLuminancia(p: IntArray, ancho: Int, x0: Int, y0: Int, lado: Int): Double {
        var total = 0
        for (y in y0 until y0 + lado) for (x in x0 until x0 + lado) total += FluidezCodigo.luminancia(p[y * ancho + x])
        return total.toDouble() / (lado * lado)
    }

    fun resumir(errores: List<Double>, descartadas: Int): FluidezFidelidadPixeles {
        val e = FluidezEstadistica.de(errores)
        return FluidezFidelidadPixeles(errores.size, descartadas, e.media, e.p95, e.max)
    }
}
