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
    private val rgbaBytes = ByteArray(4 * width * height)
    private val rgbFloats = FloatArray(3 * width * height)

    /**
     * Segmenta [rgba] ([width] x [height] píxeles RGBA de 8 bits, filas en el orden en que
     * llegan) y escribe en [mask] la probabilidad de cada píxel en ese mismo orden.
     */
    fun segment(rgba: ByteBuffer, mask: FloatArray) {
        require(mask.size == width * height) { "Máscara de tamaño inesperado" }
        // Copia en bloque a arreglos del montón en lugar de leer y escribir valor a valor en los
        // búferes directos. El resultado es idéntico (mismo valor / 255f por canal).
        rgba.rewind()
        rgba.get(rgbaBytes)
        rgbaToUnitRgb(rgbaBytes, rgbFloats)
        input.rewind()
        input.asFloatBuffer().put(rgbFloats)
        input.rewind()
        output.rewind()
        model.run(arrayOf(input), mapOf(0 to output))
        output.rewind()
        output.asFloatBuffer().get(mask)
    }

    override fun close() = model.close()
}

private val UNIT_LEVELS = FloatArray(256) { it / 255f }

/** Convierte píxeles RGBA de 8 bits en RGB de punto flotante en [0, 1], descartando el alfa. */
internal fun rgbaToUnitRgb(rgba: ByteArray, rgb: FloatArray) {
    require(rgba.size / 4 * 3 == rgb.size) { "Tamaños incompatibles" }
    var s = 0
    var d = 0
    while (d < rgb.size) {
        rgb[d] = UNIT_LEVELS[rgba[s].toInt() and 0xFF]
        rgb[d + 1] = UNIT_LEVELS[rgba[s + 1].toInt() and 0xFF]
        rgb[d + 2] = UNIT_LEVELS[rgba[s + 2].toInt() and 0xFF]
        s += 4
        d += 3
    }
}
