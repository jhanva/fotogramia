package dev.fotogramia.engine.export.prerender

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.export.Media3ExportEngine
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.timeline.CompositionCompiler
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Prerender selectivo con Media3 real y el caso de uso de publicidad: unos 15 s con siete cortes
 * acelerados 2,5x, textos y dos pistas de audio. Se comprueba sobre archivos exportados que el
 * proyecto derivado del preview se ve y suena como el original (sin duplicar efectos, textos ni
 * ganancia), que una edición solo re-renderiza su segmento y que cancelar no deja parciales.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PrerenderExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val segmentUs = 500_000L
    private val colors = listOf(
        Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.MAGENTA, Color.CYAN, Color.WHITE, Color.rgb(255, 128, 0),
        Color.rgb(128, 0, 255), Color.rgb(0, 128, 64), Color.rgb(200, 100, 100), Color.rgb(60, 60, 200), Color.GRAY, Color.rgb(255, 200, 0),
    )
    private val sourceUs = segmentUs * colors.size
    private val clipSourceUs = 5_350_000L
    private val clipCount = 7
    private lateinit var work: File
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        work = File(context.cacheDir, "prerender-test").apply { deleteRecursively(); mkdirs() }
        cacheDir = File(work, "cache")
    }

    @After
    fun tearDown() {
        work.deleteRecursively()
    }

    /** Video de tramos de color de 0,5 s con un tono continuo de 440 Hz, hecho con el propio motor. */
    private fun timecodeVideo(): MediaRef {
        val file = File(work, "timecode.mp4")
        val images = colors.mapIndexed { i, color -> SyntheticMedia.imageRef("c$i", SyntheticMedia.solidPng(context, "prerender-$i", color)) }
        val tone = SyntheticMedia.audioRef("tone", SyntheticMedia.sineWav(context, "prerender-tone", sourceUs), sourceUs)
        val project = Project(
            id = "timecode",
            name = "timecode",
            canvas = SyntheticMedia.canvas(),
            media = images + tone,
            tracks = listOf(
                Track("main", TrackKind.VIDEO, images.mapIndexed { i, ref -> Clip("v$i", ref.id, i * segmentUs, 0, segmentUs) }),
                Track("audio", TrackKind.AUDIO, listOf(Clip("a", "tone", 0, 0, sourceUs))),
            ),
        )
        requireValid(project)
        runBlocking { Media3ExportEngine(context).export(project, file) }
        return MediaRef("tc", Uri.fromFile(file).toString(), MediaKind.VIDEO, sourceUs, SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT, hasAudio = true)
    }

    private fun text(id: String, startUs: Long, durationUs: Long, content: String) = Clip(
        id, "", startUs, 0, durationUs,
        text = TextSpec(content, sizeFraction = 0.22f, bold = true, backgroundColor = Color.argb(255, 0, 0, 0), color = Color.WHITE),
    )

    /** 7 cortes a 2,5x (2,14 s cada uno), tres textos y música continua más una voz. */
    private fun adProject(video: MediaRef, withText: Boolean = true, lastText: String = "Compra ya"): Project {
        val clipUs = (clipSourceUs / 2.5).toLong()
        val total = clipUs * clipCount
        val tone = SyntheticMedia.audioRef(MUSIC_MEDIA_ID, SyntheticMedia.sineWav(context, "prerender-music", total, 330.0, 0.4), total)
        val voice = SyntheticMedia.audioRef(VOICE_MEDIA_ID, SyntheticMedia.sineWav(context, "prerender-voice", 3_000_000, 660.0, 0.3), 3_000_000)
        val main = (0 until clipCount).map { i -> Clip("c$i", video.id, i * clipUs, (i % 2) * segmentUs, clipSourceUs, speed = 2.5) }
        val texts = if (withText) {
            listOf(text("t0", 300_000, 1_500_000, "Oferta"), text("t1", 4_000_000, 1_500_000, "Solo hoy"), text("t2", total - 1_800_000, 1_500_000, lastText))
        } else {
            emptyList()
        }
        val project = Project(
            id = "anuncio",
            name = "Anuncio",
            canvas = SyntheticMedia.canvas(),
            media = listOf(video, tone, voice),
            tracks = listOfNotNull(
                Track("main", TrackKind.VIDEO, main),
                Track("text", TrackKind.TEXT, texts).takeIf { withText },
                Track("music", TrackKind.AUDIO, listOf(Clip("a0", MUSIC_MEDIA_ID, 0, 0, total))),
                Track("voice", TrackKind.AUDIO, listOf(Clip("a1", VOICE_MEDIA_ID, 3_000_000, 0, 3_000_000))),
            ),
        )
        return requireValid(project)
    }

    /**
     * Los identificadores de medios, pistas y clips comparten un solo espacio de nombres
     * (`ProjectValidator`). Se valida el proyecto sintético antes de prerenderizarlo para que un
     * identificador repetido falle aquí con su causa y no como `CompilationException` en el export.
     */
    private fun requireValid(project: Project): Project {
        assertWithMessage("El proyecto sintético \"${project.id}\" no es válido").that(ProjectValidator.validate(project)).isEmpty()
        return project
    }

    private fun engine(profile: PrerenderProfile = PrerenderProfile(shortSide = 240)) =
        PrerenderEngine(Media3ExportEngine(context), PrerenderCache(cacheDir), profile)

    private fun export(project: Project, name: String): File {
        val output = File(work, "$name.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output, ExportSettings()) }
        return output
    }

    private fun durationUs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            return retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() * 1000
        } finally {
            retriever.release()
        }
    }

    /** Diferencia media por canal (0 a 255) entre dos cuadros, comparados en una rejilla común. */
    private fun frameDifference(a: Bitmap, b: Bitmap): Double {
        var sum = 0.0
        var count = 0
        for (gy in 0 until GRID) {
            for (gx in 0 until GRID) {
                val pa = a.getPixel(((gx + 0.5) / GRID * a.width).toInt(), ((gy + 0.5) / GRID * a.height).toInt())
                val pb = b.getPixel(((gx + 0.5) / GRID * b.width).toInt(), ((gy + 0.5) / GRID * b.height).toInt())
                sum += abs(Color.red(pa) - Color.red(pb)) + abs(Color.green(pa) - Color.green(pb)) + abs(Color.blue(pa) - Color.blue(pb))
                count += 3
            }
        }
        return sum / count
    }

    @Test
    fun elPreviewDerivadoSeVeYSuenaComoElOriginal() = runBlocking {
        val video = timecodeVideo()
        val project = adProject(video)
        val engine = engine()
        val outcome = engine.prerender(project)
        val preview = outcome.preview

        assertThat(outcome.renderedSegments).isEqualTo(4)
        assertThat(ProjectValidator.validate(preview.project)).isEmpty()
        // El derivado se compila con el mismo compilador: una sola secuencia de video, con audio y sin nada que reaplicar.
        val compiled = CompositionCompiler.compile(preview.project)
        assertThat(compiled.videoSequenceCount).isEqualTo(1)
        assertThat(compiled.hasAudio).isTrue()
        assertThat(preview.project.tracks).hasSize(1)

        val original = export(project, "original")
        val derived = export(preview.project, "derivado")
        assertThat(abs(durationUs(derived) - durationUs(original))).isLessThan(200_000)

        // Cuadros a mitad de cada corte: mismo color de fondo y, donde hay texto, el texto una sola vez.
        val clipUs = (clipSourceUs / 2.5).toLong()
        val times = (0 until clipCount).map { it * clipUs + clipUs / 2 } + listOf(900_000L, 4_700_000L, project.durationUs - 1_000_000)
        for (t in times) {
            val a = SyntheticMedia.frameAt(original, t)
            val b = SyntheticMedia.frameAt(derived, t)
            val difference = frameDifference(a, b)
            assertWithMessage("t=$t us: diferencia media $difference").that(difference).isLessThan(MAX_FRAME_DIFFERENCE)
        }

        // El texto está horneado: el cuadro con texto se parece al original con texto y no al original sin texto.
        val plain = export(adProject(video, withText = false), "sin-texto")
        val textAt = 900_000L
        val withText = frameDifference(SyntheticMedia.frameAt(derived, textAt), SyntheticMedia.frameAt(original, textAt))
        val withoutText = frameDifference(SyntheticMedia.frameAt(derived, textAt), SyntheticMedia.frameAt(plain, textAt))
        assertWithMessage("con texto $withText, sin texto $withoutText").that(withText).isLessThan(withoutText)

        // Audio: mismo nivel que el original (sin ganancia duplicada) donde suenan música y voz, y donde solo suena la música.
        for ((from, to) in listOf(3_500_000L to 4_000_000L, 8_000_000L to 8_500_000L)) {
            val o = SyntheticMedia.audioRms(original, from, to)
            val d = SyntheticMedia.audioRms(derived, from, to)
            assertWithMessage("RMS original $o, derivado $d en [$from, $to)").that(o).isGreaterThan(0.05)
            assertThat(d / o).isWithin(0.25).of(1.0)
        }
        preview.close()
    }

    @Test
    fun unaEdicionSoloRerenderizaSuSegmentoYLoDemasSeReutiliza() = runBlocking {
        val video = timecodeVideo()
        val project = adProject(video)
        val engine = engine()
        engine.prerender(project).preview.close()

        assertThat(engine.status(project).isComplete).isTrue()
        val edited = adProject(video, lastText = "Llama ya")
        val status = engine.status(edited)
        assertThat(status.segments.count { it.state == SegmentState.MISSING }).isEqualTo(1)
        assertThat(engine.preview(edited)).isNull()

        val outcome = engine.prerender(edited)
        assertThat(outcome.renderedSegments).isEqualTo(1)
        assertThat(outcome.reusedSegments).isEqualTo(3)
        outcome.preview.close()
    }

    @Test
    fun cancelarNoDejaArchivosParcialesYSePuedeReanudar() = runBlocking {
        val video = timecodeVideo()
        val project = adProject(video)
        val engine = engine()
        val job = async { engine.prerender(project) }
        delay(1_500)
        job.cancelAndJoin()

        assertThat(cacheDir.listFiles().orEmpty().none { it.name.endsWith(".part.mp4") }).isTrue()
        val resumed = engine.prerender(project)
        assertThat(resumed.renderedSegments + resumed.reusedSegments).isEqualTo(4)
        resumed.preview.close()
    }

    @Test
    fun unRangoSeleccionadoSoloPrerenderizaSusSegmentos() = runBlocking {
        val video = timecodeVideo()
        val project = adProject(video)
        val engine = engine()
        val clipUs = (clipSourceUs / 2.5).toLong()
        val outcome = engine.prerender(project, PrerenderRange(3 * clipUs, 4 * clipUs))

        assertThat(outcome.renderedSegments).isEqualTo(1)
        assertThat(outcome.preview.coverage).isEqualTo(PrerenderRange(2 * clipUs, 4 * clipUs))
        assertThat(engine.status(project).readyIntervals).containsExactly(outcome.preview.coverage)
        val derived = export(outcome.preview.project, "rango")
        assertThat(abs(durationUs(derived) - outcome.preview.coverage.durationUs)).isLessThan(200_000)
        outcome.preview.close()
    }

    private fun videoTimes(file: File): List<Long> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/")
            }
            extractor.selectTrack(track)
            val times = mutableListOf<Long>()
            while (extractor.sampleTime >= 0) {
                times += extractor.sampleTime
                extractor.advance()
            }
            return times.sorted()
        } finally {
            extractor.release()
        }
    }

    /** Las tres primeras marcas de tiempo del audio; vacío si no hay pista. */
    private fun audioTimes(file: File): List<Long> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            } ?: return emptyList()
            extractor.selectTrack(track)
            val times = mutableListOf<Long>()
            while (extractor.sampleTrackIndex >= 0 && times.size < 3) {
                times += extractor.sampleTime
                extractor.advance()
            }
            return times
        } finally {
            extractor.release()
        }
    }

    @Test
    fun losSegmentosSeUnenEnUnArchivoContinuo() = runBlocking {
        val video = timecodeVideo()
        val project = adProject(video)
        val engine = PrerenderEngine(Media3ExportEngine(context), PrerenderCache(cacheDir), PrerenderProfile(shortSide = 240), joiner = Mp4SegmentJoiner())
        val outcome = engine.prerender(project)
        assertWithMessage("fallo de la unión: ${outcome.join?.failure}").that(outcome.join?.joined).isTrue()
        val preview = outcome.preview
        assertThat(preview.project.tracks.single().clips).hasSize(1)
        assertThat(preview.durationUs).isEqualTo(project.durationUs)

        val joined = preview.segments.single().file
        val original = export(project, "original")
        assertWithMessage("primeras marcas de audio: original ${audioTimes(original)}, unido ${audioTimes(joined)}")
            .that(audioTimes(joined)).isNotEmpty()
        assertThat(abs(durationUs(joined) - durationUs(original))).isLessThan(100_000)
        val gaps = videoTimes(joined).zipWithNext { a, b -> b - a }
        assertWithMessage("intervalos de video ${gaps.min()}..${gaps.max()}").that(gaps.min()).isGreaterThan(0L)
        assertThat(gaps.max()).isAtMost(70_000L)

        // En cada unión la imagen es la del original y la música no se corta.
        val joins = PrerenderPlanner.segmentation(project).drop(1).map { it.startUs }
        assertThat(joins).isNotEmpty()
        for (join in joins) {
            for (t in listOf(join - 100_000, join + 100_000)) {
                val difference = frameDifference(SyntheticMedia.frameAt(original, t), SyntheticMedia.frameAt(joined, t))
                assertWithMessage("t=$t us: diferencia media $difference").that(difference).isLessThan(MAX_FRAME_DIFFERENCE)
            }
            var t = join - 60_000
            while (t < join + 60_000) {
                val expected = SyntheticMedia.audioRms(original, t, t + 10_000)
                val actual = SyntheticMedia.audioRms(joined, t, t + 10_000)
                assertWithMessage("RMS en $t us: original $expected, unido $actual").that(actual / expected).isWithin(0.3).of(1.0)
                t += 10_000
            }
        }
        preview.close()

        val edited = engine.prerender(adProject(video, lastText = "Llama ya"))
        assertThat(edited.renderedSegments).isEqualTo(1)
        assertThat(edited.reusedSegments).isEqualTo(3)
        assertThat(edited.join!!.joined).isTrue()
        assertThat(edited.join!!.audioRendered).isFalse()
        edited.preview.close()
        assertThat(cacheDir.listFiles().orEmpty().none { it.name.endsWith(".part.mp4") }).isTrue()
    }

    private companion object {
        /** Distintos de los ids de pista "music" y "voice": medios, pistas y clips comparten espacio de nombres. */
        const val MUSIC_MEDIA_ID = "media-music"
        const val VOICE_MEDIA_ID = "media-voice"
        const val GRID = 12
        const val MAX_FRAME_DIFFERENCE = 30.0
    }
}
