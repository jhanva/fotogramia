package dev.fotogramia.engine.playback

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES20
import androidx.media3.common.util.UnstableApi
import dev.fotogramia.engine.export.DeviceCodecs
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/*
 * Fuente sintética con movimiento para medir la fluidez (fase 3). Se genera en el propio dispositivo
 * con el codificador de hardware: cada cuadro se dibuja con GLES sobre la superficie de entrada del
 * codificador y lleva su marca de tiempo exacta (eglPresentationTimeANDROID), así la cadencia de la
 * fuente es la nominal. Cada cuadro lleva en la banda superior su índice (FluidezCodigo), que es lo
 * que permite saber, desde el visor, qué cuadro de la fuente se está mostrando. Con audio, una pista
 * AAC lleva una marca cada medio segundo (FluidezAudio) que permite medir la sincronía audio/video
 * sobre archivo. Con rotación 90, los cuadros se guardan apaisados y el contenedor declara el giro,
 * como una toma vertical de un teléfono. Nunca se versiona.
 */

/** Formato de la fuente sintética. [gopSegundos] es el intervalo entre cuadros clave. */
internal data class FluidezPerfil(
    val id: String,
    val mime: String,
    val ancho: Int,
    val alto: Int,
    val fps: Int,
    val bitrate: Int,
    val gopSegundos: Int,
    /** Giro que declara el contenedor, en grados en sentido horario (0 o 90); los cuadros se guardan sin girar. */
    val rotacion: Int = 0,
    /** La fuente lleva una pista de audio con una marca cada medio segundo. */
    val audio: Boolean = false,
) {
    val etiqueta: String
        get() = "${mime.removePrefix("video/")} ${ancho}x$alto@$fps ${bitrate / 1_000_000}Mbps GOP ${gopSegundos}s" +
            (if (rotacion != 0) " rot$rotacion" else "") + (if (audio) " +audio" else "")
    val usPorCuadro: Double get() = 1_000_000.0 / fps

    /** Ancho que se ve en pantalla, tras el giro. */
    val anchoVisible: Int get() = if (rotacion % 180 == 0) ancho else alto
    val altoVisible: Int get() = if (rotacion % 180 == 0) alto else ancho
}

/** Resultado de elegir el formato: [motivo] explica por qué no es el solicitado, o `null` si lo es. */
internal data class FluidezSeleccion(val perfil: FluidezPerfil, val solicitado: String, val motivo: String?)

internal object FluidezPerfiles {
    const val HEVC = "video/hevc"
    const val AVC = "video/avc"

    fun hevc4k60(bitrate: Int, gop: Int) = FluidezPerfil("hevc4k60", HEVC, 3840, 2160, 60, bitrate, gop)
    fun avc4k60(bitrate: Int, gop: Int) = FluidezPerfil("avc4k60", AVC, 3840, 2160, 60, bitrate, gop)
    fun hevc4k30(bitrate: Int, gop: Int) = FluidezPerfil("hevc4k30", HEVC, 3840, 2160, 30, bitrate / 2, gop)
    fun hevc1080p60(bitrate: Int, gop: Int) = FluidezPerfil("hevc1080p60", HEVC, 1920, 1080, 60, bitrate / 3, gop)

    /**
     * Escalera de alternativas, de la pedida a la más modesta. El objetivo es HEVC 4K60; si el
     * dispositivo no puede codificarlo y decodificarlo se usa, en este orden, AVC 4K60, HEVC 4K30 y
     * HEVC 1080p60, y el informe lo dice. Con [estricto] no hay alternativas.
     */
    fun elegir(solicitado: String?, bitrate: Int, gop: Int, estricto: Boolean): FluidezSeleccion? {
        val escalera = listOf(hevc4k60(bitrate, gop), avc4k60(bitrate, gop), hevc4k30(bitrate, gop), hevc1080p60(bitrate, gop))
        val pedido = escalera.firstOrNull { it.id == solicitado } ?: escalera.first()
        val nombre = solicitado ?: pedido.id
        if (soportado(pedido)) return FluidezSeleccion(pedido, nombre, null)
        if (estricto) return null
        val alternativa = escalera.drop(escalera.indexOf(pedido) + 1).firstOrNull { soportado(it) } ?: return null
        return FluidezSeleccion(alternativa, nombre, "el dispositivo no codifica y decodifica ${pedido.etiqueta}")
    }

