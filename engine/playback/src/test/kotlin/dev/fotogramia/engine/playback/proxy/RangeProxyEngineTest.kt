package dev.fotogramia.engine.playback.proxy

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RangeProxyEngineTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var cache: ProxyCache
    private lateinit var reader: FakeReader
    private lateinit var transcoder: FakeTranscoder
    private val logs = CopyOnWriteArrayList<String>()
    private var stamp = ""

    private val sourceUri = "file:///videos/m1.mp4"

    @Before
    fun setUp() {
        cache = ProxyCache(File(folder.root, "proxies"), 1L shl 30)
        reader = FakeReader(cache)
        reader.sources[sourceUri] = FakeFile()
        transcoder = FakeTranscoder()
    }

    private fun engine(cache: ProxyCache = this.cache) = RangeProxyEngine(
        reader = reader,
        transcoder = transcoder,
        cache = cache,
        fileUri = { it.toURI().toString() },
        sourceStamp = { stamp },
        log = { message, _ -> logs += message },
        config = ProxyConfig(diskReserveBytes = 0),
        io = Dispatchers.Default,
    )

    private fun simple(startUs: Long = 10_000_000, durationUs: Long = 5_000_000, media: String = "m1") =
        projectOf(listOf(sourceMedia(media)), videoTrack("v1", videoClip("c1", media, 0, startUs, durationUs)))

    private fun prepare(engine: RangeProxyEngine, project: Project, side: Int = 720, onProgress: (Float) -> Unit = {}): Project =
        runBlocking { engine.prepare(project, side, onProgress) }

    private fun cachedFiles(): List<String> = cache.dir.listFiles().orEmpty().map { it.name }.sorted()

    @Test
    fun sustituyeElClipPorUnProxyDelRangoConTiemposDesplazados() {
        val project = simple()
        val original = project.copy()

        val result = prepare(engine(), project)

        val job = transcoder.jobs.single()
        assertThat(job.range).isEqualTo(ProxyRange(8_000_000, 16_000_000))
        assertThat(job.toEndOfSource).isFalse()
        assertThat(job.width).isEqualTo(1280)
        assertThat(job.height).isEqualTo(720)
        assertThat(job.gopSeconds).isEqualTo(1f)
        val clip = result.tracks.single().clips.single()
        val ref = result.mediaById(clip.mediaId)!!
        assertThat(clip.sourceStartUs).isEqualTo(2_000_000)
        assertThat(clip.sourceDurationUs).isEqualTo(5_000_000)
        assertThat(ref.width).isEqualTo(1280)
        assertThat(ref.height).isEqualTo(720)
        assertThat(ref.hasAudio).isTrue()
        assertThat(ref.uri).startsWith("file:")
        assertThat(result.durationUs).isEqualTo(project.durationUs)
        assertThat(ProjectValidator.validate(result)).isEmpty()
        // El documento original no cambia.
        assertThat(project).isEqualTo(original)
        assertThat(project.mediaById("m1")!!.uri).isEqualTo(sourceUri)
    }

    @Test
    fun laSegundaLlamadaYUnAjusteLeveDelRecorteReutilizanLaCache() {
        val engine = engine()
        val first = prepare(engine, simple())
        val again = prepare(engine, simple())
        assertThat(transcoder.jobs).hasSize(1)
        assertThat(again).isEqualTo(first)

        // El recorte se corre medio segundo: sigue dentro del proxy ya generado.
        val adjusted = prepare(engine, simple(startUs = 9_500_000, durationUs = 6_000_000))
        assertThat(transcoder.jobs).hasSize(1)
        assertThat(adjusted.tracks.single().clips.single().sourceStartUs).isEqualTo(1_500_000)
        assertThat(ProjectValidator.validate(adjusted)).isEmpty()
    }

    @Test
    fun unRecorteFueraDelProxyGeneraOtro() {
        val engine = engine()
        prepare(engine, simple())
        prepare(engine, simple(startUs = 30_000_000))
        assertThat(transcoder.jobs).hasSize(2)
    }

    @Test
    fun otraCalidadGeneraOtroArchivo() {
        val engine = engine()
        prepare(engine, simple(), side = 720)
        val low = prepare(engine, simple(), side = 480)
        assertThat(transcoder.jobs.map { it.height }).containsExactly(720, 480).inOrder()
        assertThat(low.media.single().height).isEqualTo(480)
        assertThat(low.media.single().width).isEqualTo(854)
    }

    @Test
    fun dosClipsLejanosDanDosProxiesYCercanosUno() {
        val far = projectOf(
            listOf(sourceMedia()),
            videoTrack("v1", videoClip("c1", "m1", 0, 5_000_000, 2_000_000), videoClip("c2", "m1", 2_000_000, 40_000_000, 2_000_000)),
        )
        val resultFar = prepare(engine(), far)
        assertThat(transcoder.jobs).hasSize(2)
        assertThat(resultFar.media).hasSize(2)
        assertThat(ProjectValidator.validate(resultFar)).isEmpty()

        transcoder.jobs.clear()
        val near = projectOf(
            listOf(sourceMedia("m2", uri = "file:///videos/m2.mp4")),
            videoTrack("v1", videoClip("c1", "m2", 0, 20_000_000, 2_000_000), videoClip("c2", "m2", 2_000_000, 23_000_000, 2_000_000)),
        )
        reader.sources["file:///videos/m2.mp4"] = FakeFile()
        val resultNear = prepare(engine(), near)
        assertThat(transcoder.jobs).hasSize(1)
        assertThat(resultNear.media).hasSize(1)
    }

    @Test
    fun unVideoVerticalSigueVerticalEnElProxy() {
        reader.sources[sourceUri] = FakeFile(width = 2160, height = 3840)
        reader.outputSize = 720 to 1280

        val result = prepare(engine(), simple())

        val job = transcoder.jobs.single()
        assertThat(job.width).isEqualTo(720)
        assertThat(job.height).isEqualTo(1280)
        val ref = result.media.single()
        assertThat(ref.width).isEqualTo(720)
        assertThat(ref.height).isEqualTo(1280)
    }

    @Test
    fun unProxyConLaOrientacionPerdidaSeDescartaYElClipLeeElOriginal() {
        reader.sources[sourceUri] = FakeFile(width = 2160, height = 3840)
        reader.outputSize = 1280 to 720 // el codificador entregó el video acostado

        val project = simple()
        val result = prepare(engine(), project)

        assertThat(result).isEqualTo(project)
        assertThat(cachedFiles()).isEmpty()
    }

    @Test
    fun unProxyQuePierdeElAudioSeDescarta() {
        reader.outputHasAudio = false
        val project = simple()
        assertThat(prepare(engine(), project)).isEqualTo(project)
        assertThat(cachedFiles()).isEmpty()
    }

    @Test
    fun unOrigenSinAudioNoExigeAudioEnElProxy() {
        reader.sources[sourceUri] = FakeFile(hasAudio = false)
        reader.outputHasAudio = false
        val project = projectOf(listOf(sourceMedia(hasAudio = false)), videoTrack("v1", videoClip("c1", "m1", 0, 10_000_000, 5_000_000)))
        val result = prepare(engine(), project)
        assertThat(result.media.single().hasAudio).isFalse()
        assertThat(result.media.single().id).isNotEqualTo("m1")
    }

    @Test
    fun unProxyConDuracionQueNoCuadraSeDescarta() {
        reader.outputDurationDeltaUs = -3_000_000
        val project = simple()
        assertThat(prepare(engine(), project)).isEqualTo(project)
        reader.outputDurationDeltaUs = 3_000_000
        assertThat(prepare(engine(), project)).isEqualTo(project)
    }

    @Test
    fun hdrYMediosPequenosYNoLegiblesQuedanConElOriginalSinCodificar() {
        reader.sources[sourceUri] = FakeFile(hdr = true)
        val hdr = simple()
        assertThat(prepare(engine(), hdr)).isEqualTo(hdr)

        reader.sources[sourceUri] = FakeFile(width = 1280, height = 720)
        assertThat(prepare(engine(), hdr)).isEqualTo(hdr)

        reader.sources.remove(sourceUri)
        assertThat(prepare(engine(), hdr)).isEqualTo(hdr)

        reader.sources[sourceUri] = FakeFile(hasVideo = false)
        assertThat(prepare(engine(), hdr)).isEqualTo(hdr)

        assertThat(transcoder.jobs).isEmpty()
    }

    @Test
    fun imagenesAudiosYEsquemasNoAdmitidosNoSeTocan() {
        val image = sourceMedia("img", uri = "file:///i.png").copy(kind = dev.fotogramia.engine.model.MediaKind.IMAGE)
        val remote = sourceMedia("net", uri = "https://ejemplo.invalido/v.mp4")
        val project = projectOf(
            listOf(image, remote),
            videoTrack("v1", videoClip("c1", "img", 0, 0, 1_000_000), videoClip("c2", "net", 1_000_000, 0, 1_000_000)),
        )
        assertThat(prepare(engine(), project)).isEqualTo(project)
        assertThat(reader.opened).isEmpty()
    }

    @Test
    fun losClipsEnReversaYLosDeAudioSigueLeyendoElOriginal() {
        val media = sourceMedia().copy(reversedUri = "file:///videos/m1-rev.mp4")
        val reversed = videoClip("cr", "m1", 5_000_000, 12_000_000, 2_000_000, reversed = true)
        val audio = videoClip("ca", "m1", 0, 10_000_000, 5_000_000)
        val project = projectOf(
            listOf(media),
            videoTrack("v1", videoClip("c1", "m1", 0, 10_000_000, 5_000_000), reversed),
            Track("a1", TrackKind.AUDIO, listOf(audio)),
        )

        val result = prepare(engine(), project)

        // El rango de la reversa no entra en el plan: solo se codifica el del clip normal.
        assertThat(transcoder.jobs.single().range).isEqualTo(ProxyRange(8_000_000, 16_000_000))
        assertThat(result.tracks[0].clips[1]).isEqualTo(reversed)
        assertThat(result.tracks[1].clips.single()).isEqualTo(audio)
        assertThat(result.mediaById("m1")).isEqualTo(media)
        assertThat(ProjectValidator.validate(result)).isEmpty()
    }

    @Test
    fun siLaCodificacionFallaElClipLeeElOriginalYNoSeReintentaEnCadaEdicion() {
        transcoder.failure = IllegalStateException("codificador no disponible")
        val engine = engine()
        val project = simple()

        assertThat(prepare(engine, project)).isEqualTo(project)
        assertThat(prepare(engine, project)).isEqualTo(project)
        assertThat(transcoder.jobs).hasSize(1)
        assertThat(cachedFiles()).isEmpty() // sin parciales a medias
        assertThat(logs).isNotEmpty()

        // Vaciar la caché olvida los fallos: se reintenta, y con el codificador sano funciona.
        transcoder.failure = null
        runBlocking { engine.clear() }
        assertThat(prepare(engine, project).media.single().id).isNotEqualTo("m1")
        assertThat(transcoder.jobs).hasSize(2)
    }

    @Test
    fun cancelarDetieneLaCodificacionYNoDejaArchivosNiRetenciones() {
        transcoder.hangForever = true
        val engine = engine()
        runBlocking {
            val job = launch(Dispatchers.Default) { engine.prepare(simple(), 720) {} }
            val started = transcoder.started.await()
            assertThat(started.output.exists()).isTrue()
            job.cancelAndJoin()
            assertThat(job.isCancelled).isTrue()
            assertThat(started.output.exists()).isFalse()
            assertThat(ProxyPins.isPinned(started.output)).isFalse()
        }
        assertThat(cachedFiles()).isEmpty()

        // Tras cancelar, el motor sigue sirviendo.
        transcoder.hangForever = false
        assertThat(prepare(engine, simple()).media.single().id).isNotEqualTo("m1")
    }

    @Test
    fun cancelarConserveLoYaCodificado() {
        val project = projectOf(
            listOf(sourceMedia()),
            videoTrack("v1", videoClip("c1", "m1", 0, 5_000_000, 2_000_000), videoClip("c2", "m1", 2_000_000, 40_000_000, 2_000_000)),
        )
        val engine = engine()
        runBlocking {
            // El primer rango termina; el segundo se queda colgado y se cancela.
            val gate = object : ProxyTranscoder {
                override suspend fun transcode(job: TranscodeJob, onProgress: (Float) -> Unit) {
                    if (job.range.startUs < 20_000_000) transcoder.transcode(job, onProgress) else {
                        transcoder.hangForever = true
                        transcoder.transcode(job, onProgress)
                    }
                }
            }
            val engineWithGate = RangeProxyEngine(
                reader, gate, cache, { it.toURI().toString() }, { "" }, { _, _ -> }, ProxyConfig(diskReserveBytes = 0), Dispatchers.Default,
            )
            val job = launch(Dispatchers.Default) { engineWithGate.prepare(project, 720) {} }
            transcoder.started.await()
            job.cancelAndJoin()
        }
        assertThat(cachedFiles()).hasSize(1)
        transcoder.hangForever = false
        transcoder.jobs.clear()
        val result = prepare(engine, project)
        assertThat(transcoder.jobs).hasSize(1) // solo falta el segundo
        assertThat(result.media).hasSize(2)
    }

    @Test
    fun elProgresoEmpiezaEnCeroTerminaEnUnoYNuncaRetrocede() {
        val values = CopyOnWriteArrayList<Float>()
        prepare(engine(), simple()) { values += it }
        assertThat(values.first()).isEqualTo(0f)
        assertThat(values.last()).isEqualTo(1f)
        assertThat(values.zipWithNext().all { (a, b) -> b >= a }).isTrue()
        assertThat(values.any { it > 0f && it < 1f }).isTrue()
        assertThat(values.count { it == 1f }).isEqualTo(1)
    }

    @Test
    fun sinNadaQueConvertirSoloAvisaCeroYUno() {
        val values = CopyOnWriteArrayList<Float>()
        val empty = projectOf(emptyList(), videoTrack("v1"))
        assertThat(prepare(engine(), empty) { values += it }).isSameInstanceAs(empty)
        assertThat(values).containsExactly(0f, 1f).inOrder()
    }

    @Test
    fun conTodoEnCacheElProgresoLlegaAUno() {
        val engine = engine()
        prepare(engine, simple())
        val values = CopyOnWriteArrayList<Float>()
        prepare(engine, simple()) { values += it }
        assertThat(values.first()).isEqualTo(0f)
        assertThat(values.last()).isEqualTo(1f)
    }

    @Test
    fun unLadoCortoNoAdmitidoSeRechaza() {
        assertThrows(IllegalArgumentException::class.java) { prepare(engine(), simple(), side = 540) }
        assertThrows(IllegalArgumentException::class.java) { prepare(engine(), simple(), side = 0) }
        assertThat(RangeProxyEngine.SUPPORTED_SHORT_SIDES).containsExactly(480, 720, 1080).inOrder()
    }

    @Test
    fun clearConservaLoQueLeeElProyectoPublicadoYReleaseLoLibera() {
        val engine = engine()
        val result = prepare(engine, simple())
        val file = File(java.net.URI(result.media.single().uri))
        val foreign = File(cache.dir, "otro.txt").also { it.writeText("ajeno") }

        assertThat(runBlocking { engine.clear() }).isEqualTo(0)
        assertThat(file.exists()).isTrue()

        engine.release()
        assertThat(runBlocking { engine.clear() }).isEqualTo(1024)
        assertThat(file.exists()).isFalse()
        assertThat(foreign.exists()).isTrue()
    }

    @Test
    fun laSiguientePreparacionLibraLosArchivosDeLaAnterior() {
        val engine = engine()
        val first = prepare(engine, simple())
        val firstFile = File(java.net.URI(first.media.single().uri))
        prepare(engine, simple(startUs = 30_000_000))
        // El primero ya no lo lee el proyecto actual: se puede borrar.
        assertThat(ProxyPins.isPinned(firstFile)).isFalse()
        assertThat(runBlocking { engine.clear() }).isEqualTo(1024)
        assertThat(firstFile.exists()).isFalse()
    }

    @Test
    fun unOrigenCambiadoInvalidaSusProxiesViejos() {
        val engine = engine()
        val before = prepare(engine, simple())
        val oldFile = File(java.net.URI(before.media.single().uri))

        // El archivo se reemplazó en la misma ruta: otra huella.
        val replaced = projectOf(
            listOf(sourceMedia(fingerprint = "otra-huella")),
            videoTrack("v1", videoClip("c1", "m1", 0, 10_000_000, 5_000_000)),
        )
        val after = prepare(engine, replaced)

        assertThat(transcoder.jobs).hasSize(2)
        assertThat(oldFile.exists()).isFalse()
        assertThat(cachedFiles()).hasSize(1)
        assertThat(after.media.single().uri).isNotEqualTo(before.media.single().uri)
    }

    @Test
    fun otraMarcaDelArchivoTambienInvalida() {
        val engine = engine()
        stamp = "100:1"
        prepare(engine, simple())
        stamp = "100:2"
        prepare(engine, simple())
        assertThat(transcoder.jobs).hasSize(2)
        assertThat(cachedFiles()).hasSize(1)
    }

    @Test
    fun invalidarBorraLosProxiesDeUnMedioSinTocarLosDeOtro() {
        val engine = engine()
        reader.sources["file:///videos/m2.mp4"] = FakeFile()
        val both = projectOf(
            listOf(sourceMedia("m1"), sourceMedia("m2", uri = "file:///videos/m2.mp4")),
            videoTrack("v1", videoClip("c1", "m1", 0, 10_000_000, 2_000_000), videoClip("c2", "m2", 2_000_000, 10_000_000, 2_000_000)),
        )
        prepare(engine, both)
        engine.release()
        assertThat(cachedFiles()).hasSize(2)

        assertThat(runBlocking { engine.invalidate(sourceMedia("m1")) }).isEqualTo(1)
        assertThat(cachedFiles()).hasSize(1)
    }

    @Test
    fun laCacheAcotadaOmiteLoQueNoCabeYElClipLeeElOriginal() {
        val tiny = ProxyCache(File(folder.root, "tiny"), 1_000)
        val project = simple()
        assertThat(prepare(engine(tiny), project)).isEqualTo(project)
        assertThat(transcoder.jobs).isEmpty()
    }

    @Test
    fun laCacheSePodaAlSuperarSuLimiteSinTocarLoEnUso() {
        // Cada archivo ocupa 2 MB y la estimación de uno nuevo es de unos 3,6 MB: con 6 MB caben dos
        // generaciones (la que se reproduce y la siguiente), no tres.
        transcoder.outputBytes = 2_000_000
        val small = ProxyCache(File(folder.root, "small"), 6_000_000)
        val engine = engine(small)
        val a = prepare(engine, simple(startUs = 5_000_000))
        val fileA = File(java.net.URI(a.media.single().uri))
        val b = prepare(engine, simple(startUs = 20_000_000))
        val fileB = File(java.net.URI(b.media.single().uri))
        assertThat(fileA.exists()).isTrue()

        val c = prepare(engine, simple(startUs = 40_000_000))
        val fileC = File(java.net.URI(c.media.single().uri))

        // A ya no está en uso y era la más antigua: cae. B la lee el proyecto anterior: se conserva.
        assertThat(fileA.exists()).isFalse()
        assertThat(fileB.exists()).isTrue()
        assertThat(fileC.exists()).isTrue()
    }

    @Test
    fun conLaCacheLlenaDeLoQueSeEstaUsandoElNuevoRangoLeeElOriginal() {
        transcoder.outputBytes = 2_000_000
        val small = ProxyCache(File(folder.root, "small"), 5_000_000)
        val engine = engine(small)
        prepare(engine, simple(startUs = 5_000_000))
        val project = simple(startUs = 20_000_000)
        // 2 MB en uso + 3,6 MB estimados no caben en 5 MB: no se escribe nada y se usa el original.
        assertThat(prepare(engine, project)).isEqualTo(project)
        assertThat(transcoder.jobs).hasSize(1)
    }

    @Test
    fun dosPreparacionesSimultaneasDelMismoRangoCodificanUnaVez() {
        val engine = engine()
        val results = runBlocking {
            (1..4).map { async(Dispatchers.Default) { engine.prepare(simple(), 720) {} } }.awaitAll()
        }
        assertThat(transcoder.jobs).hasSize(1)
        assertThat(results.map { it.media.single().uri }.toSet()).hasSize(1)
        assertThat(cachedFiles()).hasSize(1)
    }

    @Test
    fun unProxyCorruptoEnCacheSeRegenera() {
        val engine = engine()
        val first = prepare(engine, simple())
        engine.release()
        File(java.net.URI(first.media.single().uri)).writeBytes(ByteArray(0))

        val again = prepare(engine, simple())
        assertThat(transcoder.jobs).hasSize(2)
        assertThat(File(java.net.URI(again.media.single().uri)).length()).isEqualTo(1024)
    }

    @Test
    fun elProyectoDevueltoNoMutaElOriginalAunConVariasPistas() {
        val project = projectOf(
            listOf(sourceMedia()),
            videoTrack("v1", videoClip("c1", "m1", 0, 10_000_000, 5_000_000)),
            videoTrack("v2", videoClip("c2", "m1", 0, 12_000_000, 3_000_000)),
        )
        val before = project.copy()
        val result = prepare(engine(), project)
        assertThat(project).isEqualTo(before)
        assertThat(transcoder.jobs).hasSize(1)
        assertThat(result.tracks.flatMap { it.clips }.map { it.mediaId }.toSet()).hasSize(1)
        assertThat(ProjectValidator.validate(result)).isEmpty()
    }
}
