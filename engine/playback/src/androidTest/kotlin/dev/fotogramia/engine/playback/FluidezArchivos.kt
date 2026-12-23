package dev.fotogramia.engine.playback

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File
import java.nio.ByteOrder

/*
 * Lectura de archivos para la medición de fluidez: el código de cuadro de un cuadro de video y el
 * audio decodificado, con lo que se mide la sincronía audio/video del contenedor (la fuente sintética y
 * el control prerenderizado). La lógica de las marcas y del emparejamiento es pura y está en
 * FluidezAudio.kt (con pruebas JVM); aquí solo está el acceso a los códecs del dispositivo.
 */

/** Lector del código de cuadro de los cuadros de un archivo, con un solo [MediaMetadataRetriever] abierto. */
internal class FluidezLectorCodigos(archivo: File, private val anchoVisible: Int, private val altoVisible: Int) : AutoCloseable {

    private val retriever = MediaMetadataRetriever().apply { setDataSource(archivo.absolutePath) }

    /**
     * Código del cuadro más cercano a [tiempoUs]. El tamaño que pide `getScaledFrameAtTime` puede
     * referirse al cuadro antes o después del giro: se prueba con la proporción de pantalla y, si no se
     * lee, con la traspuesta.
     */
    fun leer(tiempoUs: Long): Int? {
        val ancho = FluidezCodigo.CELDAS * PIXELES_POR_CELDA
        val alto = (ancho.toLong() * altoVisible / anchoVisible).toInt().coerceAtLeast(MIN_ALTO)
        val alternativo = (ancho.toLong() * anchoVisible / altoVisible).toInt().coerceAtLeast(MIN_ALTO)
        return leerCon(tiempoUs, ancho, alto) ?: if (alternativo != alto) leerCon(tiempoUs, ancho, alternativo) else null
    }

    private fun leerCon(tiempoUs: Long, ancho: Int, alto: Int): Int? {
        val cuadro: Bitmap = retriever.getScaledFrameAtTime(tiempoUs, MediaMetadataRetriever.OPTION_CLOSEST, ancho, alto) ?: return null
        val fila = IntArray(cuadro.width)
        val banda = (cuadro.height * FluidezEscena.ALTO_BANDA).toInt().coerceAtLeast(2)
        for (y in listOf(banda / 2, banda / 3, banda * 2 / 3, banda / 4, banda * 3 / 4)) {
            cuadro.getPixels(fila, 0, cuadro.width, 0, y.coerceIn(0, cuadro.height - 1), cuadro.width, 1)
            FluidezCodigo.decodificarFila(fila)?.let { return it }
        }
        return null
    }

    override fun close() = retriever.release()

    private companion object {
        const val PIXELES_POR_CELDA = 32
        const val MIN_ALTO = 8
    }
}

internal class FluidezAudioDecodificado(val muestras: ShortArray, val tasa: Int, val inicioUs: Long)

internal object FluidezArchivos {

    private const val TIEMPO_ESPERA_US = 10_000L

    /** Código del cuadro de [archivo] más cercano a [tiempoUs], o `null` si no se lee. */
    fun leerCodigo(archivo: File, tiempoUs: Long, anchoVisible: Int, altoVisible: Int): Int? =
        FluidezLectorCodigos(archivo, anchoVisible, altoVisible).use { it.leer(tiempoUs) }

    /** Código de cuadro de [archivo] y de [referencia] en cada instante de [tiempos]. */
    fun inspeccionarCodigos(archivo: File, referencia: File, tiempos: List<Long>): List<Triple<Long, Int?, Int?>> {
        fun leer(file: File): List<Int?> {
            val i = FluidezGenerador.inspeccionar(file)
            return FluidezLectorCodigos(file, i.anchoVisible, i.altoVisible).use { lector -> tiempos.map { lector.leer(it) } }
        }
        val propios = leer(archivo)
        val esperados = leer(referencia)
        return tiempos.indices.map { Triple(tiempos[it], propios[it], esperados[it]) }
    }

