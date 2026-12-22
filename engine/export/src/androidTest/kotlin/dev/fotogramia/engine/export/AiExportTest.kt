package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.core.testing.SyntheticMedia.describe
import dev.fotogramia.core.testing.SyntheticMedia.pixelAt
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Karaoke
import dev.fotogramia.engine.model.KaraokeStyle
import dev.fotogramia.engine.model.KaraokeWord
import dev.fotogramia.engine.model.PersonMatte
import dev.fotogramia.engine.model.PersonMatteMode
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Funciones de IA en el archivo exportado (ADR-0022): recorte de persona cuadro a cuadro con el
 * segmentador de selfies y resaltado karaoke de los subtítulos.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class AiExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val durationUs = 1_000_000L

    private val isRed: (Int) -> Boolean = { Color.red(it) > 180 && Color.blue(it) < 80 && Color.green(it) < 80 }
    private val isBlue: (Int) -> Boolean = { Color.blue(it) > 180 && Color.red(it) < 80 }
    private val isYellow: (Int) -> Boolean = { Color.red(it) > 200 && Color.green(it) > 160 && Color.blue(it) < 140 }
    private val isWhite: (Int) -> Boolean = { Color.red(it) > 200 && Color.green(it) > 200 && Color.blue(it) > 200 }

    private fun export(name: String, project: Project): File {
        val output = File(context.cacheDir, "ai/$name.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }
        return output
    }

    private fun base(name: String, tracks: List<Track>): Project {
        val blue = SyntheticMedia.imageRef("blue", SyntheticMedia.solidPng(context, "ai-blue", Color.BLUE))
        return Project(
            id = name,
            name = name,
            canvas = SyntheticMedia.canvas(),
            media = listOf(blue),
            tracks = listOf(Track("main", TrackKind.VIDEO, listOf(Clip("m", "blue", 0, 0, durationUs)))) + tracks,
        )
    }

    private fun assertColor(file: File, timeUs: Long, x: Float, y: Float, label: String, check: (Int) -> Boolean) {
        val pixel = pixelAt(file, timeUs, x, y)
        assertWithMessage("$label en ($x, $y): ${describe(pixel)}").that(check(pixel)).isTrue()
    }

    @Test
    fun quitarFondoSinPersonaDejaVerLoDeAbajo() = runBlocking {
        val red = SyntheticMedia.videoRef("red", SyntheticMedia.solidVideo(context, "ai-red", Color.RED, durationUs), durationUs)
        val project = base("persona-quitar", listOf(Track("layer", TrackKind.VIDEO, listOf(Clip("o", "red", 0, 0, durationUs, person = PersonMatte())))))
        val file = export("persona-quitar", project.copy(media = project.media + red))
        // Un color liso no tiene persona: la máscara es casi cero y la capa desaparece.
        assertColor(file, 500_000, 0.5f, 0.5f, "centro sin persona", isBlue)
        assertColor(file, 500_000, 0.1f, 0.1f, "esquina sin persona", isBlue)
    }

    @Test
    fun desenfocarFondoConservaElColor() = runBlocking {
        val red = SyntheticMedia.videoRef("red", SyntheticMedia.solidVideo(context, "ai-red", Color.RED, durationUs), durationUs)
        val person = PersonMatte(mode = PersonMatteMode.BLUR, blur = PersonMatte.MAX_BLUR)
        val project = base("persona-desenfocar", listOf(Track("layer", TrackKind.VIDEO, listOf(Clip("o", "red", 0, 0, durationUs, person = person)))))
        val file = export("persona-desenfocar", project.copy(media = project.media + red))
        assertColor(file, 500_000, 0.5f, 0.5f, "rojo desenfocado", isRed)
    }

    @Test
    fun karaokeResaltaLaPalabraQueSuena() {
        val content = "MMMM WWWW"
        val karaoke = Karaoke(listOf(KaraokeWord(0, 400_000, 0, 4), KaraokeWord(500_000, 900_000, 5, 9)), Karaoke.YELLOW, KaraokeStyle.WORD)
        val spec = TextSpec(content, bold = true, sizeFraction = 0.2f, karaoke = karaoke)
        val project = base("karaoke", listOf(Track("subs", TrackKind.TEXT, listOf(Clip("t", "", 0, 0, durationUs, text = spec)))))
        val file = export("karaoke", project)
        val frameEarly = SyntheticMedia.frameAt(file, 200_000)
        val frameLate = SyntheticMedia.frameAt(file, 700_000)
        fun count(bitmap: android.graphics.Bitmap, fromX: Float, toX: Float, check: (Int) -> Boolean): Int {
            var n = 0
            val y0 = (bitmap.height * 0.4f).toInt()
            val y1 = (bitmap.height * 0.6f).toInt()
            for (y in y0 until y1 step 2) for (x in (bitmap.width * fromX).toInt() until (bitmap.width * toX).toInt() step 2) {
                if (check(bitmap.getPixel(x, y))) n++
            }
            return n
        }
        val earlyLeftYellow = count(frameEarly, 0f, 0.5f, isYellow)
        val earlyRightYellow = count(frameEarly, 0.5f, 1f, isYellow)
        val earlyRightWhite = count(frameEarly, 0.5f, 1f, isWhite)
        val lateLeftYellow = count(frameLate, 0f, 0.5f, isYellow)
        val lateRightYellow = count(frameLate, 0.5f, 1f, isYellow)
        assertWithMessage("primera palabra resaltada al principio ($earlyLeftYellow)").that(earlyLeftYellow).isGreaterThan(50)
        assertWithMessage("segunda palabra en blanco al principio ($earlyRightYellow amarillos, $earlyRightWhite blancos)")
            .that(earlyRightWhite).isGreaterThan(earlyRightYellow * 4)
        assertWithMessage("segunda palabra resaltada después ($lateRightYellow)").that(lateRightYellow).isGreaterThan(50)
        assertWithMessage("primera palabra ya no resaltada ($lateLeftYellow)").that(lateLeftYellow).isLessThan(lateRightYellow / 4)
    }

    private fun countIn(bitmap: android.graphics.Bitmap, fromX: Float, toX: Float, check: (Int) -> Boolean): Int {
        var n = 0
        val y0 = (bitmap.height * 0.3f).toInt()
        val y1 = (bitmap.height * 0.7f).toInt()
        for (y in y0 until y1 step 2) for (x in (bitmap.width * fromX).toInt() until (bitmap.width * toX).toInt() step 2) {
            if (check(bitmap.getPixel(x, y))) n++
        }
        return n
    }

    @Test
    fun karaokeConCajaEnLaPalabraActivaSigueAlHablante() {
        val content = "MMMM WWWW"
        val words = listOf(KaraokeWord(0, 400_000, 0, 4), KaraokeWord(500_000, 900_000, 5, 9))
        val karaoke = Karaoke(words, Karaoke.YELLOW, KaraokeStyle.WORD, highlightBackground = Color.RED)
        val spec = TextSpec(content, bold = true, sizeFraction = 0.2f, karaoke = karaoke)
        val file = export("karaoke-caja", base("karaoke-caja", listOf(Track("subs", TrackKind.TEXT, listOf(Clip("t", "", 0, 0, durationUs, text = spec))))))
        val early = SyntheticMedia.frameAt(file, 200_000)
        val late = SyntheticMedia.frameAt(file, 700_000)
        val earlyLeftBox = countIn(early, 0f, 0.5f, isRed)
        val earlyRightBox = countIn(early, 0.5f, 1f, isRed)
        val lateRightBox = countIn(late, 0.5f, 1f, isRed)
        val lateLeftBox = countIn(late, 0f, 0.5f, isRed)
        assertWithMessage("caja tras la primera palabra al principio ($earlyLeftBox)").that(earlyLeftBox).isGreaterThan(100)
        assertWithMessage("sin caja tras la segunda al principio ($earlyRightBox)").that(earlyRightBox).isLessThan(earlyLeftBox / 4)
        assertWithMessage("caja tras la segunda palabra después ($lateRightBox)").that(lateRightBox).isGreaterThan(100)
        assertWithMessage("sin caja tras la primera después ($lateLeftBox)").that(lateLeftBox).isLessThan(lateRightBox / 4)
        assertWithMessage("la palabra activa sigue en el color de resalte").that(countIn(early, 0f, 0.5f, isYellow)).isGreaterThan(50)
    }

    @Test
    fun karaokeConTamanoMayorAgrandaLaPalabraActiva() {
        val content = "MMMM WWWW"
        val words = listOf(KaraokeWord(0, 400_000, 0, 4), KaraokeWord(500_000, 900_000, 5, 9))
        fun yellowAtStart(name: String, scale: Float): Int {
            val spec = TextSpec(content, bold = true, sizeFraction = 0.2f, karaoke = Karaoke(words, Karaoke.YELLOW, KaraokeStyle.WORD, highlightScale = scale))
            val file = export(name, base(name, listOf(Track("subs", TrackKind.TEXT, listOf(Clip("t", "", 0, 0, durationUs, text = spec))))))
            return countIn(SyntheticMedia.frameAt(file, 200_000), 0f, 0.55f, isYellow)
        }
        val normal = yellowAtStart("karaoke-escala-1", 1f)
        val grown = yellowAtStart("karaoke-escala-14", 1.4f)
        assertWithMessage("palabra activa a escala 1,4 ($grown) frente a la normal ($normal)").that(grown).isGreaterThan((normal * 1.3f).toInt())
    }
}
