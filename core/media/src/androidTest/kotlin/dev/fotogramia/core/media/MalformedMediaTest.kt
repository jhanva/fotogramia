package dev.fotogramia.core.media

import android.graphics.Color
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes

/**
 * Archivos malformados o manipulados al importar (Fase 5, bloque B): el probe siempre responde con
 * [MediaProbeException] y un mensaje, nunca con otra excepción que cierre la app.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class MalformedMediaTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val probe = ContentMediaProbe(context)
    private val dir = File(context.cacheDir, "malformed").apply { mkdirs() }

    private suspend fun failure(file: File): Throwable? = runCatching { probe.probe(Uri.fromFile(file), "x") }.exceptionOrNull()

    @Test
    fun archivos_vacios_basura_y_truncados_fallan_con_mensaje() = runTest(timeout = 2.minutes) {
        val video = SyntheticMedia.solidVideo(context, "malformed-src", Color.BLUE, 1_000_000)
        val bytes = video.readBytes()
        val cases = mapOf(
            "vacio.mp4" to ByteArray(0),
            "basura.mp4" to Random(7).nextBytes(256 * 1024),
            "truncado.mp4" to bytes.copyOf(bytes.size / 3),
            "cabecera.mp4" to bytes.copyOf(64),
            "basura.png" to Random(8).nextBytes(4096),
            "basura.m4a" to Random(9).nextBytes(4096),
            "texto.jpg" to "no soy una imagen".toByteArray(),
        )
        for ((name, content) in cases) {
            val file = File(dir, name).apply { writeBytes(content) }
            val error = failure(file)
            assertWithMessage(name).that(error).isInstanceOf(MediaProbeException::class.java)
        }
    }

    @Test
    fun imagen_con_dimensiones_enormes_se_rechaza_sin_reservar_memoria() = runTest {
        val file = File(dir, "enorme.png").apply { writeBytes(pngHeader(40_000, 40_000)) }
        val error = failure(file)
        assertThat(error).isInstanceOf(MediaProbeException::class.java)
    }

    @Test
    fun uri_de_origen_no_admitido_se_rechaza() = runTest {
        val error = runCatching { probe.probe(Uri.parse("https://example.com/video.mp4"), "x") }.exceptionOrNull()
        assertThat(error).isInstanceOf(MediaProbeException::class.java)
    }

    @Test
    fun uri_de_contenido_inexistente_falla_con_mensaje() = runTest {
        val error = runCatching { probe.probe(Uri.parse("content://media/external/video/media/999999999"), "x") }.exceptionOrNull()
        assertThat(error).isInstanceOf(MediaProbeException::class.java)
    }

    /** Firma PNG, IHDR válido con [width] x [height] y sin datos de imagen. */
    private fun pngHeader(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        data.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        val chunk = ByteArrayOutputStream().also { DataOutputStream(it).apply { writeInt(width); writeInt(height); write(byteArrayOf(8, 6, 0, 0, 0)) } }.toByteArray()
        data.writeInt(chunk.size)
        val typed = "IHDR".toByteArray() + chunk
        data.write(typed)
        data.writeInt(CRC32().apply { update(typed) }.value.toInt())
        return out.toByteArray()
    }
}
