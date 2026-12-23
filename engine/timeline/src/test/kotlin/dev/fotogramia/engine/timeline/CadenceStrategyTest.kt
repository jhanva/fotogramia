package dev.fotogramia.engine.timeline

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.SpeedPoint
import dev.fotogramia.engine.model.SpeedRamp
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import org.junit.Test

class CadenceStrategyTest {

    private fun video(id: String, fps: Double?) = MediaRef(
        id = id, uri = "file:///$id.mp4", kind = MediaKind.VIDEO, durationUs = 60_000_000,
        width = 3840, height = 2160,
        frameRateNum = fps?.let { (it * 100).toInt() } ?: 0, frameRateDen = if (fps == null) 1 else 100,
    )

    private fun project(
        media: List<MediaRef>,
        clips: List<Clip>,
        canvas: Canvas = Canvas(1920, 1080, 30, 1),
    ) = Project(id = "p", name = "p", canvas = canvas, media = media, tracks = listOf(Track("v", TrackKind.VIDEO, clips)))

    private fun clip(id: String, mediaId: String, speed: Double = 1.0, ramp: SpeedRamp? = null, start: Long = 0) =
        Clip(id, mediaId, start, 0, 4_000_000, speed = speed, speedRamp = ramp)

    private val exact = project(listOf(video("m", 60.0)), listOf(clip("c", "m", speed = 2.5)))

    @Test
    fun `el identificador de cada variante se reconoce y lo desconocido es la variante verificada`() {
        assertThat(CadenceStrategy.parse("effect")).isEqualTo(CadenceStrategy.EFFECT)
        assertThat(CadenceStrategy.parse("early+effect")).isEqualTo(CadenceStrategy.EARLY_AND_EFFECT)
        assertThat(CadenceStrategy.parse(" EARLY ")).isEqualTo(CadenceStrategy.EARLY_ONLY)
        assertThat(CadenceStrategy.parse(null)).isEqualTo(CadenceStrategy.EFFECT)
        assertThat(CadenceStrategy.parse("")).isEqualTo(CadenceStrategy.EFFECT)
        assertThat(CadenceStrategy.parse("early_only")).isEqualTo(CadenceStrategy.EFFECT)
        assertThat(CadenceStrategy.DEFAULT).isEqualTo(CadenceStrategy.EFFECT)
    }

    @Test
    fun `la variante de la propiedad de la JVM se lee al compilar y sin ella es la verificada`() {
        val previous = System.getProperty(CadenceStrategy.PROPERTY)
        try {
            System.clearProperty(CadenceStrategy.PROPERTY)
            assertThat(CadenceStrategy.configured()).isEqualTo(CadenceStrategy.EFFECT)
            System.setProperty(CadenceStrategy.PROPERTY, "early")
            assertThat(CadenceStrategy.configured()).isEqualTo(CadenceStrategy.EARLY_ONLY)
        } finally {
            if (previous == null) System.clearProperty(CadenceStrategy.PROPERTY) else System.setProperty(CadenceStrategy.PROPERTY, previous)
        }
    }

    @Test
    fun `la variante actual nunca pide el limitador de Media3`() {
        assertThat(CadenceStrategy.EFFECT.earlyFrameRate(exact, exact.tracks[0].clips[0])).isNull()
    }

    @Test
    fun `60 cuadros a 2,5x en un lienzo de 30 piden 30 al limitador, en las dos variantes con limitador`() {
        val clip = exact.tracks[0].clips[0]
        assertThat(CadenceStrategy.EARLY_AND_EFFECT.earlyFrameRate(exact, clip)).isEqualTo(30)
        assertThat(CadenceStrategy.EARLY_ONLY.earlyFrameRate(exact, clip)).isEqualTo(30)
    }

    @Test
    fun `una fuente de 59,94 a 2,5x sigue siendo decimacion exacta`() {
        val p = project(listOf(video("m", 59.94)), listOf(clip("c", "m", speed = 2.5)))
        assertThat(CadenceStrategy.EARLY_ONLY.earlyFrameRate(p, p.tracks[0].clips[0])).isEqualTo(30)
    }

