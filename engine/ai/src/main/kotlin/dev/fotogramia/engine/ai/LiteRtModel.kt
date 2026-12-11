package dev.fotogramia.engine.ai

import android.util.Log
import android.content.res.AssetManager
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import java.io.Closeable
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/** Dónde se ejecuta un modelo de LiteRT. */
enum class Accelerator { GPU, CPU }

/**
 * Un modelo `.tflite` cargado en LiteRT (ADR-0021). El archivo se mapea en memoria directamente
 * desde el APK, sin copiarlo. Intenta la GPU si el dispositivo es compatible y, si el delegado
 * falla al preparar el grafo, vuelve a la CPU con XNNPACK.
 */
class LiteRtModel private constructor(
    private val interpreter: Interpreter,
    private val gpu: GpuDelegate?,
    val accelerator: Accelerator,
) : Closeable {

    val inputCount: Int get() = interpreter.inputTensorCount
    val outputCount: Int get() = interpreter.outputTensorCount

    fun inputShape(index: Int = 0): IntArray = interpreter.getInputTensor(index).shape()
    fun outputShape(index: Int = 0): IntArray = interpreter.getOutputTensor(index).shape()

    /** Ejecuta con las entradas en orden y escribe cada salida en el objeto de su índice. */
    fun run(inputs: Array<Any>, outputs: Map<Int, Any>) {
        interpreter.runForMultipleInputsOutputs(inputs, outputs)
    }

    override fun close() {
        interpreter.close()
        gpu?.close()
    }

    companion object {
        private const val TAG = "FotogramiaIA"


        fun fromAsset(assets: AssetManager, spec: ModelSpec, preferGpu: Boolean = true, threads: Int = 4): LiteRtModel {
            require(spec.delivery == ModelDelivery.BUNDLED) { "${spec.id} no está empaquetado" }
            val buffer = map(assets, "${ModelManifest.ASSET_DIR}/${spec.file}")
            if (preferGpu) {
                val compatibility = CompatibilityList()
                try {
                    if (compatibility.isDelegateSupportedOnThisDevice) {
                        val delegate = GpuDelegate(compatibility.bestOptionsForThisDevice)
                        try {
                            val options = Interpreter.Options().addDelegate(delegate)
                            return LiteRtModel(Interpreter(buffer, options), delegate, Accelerator.GPU)
                        } catch (e: Exception) {
                            Log.w(TAG, "GPU no disponible para ${spec.id}, se usa la CPU", e)
                            delegate.close()
                        } catch (e: UnsatisfiedLinkError) {
                            Log.w(TAG, "GPU no disponible para ${spec.id}, se usa la CPU", e)
                            delegate.close()
                        }
                    }
                } finally {
                    compatibility.close()
                }
            }
            val options = Interpreter.Options().setNumThreads(threads).setUseXNNPACK(true)
            return LiteRtModel(Interpreter(buffer, options), null, Accelerator.CPU)
        }

        private fun map(assets: AssetManager, path: String): MappedByteBuffer =
            assets.openFd(path).use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { channel ->
                    channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }
    }
}
