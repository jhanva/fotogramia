package dev.fotogramia.core.media

import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * Miniaturas con medios sintéticos: tiempo en frío y en caché, peticiones simultáneas del mismo
 * cuadro (como cuando la línea de tiempo y el panel de filtros piden lo mismo) y bytes que ocupa
 * cada miniatura en memoria. Deja los números en el registro con la etiqueta PERF.
 */
@RunWith(AndroidJUnit4::class)
class ThumbnailPerfTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun videoEnFrioYEnCache() = runBlocking {
        val file = SyntheticMedia.solidVideo(context, "miniaturas-video", Color.rgb(200, 60, 40), 6_000_000)
        val media = SyntheticMedia.videoRef("v", file, 6_000_000)
        val cache = ThumbnailCache(context)
        try {
            val cold = (0 until 12).map { i ->
                val start = SystemClock.elapsedRealtimeNanos()
                val bitmap = cache.frame(media, i * 500_000L, HEIGHT_PX)
                assertThat(bitmap).isNotNull()
                (SystemClock.elapsedRealtimeNanos() - start) / 1e6
            }
            val warm = (0 until 12).map { i ->
                val start = SystemClock.elapsedRealtimeNanos()
                cache.frame(media, i * 500_000L, HEIGHT_PX)
                (SystemClock.elapsedRealtimeNanos() - start) / 1e6
            }
            report("miniatura video frío", cold)
            report("miniatura video caché", warm)
        } finally {
            cache.release()
        }
    }

    @Test
    fun imagenGrandeTamanoYSimultaneas() = runBlocking {
        val png = SyntheticMedia.solidPng(context, "miniatura-grande", Color.rgb(30, 140, 220), 4000, 3000)
        val media = MediaRef("i", Uri.fromFile(png).toString(), MediaKind.IMAGE, 0, 4000, 3000)
        val cache = ThumbnailCache(context)
        try {
            val start = SystemClock.elapsedRealtimeNanos()
            // Ocho peticiones simultáneas del mismo cuadro: deberían decodificar una sola vez.
            val bitmaps = (0 until 8).map { async { cache.frame(media, 0, HEIGHT_PX) } }.awaitAll()
            val ms = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
            val bitmap = checkNotNull(bitmaps.first())
            val distinct = bitmaps.distinctBy { System.identityHashCode(it) }.size
            Log.w(
                TAG,
                String.format(
                    Locale.ROOT, "miniatura imagen 4000x3000: 8 simultáneas en %.1fms, decodificaciones distintas=%d, %dx%d, %d KB",
                    ms, distinct, bitmap.width, bitmap.height, bitmap.byteCount / 1024,
                ),
            )
            assertThat(bitmap.height).isAtLeast(HEIGHT_PX)
        } finally {
            cache.release()
        }
    }

    private fun report(label: String, times: List<Double>) {
        val sorted = times.sorted()
        Log.w(TAG, String.format(Locale.ROOT, "%s: n=%d p50=%.2fms p90=%.2fms max=%.2fms", label, sorted.size, sorted[sorted.size / 2], sorted[((sorted.size - 1) * 0.9).toInt()], sorted.last()))
    }

    private companion object {
        const val TAG = "PERF"
        const val HEIGHT_PX = 144
    }
}
