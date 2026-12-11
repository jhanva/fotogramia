package dev.fotogramia.engine.export

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import java.util.zip.DeflaterOutputStream

/**
 * Foto de 200 MP como la de la cámara del S23 Ultra (Fase 5, bloque C): exportarla no debe agotar
 * la memoria. El PNG se escribe por filas para no tener el bitmap entero en la prueba.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class HugeImageExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun exportaUnaFotoDe200Megapixeles(): Unit = runBlocking {
        val png = File(context.cacheDir, "huge/200mp.png")
        writeSolidPng(png, WIDTH, HEIGHT)
        val media = MediaRef("img", Uri.fromFile(png).toString(), MediaKind.IMAGE, 0, WIDTH, HEIGHT)
        val project = Project(
            id = "huge", name = "huge", canvas = Canvas(1080, 1920), media = listOf(media),
            tracks = listOf(Track("t", TrackKind.VIDEO, listOf(Clip("c", "img", 0, 0, 2_000_000)))),
        )
        val output = File(context.cacheDir, "huge/out.mp4")
        val start = System.nanoTime()
        val outcome = Media3ExportEngine(context).export(project, output)
        Log.i("FotogramiaRendimiento", "Export de foto de ${WIDTH}x$HEIGHT: ${(System.nanoTime() - start) / 1_000_000} ms")
        // El codificador puede guardar el cuadro en horizontal con metadatos de rotación.
        assertThat(setOf(outcome.width, outcome.height)).containsExactly(1080, 1920)
        png.delete()
    }

    /** PNG RGB de un solo color escrito fila a fila con zlib. */
    private fun writeSolidPng(file: File, width: Int, height: Int) {
        file.parentFile?.mkdirs()
        DataOutputStream(file.outputStream().buffered()).use { out ->
            out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            val header = java.io.ByteArrayOutputStream().also { DataOutputStream(it).apply { writeInt(width); writeInt(height); write(byteArrayOf(8, 2, 0, 0, 0)) } }.toByteArray()
            chunk(out, "IHDR", header)
            val compressed = java.io.ByteArrayOutputStream()
            DeflaterOutputStream(compressed).use { z ->
                val row = ByteArray(1 + width * 3)
                for (x in 0 until width) {
                    row[1 + x * 3] = 120.toByte(); row[2 + x * 3] = 90.toByte(); row[3 + x * 3] = 60.toByte()
                }
                repeat(height) { z.write(row) }
            }
            chunk(out, "IDAT", compressed.toByteArray())
            chunk(out, "IEND", ByteArray(0))
        }
    }

    private fun chunk(out: DataOutputStream, type: String, data: ByteArray) {
        out.writeInt(data.size)
        val crc = CRC32()
        CheckedOutputStream(out, crc).let { checked ->
            checked.write(type.toByteArray())
            checked.write(data)
            checked.flush()
        }
        out.writeInt(crc.value.toInt())
    }

    private companion object {
        const val WIDTH = 16_320
        const val HEIGHT = 12_240
    }
}
