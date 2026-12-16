package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.core.testing.SyntheticMedia.describe
import dev.fotogramia.core.testing.SyntheticMedia.pixelAt
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.CubeLut
import dev.fotogramia.engine.model.EffectCatalog
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.FilterCatalog
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Prueba golden del catálogo (ADR-0005, ADR-0017): cada efecto se exporta sobre una imagen
 * sintética y el cuadro se compara con la misma fórmula escrita en Kotlin. También la LUT `.cube`
 * y los modos de fusión de imágenes.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class EffectCatalogExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val durationUs = 1_000_000L
    private val sample = 500_000L
    private val base = Color.rgb(200, 100, 50)

    private fun png(name: String, paint: (Bitmap) -> Unit): File {
        val file = File(context.cacheDir, "effects/$name.png")
        file.parentFile!!.mkdirs()
        val bitmap = Bitmap.createBitmap(SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT, Bitmap.Config.ARGB_8888)
        paint(bitmap)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun export(name: String, media: List<MediaRef>, tracks: List<Track>): File {
        val project = Project(id = name, name = name, canvas = SyntheticMedia.canvas(), media = media, tracks = tracks)
        val output = File(context.cacheDir, "effects/$name.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }
        return output
    }

    /** Exporta la imagen [file] con [effects] en la pista principal. */
    private fun exportWith(name: String, file: File, vararg effects: EffectInstance): File {
        val image = SyntheticMedia.imageRef("img", file)
        return export(name, listOf(image), listOf(Track("main", TrackKind.VIDEO, listOf(Clip("c", "img", 0, 0, durationUs, effects = effects.toList())))))
    }

    private fun effect(id: String, vararg params: Pair<String, Float>, resource: String = "") =
        EffectInstance(id, params.associate { (k, v) -> k to AnimatedValue.of(v) }, resource)

    private fun rgb(color: Int) = floatArrayOf(Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f)

    private fun assertColor(message: String, pixel: Int, expected: FloatArray, tolerance: Int = 12) {
        val e = Color.rgb(
            (expected[0].coerceIn(0f, 1f) * 255).toInt(),
            (expected[1].coerceIn(0f, 1f) * 255).toInt(),
            (expected[2].coerceIn(0f, 1f) * 255).toInt(),
        )
        val close = abs(Color.red(pixel) - Color.red(e)) <= tolerance && abs(Color.green(pixel) - Color.green(e)) <= tolerance &&
            abs(Color.blue(pixel) - Color.blue(e)) <= tolerance
        assertWithMessage("$message: ${describe(pixel)} frente a ${describe(e)}").that(close).isTrue()
    }

    private fun luma(c: FloatArray) = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]

    @Test
    fun efectosDeColorSiguenSuFormula() {
        val solid = SyntheticMedia.solidPng(context, "effects-base", base)
        val c = rgb(base)
        val l = luma(c)
        val cases: List<Triple<EffectInstance, String, FloatArray>> = listOf(
            Triple(effect(EffectCatalog.BRIGHTNESS, "amount" to 0.2f), "brillo", FloatArray(3) { c[it] + 0.2f }),
            Triple(effect(EffectCatalog.CONTRAST, "amount" to 0.5f), "contraste", FloatArray(3) { (c[it] - 0.5f) * 1.5f + 0.5f }),
            Triple(effect(EffectCatalog.SATURATION, "amount" to -0.5f), "saturacion", FloatArray(3) { l + (c[it] - l) * 0.5f }),
            Triple(effect(EffectCatalog.EXPOSURE, "amount" to -1f), "exposicion", FloatArray(3) { c[it] * 0.5f }),
            Triple(effect(EffectCatalog.TEMPERATURE, "amount" to -1f), "temperatura", floatArrayOf(c[0] - 0.1f, c[1], c[2] + 0.1f)),
            Triple(effect(EffectCatalog.TINT, "amount" to 1f), "tinte", floatArrayOf(c[0] + 0.05f, c[1] - 0.1f, c[2] + 0.05f)),
            Triple(effect(EffectCatalog.GRAYSCALE, "intensity" to 1f), "byn", floatArrayOf(l, l, l)),
            Triple(
                effect(EffectCatalog.SEPIA, "intensity" to 1f), "sepia",
                floatArrayOf(
                    0.393f * c[0] + 0.769f * c[1] + 0.189f * c[2],
                    0.349f * c[0] + 0.686f * c[1] + 0.168f * c[2],
                    0.272f * c[0] + 0.534f * c[1] + 0.131f * c[2],
                ),
            ),
            Triple(effect(EffectCatalog.INVERT, "intensity" to 0.5f), "invertir", FloatArray(3) { 0.5f }),
            Triple(effect(EffectCatalog.POSTERIZE, "levels" to 3f), "posterizar", FloatArray(3) { floor(c[it] * 2f + 0.5f) / 2f }),
        )
        for ((instance, name, expected) in cases) {
            val file = exportWith("color-$name", solid, instance)
            assertColor(name, pixelAt(file, sample, 0.5f, 0.5f), expected)
        }
        // Dos efectos encadenados se aplican en orden.
        val chained = exportWith(
            "color-cadena", solid,
            effect(EffectCatalog.GRAYSCALE, "intensity" to 1f),
            effect(EffectCatalog.BRIGHTNESS, "amount" to 0.1f),
        )
        assertColor("cadena", pixelAt(chained, sample, 0.5f, 0.5f), FloatArray(3) { l + 0.1f })
    }

    @Test
    fun efectosEspacialesSiguenSuFormula() {
        val gray = Color.rgb(128, 128, 128)
        val solid = SyntheticMedia.solidPng(context, "effects-gray", gray)
        // Viñeta máxima: el centro intacto y la esquina casi negra.
        val vignette = exportWith("viñeta", solid, effect(EffectCatalog.VIGNETTE, "amount" to 1f, "softness" to 1f))
        assertColor("viñeta centro", pixelAt(vignette, sample, 0.5f, 0.5f), rgb(gray))
        val d = sqrt(0.45f * 0.45f + 0.45f * 0.45f) * 1.41421356f
        val v = d * d * (3 - 2 * d)
        assertColor("viñeta esquina", pixelAt(vignette, sample, 0.05f, 0.05f), FloatArray(3) { 128 / 255f * (1 - v) })

        // Pixelado sobre un degradado horizontal: cada celda toma el valor de su centro.
        val gradient = png("degradado") { bitmap ->
            for (x in 0 until bitmap.width) {
                val g = (x * 255 / (bitmap.width - 1))
                for (y in 0 until bitmap.height) bitmap.setPixel(x, y, Color.rgb(g, g, g))
            }
        }
        val pixelated = exportWith("pixelado", gradient, effect(EffectCatalog.PIXELATE, "size" to 48f))
        val cell = 48f * SyntheticMedia.HEIGHT / 1080f
        for (relX in listOf(0.2f, 0.5f, 0.8f)) {
            val x = relX * SyntheticMedia.WIDTH
            val center = (floor(x / cell) + 0.5f) * cell
            val expected = center / (SyntheticMedia.WIDTH - 1)
            assertColor("pixelado en $relX", pixelAt(pixelated, sample, relX, 0.5f), floatArrayOf(expected, expected, expected), tolerance = 8)
        }

        // Grano: misma media, con variación entre píxeles y entre cuadros.
        val grain = exportWith("grano", solid, effect(EffectCatalog.GRAIN, "amount" to 1f))
        val frame = SyntheticMedia.frameAt(grain, 200_000)
        val values = (0 until 400).map { i -> Color.green(frame.getPixel(200 + i % 20, 100 + i / 20)) }
        val mean = values.average()
        val deviation = sqrt(values.sumOf { (it - mean).pow(2) } / values.size)
        assertThat(abs(mean - 128)).isLessThan(10.0)
        assertThat(deviation).isGreaterThan(15.0)
        val other = SyntheticMedia.frameAt(grain, 700_000)
        assertThat((0 until 50).count { other.getPixel(200 + it, 100) != frame.getPixel(200 + it, 100) }).isGreaterThan(25)
    }

    @Test
    fun efectosDeBordeActuanJuntoAlCorte() {
        // Mitad izquierda roja y derecha azul: la aberración deja una franja oscura en el corte.
        val split = SyntheticMedia.splitPng(context, "effects-split", Color.RED, Color.BLUE)
        val chromatic = exportWith("aberracion", split, effect(EffectCatalog.CHROMATIC, "amount" to 20f))
        val shift = 20f * SyntheticMedia.HEIGHT / 1080f
        val nearEdge = 0.5f - (shift / 2f) / SyntheticMedia.WIDTH
        assertColor("junto al corte", pixelAt(chromatic, sample, nearEdge, 0.5f), floatArrayOf(0f, 0f, 0f), tolerance = 40)
        assertColor("lejos del corte", pixelAt(chromatic, sample, 0.2f, 0.5f), floatArrayOf(1f, 0f, 0f), tolerance = 20)

        // Desenfoque y nitidez sobre un corte de grises: uno suaviza y el otro exagera.
        val grays = SyntheticMedia.splitPng(context, "effects-grays", Color.rgb(60, 60, 60), Color.rgb(190, 190, 190))
        val reference = SyntheticMedia.frameAt(exportWith("bordes-base", grays), sample)
        val blurred = SyntheticMedia.frameAt(exportWith("desenfoque", grays, effect(EffectCatalog.BLUR, "sigma" to 30f)), sample)
        val sharpened = SyntheticMedia.frameAt(exportWith("nitidez", grays, effect(EffectCatalog.SHARPEN, "amount" to 2f)), sample)
        val row = SyntheticMedia.HEIGHT / 2
        val edge = SyntheticMedia.WIDTH / 2
        val left = edge - 6
        assertThat(Color.green(blurred.getPixel(left, row))).isGreaterThan(Color.green(reference.getPixel(left, row)) + 15)
        val darkest = (edge - 4 until edge).minOf { Color.green(sharpened.getPixel(it, row)) }
        assertThat(darkest).isLessThan(Color.green(reference.getPixel(left, row)) - 10)
    }

    @Test
    fun lutCubeSigueLaTabla() {
        val solid = SyntheticMedia.solidPng(context, "effects-base", base)
        // Tabla no lineal (gamma 2,2 por canal) de 9 puntos: el color cae entre nodos.
        val size = 9
        val text = buildString {
            appendLine("TITLE \"gamma\"")
            appendLine("LUT_3D_SIZE $size")
            for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
                fun f(i: Int) = (i / (size - 1f)).pow(2.2f)
                appendLine("${f(r)} ${f(g)} ${f(b)}")
            }
        }
        val cube = File(context.cacheDir, "effects/gamma.cube").apply { writeText(text) }
        val lut = CubeLut.parse(text)
        val uri = Uri.fromFile(cube).toString()
        val full = exportWith("lut", solid, effect(EffectCatalog.LUT, "intensity" to 1f, resource = uri))
        val c = rgb(base)
        val mapped = lut.apply(c[0], c[1], c[2])
        assertColor("lut", pixelAt(full, sample, 0.5f, 0.5f), mapped)
        val half = exportWith("lut-media", solid, effect(EffectCatalog.LUT, "intensity" to 0.5f, resource = uri))
        assertColor("lut a medias", pixelAt(half, sample, 0.5f, 0.5f), FloatArray(3) { (c[it] + mapped[it]) / 2f })
    }

    @Test
    fun filtroIgualaASuCadena() {
        // Desvaído a media intensidad (ADR-0025): contraste, brillo y saturación a mitad de camino.
        val solid = SyntheticMedia.solidPng(context, "effects-base", base)
        val preset = FilterCatalog.preset("faded")!!
        val filtered = exportWith("filtro", solid, preset.instance(0.5f))
        val chain = exportWith("filtro-cadena", solid, *preset.expand(AnimatedValue.of(0.5f)).toTypedArray())
        val c = rgb(base)
        val contrasted = FloatArray(3) { ((c[it] - 0.5f) * (1f - 0.15f) + 0.5f).coerceIn(0f, 1f) }
        val brighter = FloatArray(3) { (contrasted[it] + 0.03f).coerceIn(0f, 1f) }
        val l = luma(brighter)
        val expected = FloatArray(3) { l + (brighter[it] - l) * (1f - 0.175f) }
        val pixel = pixelAt(filtered, sample, 0.5f, 0.5f)
        assertColor("filtro", pixel, expected)
        assertColor("filtro frente a su cadena", pixel, rgb(pixelAt(chain, sample, 0.5f, 0.5f)), tolerance = 3)
    }

    @Test
    fun imagenesConFusionMezclanConLoDeDebajo() {
        val under = Color.rgb(100, 150, 200)
        val background = SyntheticMedia.imageRef("fondo", SyntheticMedia.solidPng(context, "effects-under", under))
        val layer = SyntheticMedia.imageRef("capa", SyntheticMedia.solidPng(context, "effects-base", base))
        // Capa reducida al 40 % y desplazada a la derecha: cubre de 0,55 a 0,95 del ancho.
        val transform = ClipTransform(scale = AnimatedValue.of(0.4f), offsetX = AnimatedValue.of(0.25f))
        val b = rgb(under)
        val s = rgb(base)
        for (mode in listOf(BlendMode.MULTIPLY, BlendMode.SCREEN, BlendMode.OVERLAY, BlendMode.SOFT_LIGHT, BlendMode.DIFFERENCE)) {
            val file = export(
                "fusion-${mode.name.lowercase()}",
                listOf(background, layer),
                listOf(
                    Track("main", TrackKind.VIDEO, listOf(Clip("f", "fondo", 0, 0, durationUs))),
                    Track("capas", TrackKind.VIDEO, listOf(Clip("l", "capa", 0, 0, durationUs, transform = transform, blendMode = mode))),
                ),
            )
            assertColor("${mode.name} dentro", pixelAt(file, sample, 0.75f, 0.5f), FloatArray(3) { mode.blend(b[it], s[it]) })
            assertColor("${mode.name} fuera", pixelAt(file, sample, 0.3f, 0.5f), b)
        }
        // Con opacidad 0,5 la fusión se mezcla a medias.
        val halfFile = export(
            "fusion-media",
            listOf(background, layer),
            listOf(
                Track("main", TrackKind.VIDEO, listOf(Clip("f", "fondo", 0, 0, durationUs))),
                Track(
                    "capas", TrackKind.VIDEO,
                    listOf(Clip("l", "capa", 0, 0, durationUs, transform = transform.copy(opacity = AnimatedValue.of(0.5f)), blendMode = BlendMode.MULTIPLY)),
                ),
            ),
        )
        assertColor("multiplicar a medias", pixelAt(halfFile, sample, 0.75f, 0.5f), FloatArray(3) { (b[it] + b[it] * s[it]) / 2f })
    }
}
