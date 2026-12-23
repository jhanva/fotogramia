package dev.fotogramia.engine.playback

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Escena sintética de la fuente de la medición de fluidez. Es lógica pura (sin Android): la usa el
 * generador de la fuente (que dibuja sobre la superficie del codificador), el visor de referencia de
 * la medición de fidelidad (que la dibuja sobre un arreglo de píxeles) y las pruebas JVM.
 */

/** Superficie sobre la que se dibuja una escena con rectángulos; el origen es la esquina superior izquierda. */
internal interface FluidezLienzo {
    val ancho: Int
    val alto: Int
    fun rect(x: Int, y: Int, w: Int, h: Int, argb: Int)
}

/** Lienzo sobre un arreglo de píxeles ARGB (fila a fila), con recorte a sus bordes. */
internal class FluidezRaster(override val ancho: Int, override val alto: Int) : FluidezLienzo {
    val pixeles = IntArray(ancho * alto)

    override fun rect(x: Int, y: Int, w: Int, h: Int, argb: Int) {
        val x0 = x.coerceAtLeast(0)
        val y0 = y.coerceAtLeast(0)
        val x1 = (x + w).coerceAtMost(ancho)
        val y1 = (y + h).coerceAtMost(alto)
        if (x1 <= x0 || y1 <= y0) return
        for (fila in y0 until y1) java.util.Arrays.fill(pixeles, fila * ancho + x0, fila * ancho + x1, argb)
    }
}

/**
 * Dibuja en un lienzo de [destino] (el cuadro tal como se guarda, apaisado) lo que se verá tras girarlo
 * 90 grados en sentido horario al reproducirlo (la rotación que el contenedor declara con
 * `setOrientationHint(90)`): quien dibuja trabaja en la orientación de pantalla (vertical) y el
 * rectángulo (x, y, w, h) de pantalla cae en el almacenado (y, alto - x - w, h, w).
 */
internal class FluidezLienzoRotado90(private val destino: FluidezLienzo) : FluidezLienzo {
    override val ancho: Int get() = destino.alto
    override val alto: Int get() = destino.ancho

    override fun rect(x: Int, y: Int, w: Int, h: Int, argb: Int) = destino.rect(y, destino.alto - x - w, h, w, argb)
}

/**
 * Escena de cada cuadro: bandas de color que giran, bloques que cruzan a velocidades distintas, un
 * cuadrado que rebota y ruido distinto en cada cuadro (para que el codificador trabaje como con una
 * toma real). Encima, la banda del código de cuadro. Los tamaños absolutos (el ruido, el borde del
 * cuadrado) son los de 3840 de lado largo y se escalan con el lienzo, de modo que la escena de
 * referencia a baja resolución es la misma que la de la fuente (también las posiciones: del ruido y de
 * los bloques van en unidades del lienzo).
 */
internal object FluidezEscena {
    /** Fracción del alto que ocupa la banda del código. */
    const val ALTO_BANDA = 0.08f

    private const val BANDAS = 32
    private const val BLOQUES = 28
    private const val RUIDO = 220
    private const val PERIODO_REBOTE = 240
    private const val LADO_REFERENCIA = 3840f

    /** Posiciones aleatorias en unidades del lienzo: así la escena es la misma a cualquier resolución. */
    private const val POSICIONES = 100_000
    private const val NEGRO = -0x1000000
    private const val BLANCO = -0x1

    fun dibujar(l: FluidezLienzo, cuadro: Int) {
        val w = l.ancho
        val h = l.alto
        val escala = max(w, h) / LADO_REFERENCIA
        val tono = (cuadro * 1.5f) % 360f
        for (b in 0 until BANDAS) {
            val y0 = b * h / BANDAS
            val y1 = (b + 1) * h / BANDAS
            l.rect(0, y0, w, y1 - y0, hsv(tono + b * 6f, 0.55f, 0.45f + 0.25f * (b % 2)))
        }
        val lado = w / 14
        for (k in 0 until BLOQUES) {
            val x = ((k * 997L * w / LADO_REFERENCIA.toInt() + cuadro.toLong() * (6 + k % 7) * w / 1000) % w).toInt()
            l.rect(x, k * h / BLOQUES, lado, h / BLOQUES, hsv(k * 13f, 0.9f, 0.95f))
        }
        val s = h / 5
        val t = (cuadro % PERIODO_REBOTE) / (PERIODO_REBOTE / 2.0)
        val triangular = if (t < 1.0) t else 2.0 - t
        val x = (triangular * (w - s)).toInt()
        val y = (h / 2 + sin(cuadro / 20.0) * h / 5).toInt() - s / 2
        val borde = max(1, (6 * escala).roundToInt())
        l.rect(x - borde, y - borde, s + 2 * borde, s + 2 * borde, NEGRO)
        l.rect(x, y, s, s, BLANCO)
        var semilla = cuadro * 2_654_435_761L + 12_345L
        fun siguiente(): Int {
            semilla = (semilla * 6_364_136_223_846_793_005L + 1_442_695_040_888_963_407L)
            return ((semilla ushr 33) and 0x7FFFFFFF).toInt()
        }
        repeat(RUIDO) {
            val tamano = max(2, ((24 + siguiente() % 72) * escala).roundToInt())
            val px = (siguiente() % POSICIONES * (w - tamano).toLong() / POSICIONES).toInt()
            val py = (siguiente() % POSICIONES * (h - tamano).toLong() / POSICIONES).toInt()
            l.rect(px, py, tamano, tamano, NEGRO or (siguiente() and 0xFFFFFF))
        }
        banda(l, cuadro)
    }

    private fun banda(l: FluidezLienzo, cuadro: Int) {
        val w = l.ancho
        val alto = (l.alto * ALTO_BANDA).toInt()
        l.rect(0, 0, w, alto, NEGRO)
        val celdas = FluidezCodigo.celdas(cuadro)
        for (i in celdas.indices) {
            if (!celdas[i]) continue
            val x0 = i * w / FluidezCodigo.CELDAS
            val x1 = (i + 1) * w / FluidezCodigo.CELDAS
            l.rect(x0, alto / 10, x1 - x0, alto * 8 / 10, BLANCO)
        }
    }

    private fun hsv(tono: Float, saturacion: Float, valor: Float): Int = hsvAArgb(tono, saturacion, valor)

    /** HSV (tono en grados) a ARGB opaco, redondeando cada canal al entero más cercano. */
    fun hsvAArgb(tono: Float, saturacion: Float, valor: Float): Int {
        val h = (((tono % 360f) + 360f) % 360f) / 60f
        val s = saturacion.coerceIn(0f, 1f)
        val v = valor.coerceIn(0f, 1f)
        val sector = floor(h)
        val f = h - sector
        val p = v * (1f - s)
        val q = v * (1f - s * f)
        val u = v * (1f - s * (1f - f))
        val (r, g, b) = when (sector.toInt() % 6) {
            0 -> Triple(v, u, p)
            1 -> Triple(q, v, p)
            2 -> Triple(p, v, u)
            3 -> Triple(p, q, v)
            4 -> Triple(u, p, v)
            else -> Triple(v, p, q)
        }
        fun canal(c: Float) = (c * 255f).roundToInt().coerceIn(0, 255)
        return NEGRO or (canal(r) shl 16) or (canal(g) shl 8) or canal(b)
    }
}