    /** Hay codificador (para generar la fuente) y decodificador (para reproducirla) de ese formato. */
    fun soportado(perfil: FluidezPerfil): Boolean =
        DeviceCodecs.canEncode(perfil.mime, perfil.ancho, perfil.alto, perfil.fps.toDouble()) &&
            puedeDecodificar(perfil.mime, perfil.ancho, perfil.alto, perfil.fps.toDouble())

    private fun puedeDecodificar(mime: String, ancho: Int, alto: Int, fps: Double): Boolean =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            if (info.isEncoder || info.supportedTypes.none { it.equals(mime, ignoreCase = true) }) return@any false
            val video = info.getCapabilitiesForType(mime).videoCapabilities ?: return@any false
            video.areSizeAndRateSupported(ancho, alto, fps) || video.areSizeAndRateSupported(alto, ancho, fps)
        }
}

/** Lo que se sabe de un archivo de video tras recorrerlo con [MediaExtractor]. */
internal data class FluidezInspeccion(
    val mime: String,
    /** Tamaño de los cuadros tal como se guardan (sin el giro del contenedor). */
    val ancho: Int,
    val alto: Int,
    val muestras: Int,
    val duracionUs: Long,
    /** Marcas de las muestras clave (inicio de cada GOP), ordenadas. */
    val clavesUs: LongArray,
    /** Giro que declara el contenedor, en grados en sentido horario. */
    val rotacion: Int = 0,
    val tieneAudio: Boolean = false,
    /** Marcas de todas las muestras de video, en orden de lectura. */
    val tiemposUs: LongArray = LongArray(0),
) {
    val anchoVisible: Int get() = if (rotacion % 180 == 0) ancho else alto
    val altoVisible: Int get() = if (rotacion % 180 == 0) alto else ancho
}

@UnstableApi
internal object FluidezGenerador {

