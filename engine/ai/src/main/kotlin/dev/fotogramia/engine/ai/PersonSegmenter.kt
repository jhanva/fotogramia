package dev.fotogramia.engine.ai

import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Segmentador de selfies (ADR-0022): probabilidad de persona por píxel. Entrada NHWC
 * [1, [height], [width], 3] con RGB en [0, 1]; salida [1, height, width, 1].
 */
class PersonSegmenter(private val model: LiteRtModel) : Closeable {

    val height: Int = model.inputShape()[1]
    val width: Int = model.inputShape()[2]

    /** Acelerador con el que se cargó el modelo. */
    val accelerator: Accelerator get() = model.accelerator

    private val input = ByteBuffer.allocateDirect(4 * width * height * 3).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(4 * width * height).order(ByteOrder.nativeOrder())

    /**
     * Segmenta [rgba] ([width] x [height] píxeles RGBA de 8 bits, filas en el orden en que
     * llegan) y escribe en [mask] la probabilidad de cada píxel en ese mismo orden.
     */
    fun segment(rgba: ByteBuffer, mask: FloatArray) {
        require(mask.size == width * height) { "Máscara de tamaño inesperado" }
        rgba.rewind()
        input.rewind()
        for (i in 0 until width * height) {
            input.putFloat((rgba.get().toInt() and 0xFF) / 255f)
            input.putFloat((rgba.get().toInt() and 0xFF) / 255f)
            input.putFloat((rgba.get().toInt() and 0xFF) / 255f)
            rgba.get()
        }
        input.rewind()
        output.rewind()
        model.run(arrayOf(input), mapOf(0 to output))
        output.rewind()
        output.asFloatBuffer().get(mask)
    }

    override fun close() = model.close()
}