    /**
     * Audio de [archivo] decodificado a PCM de 16 bits, el primer canal. Cada bloque de salida se coloca
     * según su propia marca de tiempo; el inicio es la marca del primer bloque. `null` si no hay audio.
     */
    fun decodificarAudio(archivo: File): FluidezAudioDecodificado? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(archivo.absolutePath)
            val pista = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val formato = extractor.getTrackFormat(pista)
            extractor.selectTrack(pista)
            var tasa = formato.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var canales = formato.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            codec = MediaCodec.createDecoderByType(formato.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(formato, null, null, 0)
            codec.start()
            val bloques = ArrayList<Pair<Long, ShortArray>>()
            val info = MediaCodec.BufferInfo()
            var finEntrada = false
            var terminado = false
            while (!terminado) {
                if (!finEntrada) {
                    val i = codec.dequeueInputBuffer(TIEMPO_ESPERA_US)
                    if (i >= 0) {
                        val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            finEntrada = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, TIEMPO_ESPERA_US)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val salida = codec.outputFormat
                    tasa = salida.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    canales = salida.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (o >= 0) {
                    if (info.size > 0) {
                        val datos = codec.getOutputBuffer(o)!!
                        datos.position(info.offset)
                        datos.limit(info.offset + info.size)
                        val cortos = datos.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val todo = ShortArray(cortos.remaining())
                        cortos.get(todo)
                        bloques += info.presentationTimeUs to ShortArray(todo.size / canales) { todo[it * canales] }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) terminado = true
                }
            }
            if (bloques.isEmpty()) return null
            val inicio = bloques.first().first
            val ultimo = bloques.last()
            val total = ((ultimo.first - inicio) * tasa / 1_000_000L).toInt() + ultimo.second.size
            val pcm = ShortArray(total)
            for ((t, datos) in bloques) {
                val desde = ((t - inicio) * tasa / 1_000_000L).toInt()
                datos.copyInto(pcm, desde.coerceIn(0, total), 0, minOf(datos.size, total - desde.coerceIn(0, total)))
            }
            return FluidezAudioDecodificado(pcm, tasa, inicio)
        } finally {
            try { codec?.stop() } catch (_: IllegalStateException) { }
            codec?.release()
            extractor.release()
        }
    }

    /**
     * Sincronía audio/video de [archivo]: detecta las marcas del audio y busca, para hasta [maximo] de las
     * [marcas] esperadas (repartidas por todo el archivo), el instante en que el video llega a su cuadro.
     * El tiempo del cuadro sale de las lecturas exactas de los cinco cuadros que rodean al esperado
     * (marcas de tiempo del contenedor) y de una recta código-tiempo, no del instante pedido.
     * Devuelve también las marcas de audio detectadas. `null` si el archivo no tiene audio.
     */
    fun sincronia(
        archivo: File,
        marcas: List<FluidezSincronia.MarcaEsperada>,
        maximo: Int,
        anchoVisible: Int,
        altoVisible: Int,
        toleranciaUs: Long = 120_000,
    ): Pair<FluidezSincroniaArchivo, List<Long>>? {
        val audio = decodificarAudio(archivo) ?: return null
        val detectadas = FluidezMarcas.detectar(audio.muestras, audio.tasa, audio.inicioUs)
        val elegidas = if (marcas.size <= maximo) marcas else List(maximo) { marcas[it * (marcas.size - 1) / (maximo - 1).coerceAtLeast(1)] }.distinct()
        val tiempos = FluidezGenerador.inspeccionar(archivo).tiemposUs.sorted()
        val instantes = ArrayList<Long?>()
        FluidezLectorCodigos(archivo, anchoVisible, altoVisible).use { lector ->
            for (marca in elegidas) {
                val centro = tiempos.indices.minByOrNull { kotlin.math.abs(tiempos[it] - marca.proyectoUs) } ?: -1
                val lecturas = ArrayList<Pair<Long, Int>>()
                for (k in (centro - 2)..(centro + 2)) {
                    if (k !in tiempos.indices) continue
                    lector.leer(tiempos[k])?.let { lecturas += tiempos[k] to it }
                }
                instantes += FluidezMarcas.instanteDeCuadro(lecturas, marca.cuadro, radio = 20)
            }
        }
        // Solo se comparan las elegidas: las marcas de más son las detectadas que exceden a todas las esperadas del archivo.
        val resultado = FluidezSincronia.comparar(elegidas.map { it.proyectoUs }, instantes, detectadas, toleranciaUs)
            .copy(marcasDeMas = (detectadas.size - marcas.size).coerceAtLeast(0))
        return resultado to detectadas
    }
}
