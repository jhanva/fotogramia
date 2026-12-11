package dev.fotogramia.core.testing

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/**
 * Regresión visual (Fase 5, bloque E): compara una imagen con su referencia guardada en
 * `src/androidTest/assets/golden/<nombre>.png` del módulo. Las referencias se tomaron en el
 * S23 Ultra; en otro teléfono cambian fuentes y densidad, y no son comparables.
 *
 * Con el argumento de instrumentación `goldenRecord=true` no compara: guarda la imagen nueva en
 * `files/golden/` del APK de prueba para copiarla al repositorio (ver docs/TESTING.md). Si una
 * comparación falla, deja allí la imagen obtenida y un mapa de diferencias.
 */
object Golden {

    private const val TAG = "FotogramiaGolden"
    private const val SIDE_STRIP_DP = 8f

    private val recording: Boolean
        get() = InstrumentationRegistry.getArguments().getString("goldenRecord") == "true"

    private val outputDir: File
        get() = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "golden").apply { mkdirs() }

    /**
     * Falla si más de [maxBadFraction] de los píxeles difiere en más de [maxChannelDiff] en algún
     * canal. La tolerancia por canal absorbe el suavizado de bordes; la fracción, cambios mínimos.
     */
    fun check(name: String, image: Bitmap, maxChannelDiff: Int = 16, maxBadFraction: Double = 0.001) {
        val actual = maskSystemAreas(image)
        if (recording) {
            save(File(outputDir, "$name.png"), actual)
            Log.i(TAG, "Referencia grabada: $name (${actual.width}x${actual.height})")
            return
        }
        val expected = load(name) ?: run {
            save(File(outputDir, "$name.png"), actual)
            throw AssertionError("Falta la referencia golden/$name.png; graba con goldenRecord=true")
        }
        if (expected.width != actual.width || expected.height != actual.height) {
            save(File(outputDir, "$name.png"), actual)
            throw AssertionError(
                "$name: tamaño ${actual.width}x${actual.height}, la referencia mide ${expected.width}x${expected.height}",
            )
        }
        val width = actual.width
        val height = actual.height
        val a = IntArray(width * height).also { actual.getPixels(it, 0, width, 0, 0, width, height) }
        val e = IntArray(width * height).also { expected.getPixels(it, 0, width, 0, 0, width, height) }
        val diff = IntArray(width * height)
        var bad = 0
        var worst = 0
        for (i in a.indices) {
            val d = max(
                abs(Color.red(a[i]) - Color.red(e[i])),
                max(abs(Color.green(a[i]) - Color.green(e[i])), abs(Color.blue(a[i]) - Color.blue(e[i]))),
            )
            worst = max(worst, d)
            if (d > maxChannelDiff) {
                bad++
                diff[i] = Color.RED
            } else {
                diff[i] = Color.argb(255, d * 4, d * 4, d * 4)
            }
        }
        val fraction = bad.toDouble() / a.size
        Log.i(TAG, "$name: ${"%.4f".format(fraction * 100)} % de píxeles distintos, diferencia máxima $worst")
        if (fraction > maxBadFraction) {
            save(File(outputDir, "$name.png"), actual)
            save(File(outputDir, "$name-diff.png"), Bitmap.createBitmap(diff, width, height, Bitmap.Config.ARGB_8888))
            throw AssertionError(
                "$name: ${"%.3f".format(fraction * 100)} % de píxeles distintos (máximo ${"%.3f".format(maxBadFraction * 100)} %); " +
                    "imagen y diferencias en files/golden/",
            )
        }
    }

    /**
     * Una captura de pantalla completa incluye la barra de estado (hora, notificaciones), la de
     * navegación y el asa del panel lateral del sistema: cambian entre ejecuciones y no son de la
     * app. Se pintan de negro antes de comparar o grabar, así tampoco llegan al repositorio.
     */
    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun maskSystemAreas(image: Bitmap): Bitmap {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val metrics = resources.displayMetrics
        if (image.width != metrics.widthPixels) return image
        fun dimen(name: String): Int {
            val id = resources.getIdentifier(name, "dimen", "android")
            return if (id == 0) 0 else resources.getDimensionPixelSize(id)
        }
        val top = dimen("status_bar_height")
        val bottom = dimen("navigation_bar_height")
        val side = (SIDE_STRIP_DP * metrics.density).toInt()
        val copy = image.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = android.graphics.Canvas(copy)
        val paint = android.graphics.Paint().apply { color = Color.BLACK }
        canvas.drawRect(0f, 0f, copy.width.toFloat(), top.toFloat(), paint)
        if (copy.height >= metrics.heightPixels - bottom) {
            canvas.drawRect(0f, (copy.height - bottom).toFloat(), copy.width.toFloat(), copy.height.toFloat(), paint)
        }
        canvas.drawRect(0f, 0f, side.toFloat(), copy.height.toFloat(), paint)
        canvas.drawRect((copy.width - side).toFloat(), 0f, copy.width.toFloat(), copy.height.toFloat(), paint)
        return copy
    }

    private fun load(name: String): Bitmap? = try {
        InstrumentationRegistry.getInstrumentation().context.assets.open("golden/$name.png").use { input ->
            BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply { inScaled = false })
        }
    } catch (_: java.io.IOException) {
        null
    }

    private fun save(file: File, bitmap: Bitmap) {
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
