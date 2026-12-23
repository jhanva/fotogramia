package dev.fotogramia.engine.playback

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Audio sintético de la fuente de la medición y medición de la sincronía audio/video sobre un archivo.
 * Lógica pura: la generación del audio, la detección de marcas y el emparejamiento con el video se
 * verifican en JVM; el acceso a los códecs (FluidezArchivos) vive en la prueba instrumentada.
 *
 * El audio es un tono de fondo bajo con una marca (ráfaga corta de 3 kHz) cada medio segundo de fuente,
 * y el cuadro del video que está en pantalla en ese instante lleva en su código el número de cuadro
 * `marca * fps * 0,5`: así, en cualquier archivo derivado (el proyecto exportado o prerenderizado) cada
 * marca de audio se puede comparar con el instante en que su cuadro de video está presente.
 */
internal object FluidezAudio {
    const val TASA = 48_000
    const val PERIODO_MARCAS_S = 0.5
    const val DURACION_MARCA_MS = 25.0
    const val FRECUENCIA_MARCA_HZ = 3000.0
    const val FRECUENCIA_FONDO_HZ = 220.0
    const val AMPLITUD_MARCA = 0.7
    const val AMPLITUD_FONDO = 0.08

    private const val SUBIDA_MS = 1.0
    private const val BAJADA_MS = 2.0

    /** Instante de la fuente, en microsegundos, de la marca [indice]. */
    fun marcaFuenteUs(indice: Int): Long = (indice * PERIODO_MARCAS_S * 1_000_000.0).roundToLong()

    /** Cuadro de la fuente (a [fpsFuente]) que está en pantalla en la marca [indice]. */
    fun cuadroDeMarca(indice: Int, fpsFuente: Int): Int = (indice * PERIODO_MARCAS_S * fpsFuente).roundToInt()

    /** Muestras PCM de 16 bits (mono) desde la muestra [primera] de la pista. */
    fun generar(primera: Long, cantidad: Int, tasa: Int = TASA): ShortArray = ShortArray(cantidad) { i ->
        val n = primera + i
        val t = n.toDouble() / tasa
        val indice = floor(t / PERIODO_MARCAS_S).toLong()
        val local = (t - indice * PERIODO_MARCAS_S) * 1000.0
        var valor = AMPLITUD_FONDO * sin(2.0 * PI * FRECUENCIA_FONDO_HZ * t)
        if (local < DURACION_MARCA_MS) {
            val sube = (local / SUBIDA_MS).coerceAtMost(1.0)
            val baja = ((DURACION_MARCA_MS - local) / BAJADA_MS).coerceAtMost(1.0)
            valor += AMPLITUD_MARCA * minOf(sube, baja) * sin(2.0 * PI * FRECUENCIA_MARCA_HZ * local / 1000.0)
        }
        (valor.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).roundToInt().toShort()
    }
}

internal object FluidezMarcas {

    private const val VENTANA_MS = 1.0
    private const val REFRACTARIO_MS = 40.0

    /**
     * Instantes (microsegundos, con [t0Us] el de la primera muestra) en que empieza cada marca del audio
     * [pcm] mono. Umbral: cuatro veces la envolvente mediana o el 40 % de su percentil 99,5, lo que sea
     * mayor; una marca nueva exige antes [REFRACTARIO_MS] bajo el umbral. Con el tiempo estirado por la
     * velocidad la ráfaga se acorta y se suaviza: la precisión es de unos pocos milisegundos.
     */
    fun detectar(pcm: ShortArray, tasa: Int, t0Us: Long = 0): List<Long> {
        val ventana = (tasa * VENTANA_MS / 1000.0).roundToInt().coerceAtLeast(1)
        val n = pcm.size / ventana
        if (n < 4) return emptyList()
        val envolvente = DoubleArray(n) { k ->
            var suma = 0.0
            for (i in k * ventana until (k + 1) * ventana) {
                val x = pcm[i] / Short.MAX_VALUE.toDouble()
                suma += x * x
            }
            sqrt(suma / ventana)
        }
        val orden = envolvente.sorted()
        val mediana = orden[orden.size / 2]
        val pico = orden[((orden.size - 1) * 0.995).roundToInt()]
        val umbral = maxOf(mediana * 4.0, pico * 0.4)
        if (pico < mediana * 2.0 || umbral <= 0.0) return emptyList()
        val refractario = (REFRACTARIO_MS / VENTANA_MS).roundToInt()
        val inicios = ArrayList<Long>()
        var bajas = refractario
        for (k in 0 until n) {
            if (envolvente[k] > umbral) {
                if (bajas >= refractario) inicios += t0Us + (k.toLong() * ventana * 1_000_000L) / tasa
                bajas = 0
            } else {
                bajas++
            }
        }
        return inicios
    }

    /**
     * Instante (us) en que el video llega al cuadro [cuadroObjetivo], a partir de lecturas sueltas
     * (instante de presentación, código leído) de cuadros vecinos: recta por mínimos cuadrados con los
     * puntos a menos de [radio] cuadros, y se despeja el instante. `null` si no hay puntos suficientes o
     * el código no avanza con el tiempo.
     */
    fun instanteDeCuadro(lecturas: List<Pair<Long, Int>>, cuadroObjetivo: Int, radio: Int): Long? {
        val cerca = lecturas.filter { abs(it.second - cuadroObjetivo) <= radio }
        if (cerca.size < 3) return null
        val x0 = cerca.first().first
        val xs = cerca.map { (it.first - x0).toDouble() }
        val ys = cerca.map { it.second.toDouble() }
        val mx = xs.average()
        val my = ys.average()
        var sxx = 0.0
        var sxy = 0.0
        for (i in xs.indices) {
            sxx += (xs[i] - mx) * (xs[i] - mx)
            sxy += (xs[i] - mx) * (ys[i] - my)
        }
        if (sxx <= 0.0) return null
        val pendiente = sxy / sxx
        if (pendiente <= 0.0) return null
        val x = mx + (cuadroObjetivo - my) / pendiente
        return x0 + x.roundToInt().toLong()
    }
}

