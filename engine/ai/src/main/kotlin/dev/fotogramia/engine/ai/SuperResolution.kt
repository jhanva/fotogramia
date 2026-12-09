package dev.fotogramia.engine.ai

import android.graphics.Bitmap
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Tesela de entrada de la superresolución: se lee [x], [y] con [size] x [size] (rellenando con
 * el borde fuera de la imagen) y se aprovecha el interior desde [keepX], [keepY] con
 * [keepWidth] x [keepHeight], en píxeles de entrada.
 */
data class Tile(val x: Int, val y: Int, val size: Int, val keepX: Int, val keepY: Int, val keepWidth: Int, val keepHeight: Int)

/** Reparto en teselas con solape, para que los bordes de cada tesela no se noten (ADR-0022). */
object Tiling {
    fun plan(width: Int, height: Int, size: Int, overlap: Int): List<Tile> {
        require(size > 2 * overlap) { "El solape no cabe en la tesela" }
        val step = size - 2 * overlap
        val tiles = mutableListOf<Tile>()
        var keepY = 0
        while (keepY < height) {
            val keepHeight = minOf(step, height - keepY)
            var keepX = 0
            while (keepX < width) {
                val keepWidth = minOf(step, width - keepX)
                tiles += Tile(keepX - overlap, keepY - overlap, size, keepX, keepY, keepWidth, keepHeight)
                keepX += step
            }
            keepY += step
        }
        return tiles
    }
}

/**
 * Real-ESRGAN general x4v3: entrada NHWC [1,128,128,3] y salida NCHW [1,3,512,512], RGB en [0, 1].
 * Amplía por teselas de 128 con 8 píxeles de solape.
 */
class SuperResolution(private val model: LiteRtModel) : Closeable {

    private val size = model.inputShape()[1]
    private val factor = model.outputShape()[2] / size
    private val input = ByteBuffer.allocateDirect(4 * size * size * 3).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(4 * 3 * size * factor * size * factor).order(ByteOrder.nativeOrder())

    val scale: Int get() = factor

    /** [source] ampliado [scale] veces; [onProgress] recibe de 0 a 1 tras cada tesela. */
    fun upscale(source: Bitmap, onProgress: (Float) -> Unit = {}, isActive: () -> Boolean = { true }): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height).also { source.getPixels(it, 0, width, 0, 0, width, height) }
        val result = Bitmap.createBitmap(width * factor, height * factor, Bitmap.Config.ARGB_8888)
        val tiles = Tiling.plan(width, height, size, OVERLAP)
        val outSize = size * factor
        val plane = outSize * outSize
        val outFloats = FloatArray(3 * plane)
        tiles.forEachIndexed { index, tile ->
            check(isActive()) { "Cancelado" }
            input.rewind()
            for (ty in 0 until size) {
                val sy = (tile.y + ty).coerceIn(0, height - 1)
                for (tx in 0 until size) {
                    val p = pixels[sy * width + (tile.x + tx).coerceIn(0, width - 1)]
                    input.putFloat(((p shr 16) and 0xFF) / 255f)
                    input.putFloat(((p shr 8) and 0xFF) / 255f)
                    input.putFloat((p and 0xFF) / 255f)
                }
            }
            input.rewind()
            output.rewind()
            model.run(arrayOf(input), mapOf(0 to output))
            output.rewind()
            output.asFloatBuffer().get(outFloats)
            val keepW = tile.keepWidth * factor
            val keepH = tile.keepHeight * factor
            val offX = (tile.keepX - tile.x) * factor
            val offY = (tile.keepY - tile.y) * factor
            val row = IntArray(keepW)
            for (y in 0 until keepH) {
                val oy = offY + y
                for (x in 0 until keepW) {
                    val o = oy * outSize + offX + x
                    row[x] = (0xFF shl 24) or (channel(outFloats[o]) shl 16) or (channel(outFloats[plane + o]) shl 8) or channel(outFloats[2 * plane + o])
                }
                result.setPixels(row, 0, keepW, tile.keepX * factor, tile.keepY * factor + y, keepW, 1)
            }
            onProgress((index + 1).toFloat() / tiles.size)
        }
        return result
    }

    private fun channel(value: Float): Int = (value * 255f + 0.5f).toInt().coerceIn(0, 255)

    override fun close() = model.close()

    companion object {
        const val OVERLAP = 8
    }
}
