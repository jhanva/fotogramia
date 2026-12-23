package dev.fotogramia.engine.playback.proxy

import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import java.io.File
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation

/** Medio de origen simulado: 4K horizontal con audio, cuadros clave cada 2 s. */
internal fun sourceMedia(
    id: String = "m1",
    uri: String = "file:///videos/$id.mp4",
    durationUs: Long = 60_000_000,
    width: Int = 3840,
    height: Int = 2160,
    hasAudio: Boolean = true,
    fingerprint: String = "fp-$id",
) = MediaRef(id, uri, MediaKind.VIDEO, durationUs, width, height, hasAudio = hasAudio, fingerprint = fingerprint, frameRateNum = 30, frameRateDen = 1)

internal fun videoClip(id: String, mediaId: String, timelineStartUs: Long, sourceStartUs: Long, sourceDurationUs: Long, reversed: Boolean = false) =
    Clip(id, mediaId, timelineStartUs, sourceStartUs, sourceDurationUs, reversed = reversed)

internal fun projectOf(media: List<MediaRef>, vararg tracks: Track) =
    Project(id = "p", name = "prueba", canvas = Canvas(1920, 1080), media = media, tracks = tracks.toList())

internal fun videoTrack(id: String, vararg clips: Clip) = Track(id, TrackKind.VIDEO, clips.toList())

/** Descripción de un archivo simulado, con los valores que devolvería el lector real. */
internal data class FakeFile(
    val mime: String = "video/avc",
    val width: Int = 3840,
    val height: Int = 2160,
    val hdr: Boolean = false,
    val hasVideo: Boolean = true,
    val hasAudio: Boolean = true,
    val durationUs: Long = 60_000_000,
    val gopUs: Long = 2_000_000,
)

private class FakeSession(private val file: FakeFile) : SourceSession {
    private val sync = FixedGopSync(file.gopUs, file.durationUs)
    override val mime get() = file.mime
    override val width get() = file.width
    override val height get() = file.height
    override val hdr get() = file.hdr
    override val hasVideo get() = file.hasVideo
    override val hasAudio get() = file.hasAudio
    override val durationUs get() = file.durationUs
    override fun previousSyncUs(timeUs: Long) = sync.previousSyncUs(timeUs)
    override fun nextSyncUs(timeUs: Long) = sync.nextSyncUs(timeUs)
    override fun close() = Unit
}

/**
 * Lector simulado. Los orígenes salen de [sources] por URI; los archivos de proxy (URI `file:`) los
 * describe [output], que por defecto es lo que el motor espera: tamaño [outputSize], con audio, y la
 * duración del rango que dice el nombre del archivo.
 */
internal class FakeReader(private val cache: ProxyCache) : SourceReader {
    val sources = HashMap<String, FakeFile>()
    /** Tamaño que "devuelve" el codificador; por defecto el correcto para el perfil del nombre del archivo. */
    var outputSize: Pair<Int, Int>? = null
    var outputHasAudio: Boolean = true
    var outputDurationDeltaUs: Long = 0
    val opened = CopyOnWriteArrayList<String>()

    override fun open(uri: String): SourceSession? {
        opened += uri
        sources[uri]?.let { return FakeSession(it) }
        val file = runCatching { File(URI(uri)) }.getOrNull() ?: return null
        val entry = cache.parse(file) ?: return null
        if (!file.isFile) return null
        val side = Regex("h264-(\\d+)p").find(entry.key.profileId)!!.groupValues[1].toInt()
        val origin = sources.values.firstOrNull() ?: FakeFile()
        val size = outputSize ?: ProxyGeometry.target(origin.width, origin.height, side)!!.let { it.width to it.height }
        return FakeSession(
            FakeFile(
                width = size.first,
                height = size.second,
                hasAudio = outputHasAudio,
                durationUs = entry.range.durationUs + outputDurationDeltaUs,
            ),
        )
    }
}

/** Codificador simulado: escribe un archivo pequeño, avisa del progreso y registra cada trabajo. */
internal class FakeTranscoder : ProxyTranscoder {
    val jobs = CopyOnWriteArrayList<TranscodeJob>()
    var failure: Exception? = null
    var hangForever = false
    var outputBytes = 1024
    val started = CompletableDeferred<TranscodeJob>()

    override suspend fun transcode(job: TranscodeJob, onProgress: (Float) -> Unit) {
        jobs += job
        job.output.parentFile?.mkdirs()
        job.output.writeBytes(ByteArray(outputBytes))
        onProgress(0.25f)
        if (hangForever) {
            started.complete(job)
            awaitCancellation()
        }
        failure?.let { throw it }
        onProgress(0.75f)
        onProgress(1f)
    }
}