/** Resultado de comparar las marcas de audio con los cuadros de video que las acompañan. */
internal data class FluidezSincroniaArchivo(
    /** Marcas que debía tener el archivo según el proyecto. */
    val esperadas: Int,
    /** Marcas con audio y video localizados. */
    val emparejadas: Int,
    val sinAudio: Int,
    val sinVideo: Int,
    /** audio - video por marca, en milisegundos (positivo: el sonido llega después de la imagen). */
    val desfases: FluidezEstadistica,
    val sesgoMs: Double,
    val variacionP95Ms: Double,
    val absMaxMs: Double,
    /** Marcas de audio detectadas que no corresponden a ninguna esperada. */
    val marcasDeMas: Int,
) {
    fun resumen(): String = String.format(
        Locale.ROOT, "sincroniaArchivo[marcas=%d emparejadas=%d sinAudio=%d sinVideo=%d deMas=%d sesgo=%.1f var.p95=%.1f abs.max=%.1fms]",
        esperadas, emparejadas, sinAudio, sinVideo, marcasDeMas, sesgoMs, variacionP95Ms, absMaxMs,
    )

    fun json(): String = String.format(
        Locale.ROOT, "{\"esperadas\":%d,\"emparejadas\":%d,\"sinAudio\":%d,\"sinVideo\":%d,\"deMas\":%d,\"sesgoMs\":%.2f,\"variacionP95Ms\":%.2f,\"absMaxMs\":%.2f}",
        esperadas, emparejadas, sinAudio, sinVideo, marcasDeMas, sesgoMs, variacionP95Ms, absMaxMs,
    )
}

internal object FluidezSincronia {

    /**
     * Empareja cada marca esperada con la marca de audio detectada más cercana (a menos de
     * [toleranciaUs] del instante esperado) y con el instante de video dado, y mide el desfase.
     * [esperadoUs] y [videoUs] van en el mismo orden (`null` en [videoUs] si no se localizó el cuadro).
     */
    fun comparar(esperadoUs: List<Long>, videoUs: List<Long?>, audioUs: List<Long>, toleranciaUs: Long): FluidezSincroniaArchivo {
        require(esperadoUs.size == videoUs.size) { "Cada marca esperada necesita su instante de video (o null)" }
        val usados = HashSet<Int>()
        val desfases = ArrayList<Double>()
        var sinAudio = 0
        var sinVideo = 0
        for (i in esperadoUs.indices) {
            val cercano = audioUs.indices.filter { it !in usados }.minByOrNull { abs(audioUs[it] - esperadoUs[i]) }
            val audio = cercano?.takeIf { abs(audioUs[it] - esperadoUs[i]) <= toleranciaUs }
            val video = videoUs[i]
            if (audio == null) sinAudio++
            if (video == null) sinVideo++
            if (audio == null || video == null) continue
            usados += audio
            desfases += (audioUs[audio] - video) / 1000.0
        }
        val orden = desfases.sorted()
        val sesgo = FluidezEstadistica.percentil(orden, 0.5)
        val variacion = desfases.map { abs(it - sesgo) }.sorted()
        return FluidezSincroniaArchivo(
            esperadas = esperadoUs.size,
            emparejadas = desfases.size,
            sinAudio = sinAudio,
            sinVideo = sinVideo,
            desfases = FluidezEstadistica.de(desfases),
            sesgoMs = sesgo,
            variacionP95Ms = FluidezEstadistica.percentil(variacion, 0.95),
            absMaxMs = desfases.maxOfOrNull { abs(it) } ?: 0.0,
            marcasDeMas = audioUs.size - usados.size,
        )
    }

    /**
     * Marcas que debe tener el audio de un proyecto: por cada corte, las marcas de la fuente que caen en
     * su tramo, con el instante esperado en la línea de tiempo y el cuadro de la fuente que las acompaña.
     * [tramos]: (inicio del corte en el proyecto, inicio y duración en la fuente, velocidad), en us.
     */
    fun marcasEsperadas(tramos: List<TramoAudio>, fpsFuente: Int): List<MarcaEsperada> {
        val marcas = ArrayList<MarcaEsperada>()
        for (tramo in tramos) {
            // Una marca en el borde final del tramo queda cortada por el siguiente corte: se deja fuera.
            var m = Math.ceil(tramo.fuenteInicioUs / (FluidezAudio.PERIODO_MARCAS_S * 1e6)).toInt()
            while (true) {
                val fuenteUs = FluidezAudio.marcaFuenteUs(m)
                if (fuenteUs >= tramo.fuenteInicioUs + tramo.fuenteDuracionUs - MARGEN_FINAL_US) break
                val proyectoUs = tramo.proyectoInicioUs + ((fuenteUs - tramo.fuenteInicioUs) / tramo.velocidad).toLong()
                marcas += MarcaEsperada(m, proyectoUs, FluidezAudio.cuadroDeMarca(m, fpsFuente))
                m++
            }
        }
        return marcas
    }

    /** Lo que dura la ráfaga más un poco: una marca más cerca que esto del final del corte no se oye entera. */
    private const val MARGEN_FINAL_US = 40_000L

    data class TramoAudio(val proyectoInicioUs: Long, val fuenteInicioUs: Long, val fuenteDuracionUs: Long, val velocidad: Double)

    data class MarcaEsperada(val indice: Int, val proyectoUs: Long, val cuadro: Int)
}
