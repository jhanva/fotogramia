package dev.fotogramia.app.preview

import android.view.SurfaceView
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.playback.PlaybackState
import dev.fotogramia.engine.playback.PreviewEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

internal const val PROJECT_ID = "proyecto-1"

/** Proyecto de [seconds] segundos con clips de 5 s de un video 4K. [tag] cambia el medio (y con él la clave de contenido). */
internal fun project(seconds: Int = 15, tag: String = "a", id: String = PROJECT_ID): Project {
    val clipUs = 5_000_000L
    val media = MediaRef("m1", "content://media/$tag", MediaKind.VIDEO, seconds * 1_000_000L, width = 3840, height = 2160, hasAudio = true)
    val clips = (0 until seconds / 5).map { Clip("c$it", "m1", it * clipUs, it * clipUs, clipUs) }
    return Project(id = id, name = "p", canvas = Canvas(1080, 1920), media = listOf(media), tracks = listOf(Track("v1", TrackKind.VIDEO, clips)))
}

/** Reproductor falso: registra lo que recibe y deja que la prueba mueva su estado. */
internal class FakeInner : PreviewEngine {
    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state
    val projects = mutableListOf<Project>()
    val seeks = mutableListOf<Pair<Long, Boolean>>()
    var plays = 0
    var pauses = 0
    var released = false

    /** Como el reproductor con dos carriles: al recargar la composición deja de reproducir hasta estar listo. */
    var dropsPlayingOnReload = false

    override fun setProject(project: Project) {
        projects += project
        _state.update {
            it.copy(
                durationUs = project.durationUs,
                positionUs = it.positionUs.coerceIn(0, (project.durationUs - 1).coerceAtLeast(0)),
                isPlaying = it.isPlaying && !dropsPlayingOnReload,
                isReady = true,
                error = null,
            )
        }
    }

    override fun attach(surfaceView: SurfaceView) = Unit

    override fun detach(surfaceView: SurfaceView) = Unit

    override fun play() {
        plays++
        _state.update { it.copy(isPlaying = true, isReady = true) }
    }

    override fun pause() {
        pauses++
        _state.update { it.copy(isPlaying = false) }
    }

    override fun seekTo(positionUs: Long, scrubbing: Boolean) {
        seeks += positionUs to scrubbing
        _state.update { it.copy(positionUs = positionUs.coerceIn(0, (it.durationUs - 1).coerceAtLeast(0))) }
    }

    override fun release() {
        released = true
    }

    fun position(us: Long) = _state.update { it.copy(positionUs = us) }

    fun fail(message: String) = _state.update { it.copy(error = message, isPlaying = false) }

    /** El reproductor llegó al final de lo que tiene cargado y se detuvo. */
    fun reachEnd() = _state.update { it.copy(positionUs = it.durationUs, isPlaying = false, isReady = true) }

    fun tick(positionUs: Long) = _state.update { it.copy(positionUs = positionUs, isPlaying = true, isReady = true) }
}

internal class FakeDerived(override val coverage: TimeRange) : DerivedPreview {
    override val durationUs: Long = coverage.endUs - coverage.startUs
    override val project: Project = Project(
        id = "prerender-${coverage.startUs}",
        name = "derivado",
        canvas = Canvas(1080, 1920),
        media = listOf(MediaRef("dm", "file:///derivado-${coverage.startUs}.mp4", MediaKind.VIDEO, durationUs)),
        tracks = listOf(Track("prerender-video", TrackKind.VIDEO, listOf(Clip("d", "dm", 0, 0, durationUs)))),
    )
    var closed = 0

    override fun toPreviewUs(originalUs: Long): Long? = if (originalUs in coverage) originalUs - coverage.startUs else null

    override fun toOriginalUs(previewUs: Long): Long = coverage.startUs + previewUs.coerceIn(0, durationUs)

    override fun close() {
        closed++
    }
}

internal class FakeProxy : ProxyBackend {
    val prepared = mutableListOf<Int>()
    var started = 0
    var cancelled = 0
    var released = 0
    var cleared = 0
    var gate: CompletableDeferred<Unit>? = null
    var noop = false
    var failWith: Exception? = null

    override suspend fun prepare(project: Project, shortSide: Int): Project {
        started++
        try {
            gate?.await()
        } catch (e: CancellationException) {
            cancelled++
            throw e
        }
        prepared += shortSide
        failWith?.let { throw it }
        return if (noop) project else project.copy(media = project.media.map { it.copy(uri = it.uri + "#p$shortSide") })
    }

    override fun release() {
        released++
    }

    override suspend fun clear() {
        cleared++
    }
}

/** Plan de prerender falso: segmentos de 5 s sobre la duración de [project] (15 s). */
internal class FakePrerender(segmentCount: Int = 3) : PrerenderBackend {
    val ranges = (0 until segmentCount).map { TimeRange(it * 5_000_000L, (it + 1) * 5_000_000L) }
    val ready = mutableSetOf<Int>()
    val derived = mutableListOf<FakeDerived>()
    var gate: CompletableDeferred<Unit>? = null
    var failure: PrerenderUserFailure? = null
    var renders = 0
    var renderCancelled = 0
    var acquireCalls = 0
    var failAcquire = false

    override fun segments(project: Project): List<SegmentView> = ranges.mapIndexed { i, r -> SegmentView(r, i in ready) }

    override fun acquire(project: Project, range: TimeRange): DerivedPreview? {
        acquireCalls++
        if (failAcquire) error("no se pudo abrir")
        val covered = ranges.withIndex().filter { it.value.intersects(range) }
        if (covered.isEmpty() || covered.any { it.index !in ready }) return null
        return FakeDerived(TimeRange(covered.first().value.startUs, covered.last().value.endUs)).also { derived += it }
    }

    override suspend fun render(project: Project, range: TimeRange?, onProgress: (RenderProgress) -> Unit): DerivedPreview {
        renders++
        val covered = ranges.withIndex().filter { range == null || it.value.intersects(range) }
        val missing = covered.filter { it.index !in ready }
        onProgress(RenderProgress(missing.size, 0, 0))
        if (missing.isNotEmpty()) onProgress(RenderProgress(missing.size, 1.coerceAtMost(missing.size), 33))
        try {
            gate?.await()
        } catch (e: CancellationException) {
            renderCancelled++
            throw e
        }
        failure?.let { throw it }
        covered.forEach { ready += it.index }
        onProgress(RenderProgress(missing.size, missing.size, 100))
        return FakeDerived(TimeRange(covered.first().value.startUs, covered.last().value.endUs)).also { derived += it }
    }
}

internal class FakeStore : PrerenderStore {
    var bytes = 100L
    var clears = 0

    override fun usageBytes(): Long = bytes

    override fun clear() {
        clears++
        bytes = 0
    }
}

internal class FakeEnv(
    val proxy: FakeProxy = FakeProxy(),
    val prerender: FakePrerender = FakePrerender(),
    val store: FakeStore = FakeStore(),
    var proxyBytes: Long? = 50L,
) : PreviewEnvironment {
    val specs = mutableListOf<PrerenderSpec>()

    override val prerenderStore: PrerenderStore = store

    override fun prerenderBackend(spec: PrerenderSpec): PrerenderBackend {
        specs += spec
        return prerender
    }

    override fun proxyBackend(): ProxyBackend = proxy

    override fun proxyCacheBytes(): Long? = proxyBytes
}
