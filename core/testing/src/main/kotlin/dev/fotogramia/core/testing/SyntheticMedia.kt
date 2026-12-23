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

    fun canvas(frameRate: Int = 30) = Canvas(WIDTH, HEIGHT, frameRate, 1)

    fun solidPng(context: Context, name: String, color: Int, width: Int = WIDTH, height: Int = HEIGHT): File =
        png(context, name, width, height) { it.eraseColor(color) }

    /** Imagen partida en dos mitades verticales: [left] a la izquierda y [right] a la derecha. */
    fun splitPng(context: Context, name: String, left: Int, right: Int): File = png(context, name, WIDTH, HEIGHT) { bitmap ->
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(right)
        canvas.drawRect(0f, 0f, WIDTH / 2f, HEIGHT.toFloat(), android.graphics.Paint().apply { color = left })
    }

    fun imageRef(id: String, file: File, width: Int = WIDTH, height: Int = HEIGHT) =
        MediaRef(id, Uri.fromFile(file).toString(), MediaKind.IMAGE, 0, width, height)

    private fun png(context: Context, name: String, width: Int, height: Int, paint: (Bitmap) -> Unit): File {
        val file = File(context.cacheDir, "synthetic/$name.png")
        file.parentFile!!.mkdirs()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        paint(bitmap)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    /** WAV PCM de 16 bits, mono, 44,1 kHz, con un seno de [frequencyHz] a amplitud constante. */
    fun sineWav(context: Context, name: String, durationUs: Long, frequencyHz: Double = 440.0, amplitude: Double = 0.5): File {
        val rate = 44_100
        val samples = (durationUs * rate / 1_000_000L).toInt()
        val data = java.nio.ByteBuffer.allocate(44 + samples * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVE".toByteArray())
        data.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        data.put("data".toByteArray()).putInt(samples * 2)
        for (i in 0 until samples) {
            val value = amplitude * Math.sin(2 * Math.PI * frequencyHz * i / rate)
            data.putShort((value * Short.MAX_VALUE).toInt().toShort())
        }
        val file = File(context.cacheDir, "synthetic/$name.wav")
        file.parentFile!!.mkdirs()
        file.writeBytes(data.array())
        return file
    }

    fun audioRef(id: String, file: File, durationUs: Long) =
        MediaRef(id, Uri.fromFile(file).toString(), MediaKind.AUDIO, durationUs, hasAudio = true)

    /**
     * Raíz cuadrática media (0 a 1) del audio decodificado de [file] entre [fromUs] y [toUs],
     * mezclando canales. Sirve para comprobar volumen y fundidos del export.
     */
    fun audioRms(file: File, fromUs: Long, toUs: Long): Double = measureAudio(file, fromUs, toUs).first

    /** Raíz cuadrática media de cada canal del audio de [file] entre [fromUs] y [toUs]. */
    fun audioChannelRms(file: File, fromUs: Long, toUs: Long): DoubleArray = measureAudio(file, fromUs, toUs).second

    private fun measureAudio(file: File, fromUs: Long, toUs: Long): Pair<Double, DoubleArray> {
        val extractor = android.media.MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        val index = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)!!.startsWith("audio/")
        }
        val format = extractor.getTrackFormat(index)
        extractor.selectTrack(index)
        val codec = android.media.MediaCodec.createDecoderByType(format.getString(android.media.MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
        val channels = format.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
        val rate = format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
        var sum = 0.0
        var count = 0L
        val channelSums = DoubleArray(channels)
        val info = android.media.MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        while (!outputDone) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(10_000)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)!!
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, 10_000)
            if (outIndex >= 0) {
                val buffer = codec.getOutputBuffer(outIndex)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                val frames = buffer.remaining() / channels
                for (frame in 0 until frames) {
                    val timeUs = info.presentationTimeUs + frame * 1_000_000L / rate
                    if (timeUs < fromUs || timeUs >= toUs) continue
                    var mixed = 0.0
                    for (c in 0 until channels) {
                        val v = buffer.get(frame * channels + c) / 32768.0
                        mixed += v
                        channelSums[c] += v * v
                    }
                    mixed /= channels
                    sum += mixed * mixed
                    count++
                }
                codec.releaseOutputBuffer(outIndex, false)
                if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
        codec.stop()
        codec.release()
        extractor.release()
        val rms = if (count == 0L) 0.0 else Math.sqrt(sum / count)
        Log.i("FotogramiaPoc", "${file.name} rms[$fromUs, $toUs) = $rms ($count muestras)")
        return rms to DoubleArray(channels) { c -> if (count == 0L) 0.0 else Math.sqrt(channelSums[c] / count) }
    }

    /** Video de color sólido creado con el propio motor a partir de una imagen, a [frameRate] cuadros por segundo. */
    suspend fun solidVideo(context: Context, name: String, color: Int, durationUs: Long, frameRate: Int = 30): File {
        val png = solidPng(context, name, color)
        val media = MediaRef("img", Uri.fromFile(png).toString(), MediaKind.IMAGE, durationUs, WIDTH, HEIGHT)
        val project = Project(
            id = "synthetic-$name",
            name = name,
            canvas = canvas(frameRate),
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

    /** Cuadro más cercano a [timeUs], para leer muchos píxeles sin volver a decodificar. */
    fun frameAt(file: File, timeUs: Long): Bitmap {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            return retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: error("No se pudo extraer el cuadro en $timeUs us")
        } finally {
            retriever.release()
        }
    }

    /** Imagen partida en cuadrantes de izquierda y derecha con colores propios. */
    fun quadPng(context: Context, name: String, topLeft: Int, topRight: Int, bottomLeft: Int, bottomRight: Int): File =
        png(context, name, WIDTH, HEIGHT) { bitmap ->
            val canvas = android.graphics.Canvas(bitmap)
            val paint = android.graphics.Paint()
            fun rect(color: Int, l: Float, t: Float) {
                paint.color = color
                canvas.drawRect(l, t, l + WIDTH / 2f, t + HEIGHT / 2f, paint)
            }
            rect(topLeft, 0f, 0f)
            rect(topRight, WIDTH / 2f, 0f)
            rect(bottomLeft, 0f, HEIGHT / 2f)
            rect(bottomRight, WIDTH / 2f, HEIGHT / 2f)
        }

    fun describe(color: Int) = "rgb(${Color.red(color)}, ${Color.green(color)}, ${Color.blue(color)})"
}