    /** Genera la fuente en [salida] (a un temporal que luego se renombra) y devuelve su inspección. */
    fun generar(perfil: FluidezPerfil, segundos: Int, salida: File, nombreCodec: (String) -> Unit = {}): FluidezInspeccion {
        salida.parentFile?.mkdirs()
        val temporal = File(salida.parentFile, salida.name + ".parcial")
        temporal.delete()
        val total = segundos * perfil.fps
        val formato = MediaFormat.createVideoFormat(perfil.mime, perfil.ancho, perfil.alto).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, perfil.bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, perfil.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, perfil.gopSegundos)
            // Sin cuadros B: así lo graban casi todos los teléfonos y el orden de salida es el de entrada.
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        }
        val codec = MediaCodec.createEncoderByType(perfil.mime)
        nombreCodec(codec.name)
        val muxer = MediaMuxer(temporal.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        if (perfil.rotacion != 0) muxer.setOrientationHint(perfil.rotacion)
        val compartido = MuxerCompartido(muxer, pistas = if (perfil.audio) 2 else 1)
        var egl: EglEntrada? = null
        var vaciador: Thread? = null
        var audio: Thread? = null
        var falla: Throwable? = null
        try {
            codec.configure(formato, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val entrada = codec.createInputSurface()
            codec.start()
            if (perfil.audio) {
                audio = Thread {
                    try {
                        codificarAudio(segundos, compartido)
                    } catch (t: Throwable) {
                        falla = t
                        compartido.abortar()
                    }
                }.apply { name = "fluidez-audio"; start() }
            }
            // Un hilo aparte vacía el codificador: si no, eglSwapBuffers se bloquearía con la cola llena.
            vaciador = Thread {
                try {
                    vaciar(codec, compartido)
                } catch (t: Throwable) {
                    falla = t
                    compartido.abortar()
                }
            }.apply { name = "fluidez-vaciador"; start() }
            egl = EglEntrada(entrada, perfil.ancho, perfil.alto)
            // Con giro la escena se dibuja en la orientación de pantalla y se guarda apaisada.
            val lienzo: FluidezLienzo = if (perfil.rotacion == 90) FluidezLienzoRotado90(egl) else egl
            for (cuadro in 0 until total) {
                FluidezEscena.dibujar(lienzo, cuadro)
                egl.presentar(cuadro * 1_000_000_000L / perfil.fps)
            }
            codec.signalEndOfInputStream()
            vaciador.join(TIEMPO_VACIADO_MS)
            check(!vaciador.isAlive) { "El codificador no terminó de vaciarse" }
            audio?.join(TIEMPO_VACIADO_MS)
            check(audio?.isAlive != true) { "El codificador de audio no terminó de vaciarse" }
            falla?.let { throw IllegalStateException("Falló el codificador de la fuente", it) }
            muxer.stop()
        } finally {
            egl?.liberar()
            try { codec.stop() } catch (_: IllegalStateException) { }
            codec.release()
            try { muxer.release() } catch (_: IllegalStateException) { }
        }
        salida.delete()
        check(temporal.renameTo(salida)) { "No se pudo guardar la fuente sintética" }
        return inspeccionar(salida)
    }

    /** El muxer se arranca cuando todas las pistas dieron su formato, y se escribe de a un hilo. */
    private class MuxerCompartido(private val muxer: MediaMuxer, pistas: Int) {
        private val formatos = CountDownLatch(pistas)
        private var iniciado = false

        @Volatile
        private var abortado = false

        fun agregar(formato: MediaFormat): Int {
            val pista = synchronized(muxer) { muxer.addTrack(formato) }
            formatos.countDown()
            check(formatos.await(TIEMPO_FORMATOS_S, TimeUnit.SECONDS) && !abortado) { "Faltó el formato de una pista del archivo" }
            synchronized(muxer) {
                if (!iniciado) {
                    muxer.start()
                    iniciado = true
                }
            }
            return pista
        }

        fun escribir(pista: Int, datos: ByteBuffer, info: MediaCodec.BufferInfo) {
            synchronized(muxer) { muxer.writeSampleData(pista, datos, info) }
        }

        /** Si una pista falla, las demás dejan de esperar su formato. */
        fun abortar() {
            abortado = true
            while (formatos.count > 0) formatos.countDown()
        }
    }

    private fun vaciar(codec: MediaCodec, muxer: MuxerCompartido) {
        val info = MediaCodec.BufferInfo()
        var pista = -1
        while (true) {
            val indice = codec.dequeueOutputBuffer(info, 10_000)
            if (indice == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                pista = muxer.agregar(codec.outputFormat)
            } else if (indice >= 0) {
                val datos = codec.getOutputBuffer(indice)!!
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                if (info.size > 0 && pista >= 0) {
                    datos.position(info.offset)
                    datos.limit(info.offset + info.size)
                    muxer.escribir(pista, datos, info)
                }
                codec.releaseOutputBuffer(indice, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
    }

    /** Codifica a AAC el audio sintético de [FluidezAudio] de [segundos] y lo escribe en el muxer. */
    private fun codificarAudio(segundos: Int, muxer: MuxerCompartido) {
        val tasa = FluidezAudio.TASA
        val formato = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, tasa, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            codec.configure(formato, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val totalMuestras = segundos.toLong() * tasa
            var enviadas = 0L
            var finEntrada = false
            var terminado = false
            var pista = -1
            val info = MediaCodec.BufferInfo()
            while (!terminado) {
                if (!finEntrada) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buffer = codec.getInputBuffer(i)!!
                        buffer.clear()
                        val n = minOf((buffer.capacity() / 2).toLong(), totalMuestras - enviadas).toInt()
                        val marcaUs = enviadas * 1_000_000L / tasa
                        if (n <= 0) {
                            codec.queueInputBuffer(i, 0, 0, marcaUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            finEntrada = true
                        } else {
                            buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(FluidezAudio.generar(enviadas, n))
                            codec.queueInputBuffer(i, 0, n * 2, marcaUs, 0)
                            enviadas += n
                        }
                    }
                }
                val salida = codec.dequeueOutputBuffer(info, 10_000)
                if (salida == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    pista = muxer.agregar(codec.outputFormat)
                } else if (salida >= 0) {
                    val datos = codec.getOutputBuffer(salida)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && pista >= 0) {
                        datos.position(info.offset)
                        datos.limit(info.offset + info.size)
                        muxer.escribir(pista, datos, info)
                    }
                    codec.releaseOutputBuffer(salida, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) terminado = true
                }
            }
        } finally {
            try { codec.stop() } catch (_: IllegalStateException) { }
            codec.release()
        }
    }

    /** Recorre el video de [archivo]: formato, número de muestras, marcas de las muestras clave y giro. */
    fun inspeccionar(archivo: File): FluidezInspeccion {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(archivo.absolutePath)
            val pistas = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            val pista = pistas.indexOfFirst { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            check(pista >= 0) { "El archivo no tiene video" }
            val formato = pistas[pista]
            val tieneAudio = pistas.any { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            extractor.selectTrack(pista)
            val claves = ArrayList<Long>()
            val tiempos = ArrayList<Long>()
            var muestras = 0
            var ultimo = 0L
            while (extractor.sampleTime >= 0) {
                if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) claves += extractor.sampleTime
                ultimo = extractor.sampleTime
                tiempos += ultimo
                muestras++
                extractor.advance()
            }
            return FluidezInspeccion(
                formato.getString(MediaFormat.KEY_MIME)!!,
                formato.getInteger(MediaFormat.KEY_WIDTH),
                formato.getInteger(MediaFormat.KEY_HEIGHT),
                muestras,
                ultimo,
                claves.toLongArray(),
                rotacion = if (formato.containsKey(MediaFormat.KEY_ROTATION)) formato.getInteger(MediaFormat.KEY_ROTATION) else 0,
                tieneAudio = tieneAudio,
                tiemposUs = tiempos.toLongArray(),
            )
        } finally {
            extractor.release()
        }
    }

    /** Superficie EGL sobre la entrada del codificador; dibuja con scissor y clear, sin shaders. */
    private class EglEntrada(entrada: android.view.Surface, override val ancho: Int, override val alto: Int) : FluidezLienzo {
        private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val contexto: android.opengl.EGLContext
        private val superficie: android.opengl.EGLSurface
        private val superficieEntrada = entrada

        init {
            check(display != EGL14.EGL_NO_DISPLAY) { "Sin pantalla EGL" }
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1)) { "No se pudo iniciar EGL" }
            val atributos = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
            )
            val configuraciones = arrayOfNulls<EGLConfig>(1)
            val cantidad = IntArray(1)
            check(EGL14.eglChooseConfig(display, atributos, 0, configuraciones, 0, 1, cantidad, 0) && cantidad[0] > 0) { "Sin configuración EGL grabable" }
            contexto = EGL14.eglCreateContext(display, configuraciones[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            superficie = EGL14.eglCreateWindowSurface(display, configuraciones[0], entrada, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, superficie, superficie, contexto)) { "No se pudo activar el contexto EGL" }
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        }

        override fun rect(x: Int, y: Int, w: Int, h: Int, argb: Int) {
            if (w <= 0 || h <= 0) return
            GLES20.glScissor(x, alto - y - h, w, h)
            GLES20.glClearColor(
                ((argb shr 16) and 255) / 255f, ((argb shr 8) and 255) / 255f, (argb and 255) / 255f, 1f,
            )
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        }

        fun presentar(marcaNs: Long) {
            EGLExt.eglPresentationTimeANDROID(display, superficie, marcaNs)
            check(EGL14.eglSwapBuffers(display, superficie)) { "eglSwapBuffers falló" }
        }

        fun liberar() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, superficie)
            EGL14.eglDestroyContext(display, contexto)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(display)
            superficieEntrada.release()
        }
    }

    private const val TIEMPO_VACIADO_MS = 120_000L
    private const val TIEMPO_FORMATOS_S = 30L
}