    @Test
    fun `el valor pedido es la frecuencia del lienzo y no depende de la velocidad`() {
        val slow = project(listOf(video("m", 60.0)), listOf(clip("c", "m", speed = 1.0)))
        val fast = project(listOf(video("m", 60.0)), listOf(clip("c", "m", speed = 4.0)))
        assertThat(CadenceStrategy.EARLY_ONLY.earlyFrameRate(slow, slow.tracks[0].clips[0])).isEqualTo(30)
        assertThat(CadenceStrategy.EARLY_ONLY.earlyFrameRate(fast, fast.tracks[0].clips[0])).isEqualTo(30)
        val cinema = project(listOf(video("m", 60.0)), listOf(clip("c", "m", speed = 2.0)), Canvas(1920, 1080, 24, 1))
        assertThat(CadenceStrategy.EARLY_ONLY.earlyFrameRate(cinema, cinema.tracks[0].clips[0])).isEqualTo(24)
    }

    @Test
    fun `una relacion no entera no se limita temprano porque el limitador perderia cuadros`() {
        // 50 x 2,5 / 30 = 4,17; 60 x 1 / 24 = 2,5; 60 x 3 / 25 = 7,2: casos donde el modelo pierde cuadros ya aceptados.
        val cases = listOf(Triple(50.0, 2.5, 30), Triple(60.0, 1.0, 24), Triple(60.0, 3.0, 25))
        for ((fps, speed, canvasFps) in cases) {
            val p = project(listOf(video("m", fps)), listOf(clip("c", "m", speed = speed)), Canvas(1920, 1080, canvasFps, 1))
            assertThat(CadenceStrategy.EARLY_ONLY.earlyFrameRate(p, p.tracks[0].clips[0])).isNull()
        }
    }

    @Test
    fun `una fuente que no pasa del lienzo no se limita`() {
        val same = project(listOf(video("m", 30.0)), listOf(clip("c", "m")))
        val slower = project(listOf(video("m", 24.0)), listOf(clip("c", "m")))
        assertThat(CadenceStrategy.EARLY_ONLY.earlyFrameRate(same, same.tracks[0].clips[0])).isNull()
        assertThat(CadenceStrategy.EARLY_ONLY.earlyFrameRate(slower, slower.tracks[0].clips[0])).isNull()
    }

    @Test
    fun `una rampa de velocidad y un medio sin frecuencia medida no se limitan temprano`() {
        val ramp = SpeedRamp(listOf(SpeedPoint(0f, 1f), SpeedPoint(1f, 2.5f)))
        val ramped = project(listOf(video("m", 60.0)), listOf(clip("c", "m", ramp = ramp)))
        val unknown = project(listOf(video("m", null)), listOf(clip("c", "m", speed = 2.5)))
        assertThat(CadenceStrategy.EARLY_ONLY.earlyFrameRate(ramped, ramped.tracks[0].clips[0])).isNull()
        assertThat(CadenceStrategy.EARLY_ONLY.earlyFrameRate(unknown, unknown.tracks[0].clips[0])).isNull()
    }

    @Test
    fun `una imagen no se limita`() {
        val image = MediaRef("i", "file:///i.png", MediaKind.IMAGE, 3_000_000, 1920, 1080)
        val p = project(listOf(image), listOf(clip("c", "i")))
        assertThat(CadenceStrategy.EARLY_ONLY.earlyFrameRate(p, p.tracks[0].clips[0])).isNull()
    }

