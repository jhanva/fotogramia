package dev.fotogramia.engine.export.prerender

import dev.fotogramia.engine.export.ExportEngine
import dev.fotogramia.engine.export.ExportFailedException
import dev.fotogramia.engine.export.ExportOutcome
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import java.io.File

/** Proyectos sintéticos de las pruebas del prerender: sin archivos de medios reales. */
internal object PrerenderFixtures {

    const val CLIP_COUNT = 7
    const val SOURCE_US = 5_350_000L
    const val SPEED = 2.5

    /** Duración de cada clip principal: 5,35 s de fuente a 2,5x. */
    const val CLIP_US = 2_140_000L

    val canvas = Canvas(1080, 1920, 30, 1)

    val video = MediaRef("v", "file:///fuente.mp4", MediaKind.VIDEO, 30_000_000, 1080, 1920, hasAudio = true, fingerprint = "f-v", frameRateNum = 30)
    val music = MediaRef("m", "file:///musica.m4a", MediaKind.AUDIO, 30_000_000, hasAudio = true, fingerprint = "f-m")
    val voice = MediaRef("w", "file:///voz.m4a", MediaKind.AUDIO, 10_000_000, hasAudio = true, fingerprint = "f-w")

    fun text(id: String, startUs: Long, durationUs: Long, content: String) =
        Clip(id, "", startUs, 0, durationUs, text = TextSpec(content))

    /**
     * El caso de uso real: unos 15 s con siete cortes acelerados 2,5x, textos (uno cruza el límite
     * del primer segmento) y dos pistas de audio (música continua y una voz).
     */
    fun adProject(withDucking: Boolean = false): Project {
        val main = (0 until CLIP_COUNT).map { i ->
            Clip("c$i", "v", i * CLIP_US, i * 100_000L, SOURCE_US, speed = SPEED)
        }
        val texts = listOf(
            text("t0", 500_000, 3_000_000, "Oferta"),
            text("t1", 4_000_000, 2_000_000, "Solo hoy"),
            text("t2", 13_500_000, 1_400_000, "Compra ya"),
        )
        val total = CLIP_COUNT * CLIP_US
        val musicTrack = Track(
            "music",
            TrackKind.AUDIO,
            listOf(Clip("a0", "m", 0, 0, total)),
            mixer = if (withDucking) dev.fotogramia.engine.model.TrackMixer(ducking = dev.fotogramia.engine.model.Ducking("voice")) else dev.fotogramia.engine.model.TrackMixer.DEFAULT,
        )
        val project = Project(
            id = "anuncio",
            name = "Anuncio",
            canvas = canvas,
            media = listOf(video, music, voice),
            tracks = listOf(
                Track("main", TrackKind.VIDEO, main),
                Track("text", TrackKind.TEXT, texts),
                musicTrack,
                Track("voice", TrackKind.AUDIO, listOf(Clip("a1", "w", 3_000_000, 0, 3_000_000))),
            ),
        )
        // Medios, pistas y clips comparten espacio de nombres: un id repetido rompe el export real.
        check(ProjectValidator.validate(project).isEmpty()) { "El proyecto sintético no es válido: ${ProjectValidator.validate(project)}" }
        return project
    }

    /** Cambia el contenido del texto [clipId] sin tocar nada más. */
    fun editText(project: Project, clipId: String, content: String): Project = project.copy(
        tracks = project.tracks.map { track ->
            track.copy(clips = track.clips.map { clip -> if (clip.id == clipId) clip.copy(text = clip.text!!.copy(content = content)) else clip })
        },
    )
}

/** Exportador falso: escribe bytes en el archivo y devuelve la duración de la ventana. */
internal class FakeExporter(
    private val delayMs: Long = 0,
    private val failOnCall: Int? = null,
    private val durationOf: (Project) -> Long = { it.durationUs },
    private val bytes: Int = 2_000,
) : ExportEngine {
    val calls = mutableListOf<Project>()
    val settings = mutableListOf<ExportSettings>()
    var started: CompletableDeferred<Unit>? = null
    var hangOnCall: Int? = null

    override suspend fun export(project: Project, output: File, settings: ExportSettings, onProgress: (Int) -> Unit): ExportOutcome {
        calls += project
        this.settings += settings
        val call = calls.size
        output.parentFile?.mkdirs()
        output.writeBytes(ByteArray(bytes) { 1 })
        onProgress(0)
        started?.complete(Unit)
        if (hangOnCall == call) awaitCancellation()
        if (delayMs > 0) delay(delayMs)
        if (failOnCall == call) throw ExportFailedException("fallo simulado")
        onProgress(50)
        onProgress(100)
        return ExportOutcome(output, durationOf(project), bytes.toLong(), 608, 1080, null)
    }
}
