package dev.fotogramia.engine.speech

import android.content.res.AssetManager
import dev.fotogramia.engine.ai.ModelDelivery
import dev.fotogramia.engine.ai.ModelManifest
import dev.fotogramia.engine.ai.ModelSpec
import java.io.Closeable
import java.io.File
import java.util.concurrent.CancellationException

/** Un tramo de texto transcrito, con tiempos relativos al inicio del audio. */
data class WhisperSegment(val startMs: Long, val endMs: Long, val text: String, val words: List<WhisperWord> = emptyList())

/**
 * Modelo whisper cargado en memoria (ADR-0021). No es seguro usar el mismo modelo desde dos hilos
 * a la vez: las transcripciones se serializan. [cancel] interrumpe la que esté en curso.
 */
class WhisperModel private constructor(private var handle: Long) : Closeable {

    private val lock = Any()
    // Protege la bandera de cancelación: cancel() no debe tocarla después de liberarla.
    private val abortLock = Any()
    @Volatile private var abortFlag = 0L
    @Volatile private var cancelRequested = false

    /**
     * Transcribe PCM mono de 16 kHz en [-1, 1]. [language] es un código ISO 639-1 o "auto".
     * Con [vadModel] whisper solo procesa los tramos con voz. Lanza [CancellationException] si se
     * llama a [cancel] durante la transcripción.
     */
    fun transcribe(
        samples: FloatArray,
        language: String = "auto",
        threads: Int = defaultThreads(),
        vadModel: File? = null,
    ): List<WhisperSegment> = synchronized(lock) {
        check(handle != 0L) { "Modelo cerrado" }
        val flag = WhisperNative.newAbortFlag()
        synchronized(abortLock) {
            cancelRequested = false
            abortFlag = flag
        }
        try {
            val count = WhisperNative.transcribe(handle, samples, language, threads, vadModel?.absolutePath, flag)
            if (count < 0) {
                if (cancelRequested) throw CancellationException("Transcripción cancelada")
                error("whisper no pudo transcribir el audio")
            }
            val times = WhisperNative.segmentTimes(handle)
            List(count) { i ->
                val start = times[i * 2]
                val end = times[i * 2 + 1]
                val words = WordAssembler.assemble(
                    WordAssembler.split(WhisperNative.tokenText(handle, i)),
                    WhisperNative.tokenTimes(handle, i),
                    start,
                    end,
                )
                WhisperSegment(start, end, WhisperNative.segmentText(handle, i).decodeToString().trim(), words)
            }
        } finally {
            synchronized(abortLock) {
                abortFlag = 0L
                WhisperNative.freeAbortFlag(flag)
            }
        }
    }

    /** Progreso de la transcripción en curso, de 0 a 100; 0 si no hay ninguna. */
    fun progress(): Int = synchronized(abortLock) {
        val flag = abortFlag
        if (flag == 0L) 0 else WhisperNative.progress(flag)
    }

    /** Pide detener la transcripción en curso; no hace nada si no hay ninguna. */
    fun cancel() = synchronized(abortLock) {
        val flag = abortFlag
        if (flag != 0L) {
            cancelRequested = true
            WhisperNative.setAbort(flag)
        }
    }

    override fun close() = synchronized(lock) {
        if (handle != 0L) {
            WhisperNative.free(handle)
            handle = 0L
        }
    }

    companion object {
        /** Carga un modelo empaquetado leyéndolo por bloques desde el APK, sin copiarlo. */
        fun fromAsset(assets: AssetManager, spec: ModelSpec): WhisperModel {
            require(spec.delivery == ModelDelivery.BUNDLED) { "${spec.id} no está empaquetado" }
            val handle = WhisperNative.initFromAsset(assets, "${ModelManifest.ASSET_DIR}/${spec.file}")
            check(handle != 0L) { "No se pudo cargar ${spec.file}" }
            return WhisperModel(handle)
        }

        /** Carga un modelo importado desde su archivo. */
        fun fromFile(file: File): WhisperModel {
            val handle = WhisperNative.initFromFile(file.absolutePath)
            check(handle != 0L) { "No se pudo cargar ${file.name}" }
            return WhisperModel(handle)
        }

        /** Capacidades de CPU con las que se compiló whisper (NEON, FP16, etc.). */
        fun systemInfo(): String = WhisperNative.systemInfo()

        /** Núcleos grandes del dispositivo, sin pasar de 4: whisper no escala más allá en móvil. */
        fun defaultThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    }
}
