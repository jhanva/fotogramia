package dev.fotogramia.core.testing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.media3.common.util.UnstableApi
import dev.fotogramia.engine.export.Media3ExportEngine
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import java.io.File

/** Clips sintéticos reproducibles generados en el dispositivo; nunca se versionan medios. */
@UnstableApi
object SyntheticMedia {

    const val WIDTH = 640
    const val HEIGHT = 360

    fun canvas() = Canvas(WIDTH, HEIGHT, 30, 1)

    fun solidPng(context: Context, name: String, color: Int): File {
        val file = File(context.cacheDir, "synthetic/$name.png")
        file.parentFile!!.mkdirs()
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    /** Video de color sólido creado con el propio motor a partir de una imagen. */
    suspend fun solidVideo(context: Context, name: String, color: Int, durationUs: Long): File {
        val png = solidPng(context, name, color)
        val media = MediaRef("img", Uri.fromFile(png).toString(), MediaKind.IMAGE, durationUs, WIDTH, HEIGHT)
        val project = Project(
            id = "synthetic-$name",
            name = name,
            canvas = canvas(),
            media = listOf(media),
            tracks = listOf(
                Track("t", TrackKind.VIDEO, listOf(Clip("c", "img", 0, 0, durationUs))),
            ),
        )
        val output = File(context.cacheDir, "synthetic/$name.mp4")
        Media3ExportEngine(context).export(project, output)
        return output
    }

    fun videoRef(id: String, file: File, durationUs: Long) =
        MediaRef(id, Uri.fromFile(file).toString(), MediaKind.VIDEO, durationUs, WIDTH, HEIGHT)

    /** Color del píxel en coordenadas relativas del cuadro más cercano a [timeUs]. */
    fun pixelAt(file: File, timeUs: Long, relX: Float, relY: Float): Int {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val frame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: error("No se pudo extraer el cuadro en $timeUs us")
            val color = frame.getPixel((frame.width * relX).toInt(), (frame.height * relY).toInt())
            frame.recycle()
            Log.i("FotogramiaPoc", "${file.name} t=${timeUs}us x=$relX -> ${describe(color)}")
            return color
        } finally {
            retriever.release()
        }
    }

    fun describe(color: Int) = "rgb(${Color.red(color)}, ${Color.green(color)}, ${Color.blue(color)})"
}
