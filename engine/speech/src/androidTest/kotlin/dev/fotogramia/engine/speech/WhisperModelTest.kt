package dev.fotogramia.engine.speech

import android.content.Context
import android.os.Debug
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.ai.AndroidModelStore
import dev.fotogramia.engine.ai.ModelIds
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * whisper.cpp en el dispositivo con el modelo empaquetado. La voz de prueba es sintética: la
 * genera el motor de texto a voz del sistema, sin conexión; si no hay voz en español, esa prueba
 * se omite.
 */
@RunWith(AndroidJUnit4::class)
class WhisperModelTest {

    @Test
    fun informaLasCapacidadesDeCpu() {
        val info = WhisperModel.systemInfo()
        Log.i(TAG, "whisper: $info")
        assertThat(info).isNotEmpty()
    }

    @Test
    fun conVadElSilencioNoProduceTexto() {
        val silence = FloatArray(SAMPLE_RATE * 3)
        val segments = model.transcribe(silence, language = "es", vadModel = vad)
        assertThat(segments.joinToString(" ") { it.text }.trim()).isEmpty()
    }

    @Test
    fun transcribeVozSinteticaEnEspanol() {
        val speech = synthesize("Hola, esta es una prueba de subtítulos automáticos.")
        assumeTrue("Sin voz en español en el motor de texto a voz", speech != null)
        val audio = speech!!
        val start = System.nanoTime()
        val segments = model.transcribe(audio, language = "es", vadModel = vad)
        val ms = (System.nanoTime() - start) / 1_000_000
        val text = segments.joinToString(" ") { it.text }
        val seconds = audio.size / SAMPLE_RATE.toDouble()
        Log.i(TAG, "\"$text\": ${"%.1f".format(seconds)} s de audio en $ms ms (factor ${"%.2f".format(ms / 1000.0 / seconds)})")
        assertThat(text.lowercase(Locale.ROOT)).contains("prueba")
        segments.forEach { segment ->
            assertThat(segment.endMs).isAtLeast(segment.startMs)
            assertThat(segment.endMs).isAtMost((seconds * 1000).toLong() + 500)
        }
        // Palabras con tiempos (karaoke, ADR-0022): en orden, dentro de su segmento, y forman el texto.
        val words = segments.flatMap { it.words }
        Log.i(TAG, "Palabras: ${words.joinToString { "${it.text}@${it.startMs}-${it.endMs}" }}")
        assertThat(words.size).isAtLeast(5)
        assertThat(words.map { it.startMs }).isInOrder()
        segments.forEach { segment ->
            segment.words.forEach { word ->
                assertThat(word.startMs).isAtLeast(segment.startMs)
                assertThat(word.endMs).isAtMost(segment.endMs)
            }
        }
        assertThat(words.joinToString(" ") { it.text }.lowercase(Locale.ROOT)).contains("prueba")
    }

    @Test
    fun cancelarDetieneLaTranscripcion() {
        val noise = Random(7).let { random -> FloatArray(SAMPLE_RATE * 30) { random.nextFloat() * 0.6f - 0.3f } }
        val error = AtomicReference<Throwable?>()
        val worker = Thread {
            try {
                model.transcribe(noise, language = "es")
            } catch (e: Throwable) {
                error.set(e)
            }
        }
        worker.start()
        Thread.sleep(500)
        val cancelledAt = System.nanoTime()
        model.cancel()
        worker.join(30_000)
        val ms = (System.nanoTime() - cancelledAt) / 1_000_000
        Log.i(TAG, "cancelado en $ms ms")
        assertThat(worker.isAlive).isFalse()
        assertThat(error.get()).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun unTonoSinVadNoRompeElMotor() {
        val tone = FloatArray(SAMPLE_RATE * 2) { i -> (0.2 * sin(2 * PI * 440 * i / SAMPLE_RATE)).toFloat() }
        model.transcribe(tone, language = "es")
    }

    /** Voz sintética del motor del sistema, en PCM mono de 16 kHz. */
    private fun synthesize(text: String): FloatArray? {
        val ready = CountDownLatch(1)
        val status = AtomicReference<Int>()
        val tts = TextToSpeech(context) { status.set(it); ready.countDown() }
        try {
            if (!ready.await(15, TimeUnit.SECONDS) || status.get() != TextToSpeech.SUCCESS) return null
            val available = tts.setLanguage(Locale.forLanguageTag("es-ES"))
            if (available < TextToSpeech.LANG_AVAILABLE) return null
            val file = File(context.cacheDir, "tts.wav")
            val done = CountDownLatch(1)
            val ok = AtomicReference(false)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) { ok.set(true); done.countDown() }
                @Deprecated("API antigua")
                override fun onError(utteranceId: String?) { done.countDown() }
            })
            tts.synthesizeToFile(text, null, file, "prueba")
            if (!done.await(30, TimeUnit.SECONDS) || !ok.get()) return null
            return Wav.read(file).let { Wav.resample(it.samples, it.sampleRate, SAMPLE_RATE) }.also { file.delete() }
        } finally {
            tts.shutdown()
        }
    }

    /** Lectura mínima de WAV PCM de 16 bits. */
    private object Wav {
        class Audio(val samples: FloatArray, val sampleRate: Int)

        fun read(file: File): Audio {
            val buffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            buffer.position(12)
            var sampleRate = 0
            var channels = 1
            while (buffer.remaining() >= 8) {
                val id = ByteArray(4).also { buffer.get(it) }.decodeToString()
                val size = buffer.int
                when (id) {
                    "fmt " -> {
                        val start = buffer.position()
                        check(buffer.short.toInt() == 1) { "WAV no PCM" }
                        channels = buffer.short.toInt()
                        sampleRate = buffer.int
                        buffer.position(start + size)
                    }
                    "data" -> {
                        val frames = minOf(size, buffer.remaining()) / 2 / channels
                        val samples = FloatArray(frames) {
                            val first = buffer.short / 32768f
                            repeat(channels - 1) { buffer.short }
                            first
                        }
                        return Audio(samples, sampleRate)
                    }
                    else -> buffer.position(buffer.position() + size)
                }
            }
            error("WAV sin datos")
        }

        fun resample(samples: FloatArray, from: Int, to: Int): FloatArray {
            if (from == to) return samples
            val ratio = from.toDouble() / to
            return FloatArray((samples.size / ratio).toInt()) { i ->
                val position = i * ratio
                val index = position.toInt()
                val next = minOf(index + 1, samples.lastIndex)
                val fraction = (position - index).toFloat()
                samples[index] * (1 - fraction) + samples[next] * fraction
            }
        }
    }

    companion object {
        private const val TAG = "WhisperModelTest"
        private const val SAMPLE_RATE = 16_000

        private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
        private lateinit var model: WhisperModel
        private lateinit var vad: File

        @BeforeClass @JvmStatic
        fun load() {
            val store = AndroidModelStore.create(context)
            val before = Debug.getNativeHeapAllocatedSize()
            val start = System.nanoTime()
            model = WhisperModel.fromAsset(context.assets, store.manifest.byId(ModelIds.WHISPER_BASE))
            val ms = (System.nanoTime() - start) / 1_000_000
            val mb = (Debug.getNativeHeapAllocatedSize() - before) / (1024 * 1024)
            Log.i(TAG, "whisper base cargado en $ms ms, memoria nativa +$mb MB")
            vad = AndroidModelStore.bundledFile(context, store.manifest.byId(ModelIds.SILERO_VAD))
        }

        @AfterClass @JvmStatic
        fun release() {
            model.close()
        }
    }
}