    @Test
    fun `la variante de solo limitador quita el efecto cuando basta y lo conserva cuando no`() {
        // Basta: una secuencia, rejilla entera, decimacion exacta.
        assertThat(CadenceStrategy.EARLY_ONLY.keepsCadenceEffect(exact, videoSequenceCount = 1)).isFalse()
        // Dos carriles (transiciones, fondo desenfocado): el efecto actúa sobre la salida del compositor.
        assertThat(CadenceStrategy.EARLY_ONLY.keepsCadenceEffect(exact, videoSequenceCount = 2)).isTrue()
        // Rejilla fraccionaria: el limitador de Media3 solo admite enteros.
        val ntsc = exact.copy(canvas = Canvas(1920, 1080, 30000, 1001))
        assertThat(CadenceStrategy.EARLY_ONLY.keepsCadenceEffect(ntsc, videoSequenceCount = 1)).isTrue()
        // Otro clip pasa del lienzo sin decimación exacta, o con frecuencia desconocida.
        val mixed = project(listOf(video("a", 60.0), video("b", 50.0)), listOf(clip("c1", "a", speed = 2.5), clip("c2", "b", speed = 2.5, start = 4_000_000)))
        assertThat(CadenceStrategy.EARLY_ONLY.keepsCadenceEffect(mixed, videoSequenceCount = 1)).isTrue()
        val unknown = project(listOf(video("a", 60.0), video("b", null)), listOf(clip("c1", "a", speed = 2.5), clip("c2", "b", start = 4_000_000)))
        assertThat(CadenceStrategy.EARLY_ONLY.keepsCadenceEffect(unknown, videoSequenceCount = 1)).isTrue()
        // Un clip que no pasa del lienzo no obliga a mantener el efecto.
        val slow = project(listOf(video("a", 60.0), video("b", 25.0)), listOf(clip("c1", "a", speed = 2.5), clip("c2", "b", start = 4_000_000)))
        assertThat(CadenceStrategy.EARLY_ONLY.keepsCadenceEffect(slow, videoSequenceCount = 1)).isFalse()
    }

    @Test
    fun `la variante actual y la mixta siempre llevan el efecto`() {
        for (strategy in listOf(CadenceStrategy.EFFECT, CadenceStrategy.EARLY_AND_EFFECT)) {
            assertThat(strategy.keepsCadenceEffect(exact, videoSequenceCount = 1)).isTrue()
            assertThat(strategy.keepsCadenceEffect(exact, videoSequenceCount = 2)).isTrue()
        }
    }

    // --- Copia del limitador de Media3 ---

    @Test
    fun `el limitador de Media3 deja pasar un cuadro de cada cinco y el primero fija la rejilla`() {
        val limiter = Media3EarlyLimiterModel(30)
        // 150 cuadros por segundo: uno cada 6667 us.
        val kept = (0 until 30).map { it * 6_667L }.filter { limiter.admitInput(it) }
        assertThat(kept).containsExactly(0L, 33_335L, 66_670L, 100_005L, 133_340L, 166_675L).inOrder()
    }

    @Test
    fun `el limitador de Media3 conserva el ultimo cuadro de la muestra aunque llegue antes de tiempo`() {
        val limiter = Media3EarlyLimiterModel(30)
        assertThat(limiter.admitInput(0)).isTrue()
        assertThat(limiter.admitInput(6_667)).isFalse()
        assertThat(limiter.admitInput(13_334, isLastSample = true)).isTrue()
    }

    @Test
    fun `tras un salto el limitador de Media3 olvida su rejilla`() {
        val limiter = Media3EarlyLimiterModel(30)
        assertThat(limiter.admitInput(1_000_000)).isTrue()
        assertThat(limiter.admitInput(1_006_667)).isFalse()
        limiter.onPositionReset()
        assertThat(limiter.admitInput(0)).isTrue()
        assertThat(limiter.admitOutput(0)).isTrue()
        assertThat(limiter.admitOutput(10_000)).isFalse()
        assertThat(limiter.admitOutput(33_333)).isTrue()
    }

    @Test
    fun `una fuente mas lenta que el limite pasa entera por el limitador de Media3`() {
        val limiter = Media3EarlyLimiterModel(30)
        // 24 cuadros por segundo: 41 667 us entre cuadros, mas que los 33 333 us del limite.
        assertThat((0 until 48).count { limiter.admitInput(it * 41_667L) }).isEqualTo(48)
    }
}
