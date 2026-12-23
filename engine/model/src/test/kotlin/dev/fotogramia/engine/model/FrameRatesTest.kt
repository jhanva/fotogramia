package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.math.abs

/** Medida de la frecuencia de los medios, rejilla de cuadros y decisión de limitar cadencia. */
class FrameRatesTest {

    private fun times(fps: Double, count: Int = 120): List<Long> = List(count) { (it * 1_000_000.0 / fps).toLong() }

    // --- Medida ---

    @Test
    fun `reconoce las frecuencias estandar con y sin denominador 1001`() {
        assertThat(FrameRates.measure(times(24.0))).isEqualTo(MeasuredFrameRate(24, 1))
        assertThat(FrameRates.measure(times(25.0))).isEqualTo(MeasuredFrameRate(25, 1))
        assertThat(FrameRates.measure(times(30.0))).isEqualTo(MeasuredFrameRate(30, 1))
        assertThat(FrameRates.measure(times(50.0))).isEqualTo(MeasuredFrameRate(50, 1))
        assertThat(FrameRates.measure(times(60.0))).isEqualTo(MeasuredFrameRate(60, 1))
        assertThat(FrameRates.measure(times(24000.0 / 1001))).isEqualTo(MeasuredFrameRate(24000, 1001))
        assertThat(FrameRates.measure(times(30000.0 / 1001))).isEqualTo(MeasuredFrameRate(30000, 1001))
        assertThat(FrameRates.measure(times(60000.0 / 1001))).isEqualTo(MeasuredFrameRate(60000, 1001))
    }

    @Test
    fun `una fuente de 59,65 no se confunde con 60 ni con 59,94`() {
        val measured = FrameRates.measure(times(59.65))!!
        assertThat(measured.fps).isWithin(0.011).of(59.65)
        assertThat(measured).isNotEqualTo(MeasuredFrameRate(60, 1))
        assertThat(measured).isNotEqualTo(MeasuredFrameRate(60000, 1001))
        // Pero el modo automático la lleva al preset de 60.
        assertThat(FrameRates.nearestPreset(measured.fps)).isEqualTo(60)
    }

    @Test
    fun `el orden de lectura con cuadros B no altera la medida`() {
        // Orden de decodificación de un GOP IBBP: los tiempos de presentación llegan desordenados.
        val ordered = times(30.0, 60)
        val decodeOrder = ordered.chunked(3).flatMap { listOf(it[2], it[0], it[1]) }
        assertThat(FrameRates.measure(decodeOrder)).isEqualTo(MeasuredFrameRate(30, 1))
    }

    @Test
    fun `una muestra suelta no mueve la mediana`() {
        val withOutlier = times(30.0) + 9_000_000_000L
        assertThat(FrameRates.measure(withOutlier)).isEqualTo(MeasuredFrameRate(30, 1))
    }

    @Test
    fun `sin tiempos suficientes no hay medida`() {
        assertThat(FrameRates.measure(emptyList())).isNull()
        assertThat(FrameRates.measure(listOf(0L, 33_333L))).isNull()
        assertThat(FrameRates.measure(listOf(5L, 5L, 5L, 5L))).isNull()
        assertThat(FrameRates.fromFps(Double.NaN)).isNull()
        assertThat(FrameRates.fromFps(0.0)).isNull()
        assertThat(FrameRates.fromFps(5000.0)).isNull()
    }

    // --- Presets y automático ---

    @Test
    fun `el preset mas cercano se elige en proporcion`() {
        assertThat(FrameRates.nearestPreset(23.976)).isEqualTo(24)
        assertThat(FrameRates.nearestPreset(29.97)).isEqualTo(30)
        assertThat(FrameRates.nearestPreset(48.0)).isEqualTo(50)
        assertThat(FrameRates.nearestPreset(59.94)).isEqualTo(60)
        assertThat(FrameRates.nearestPreset(119.88)).isEqualTo(60)
        assertThat(FrameRates.nearestPreset(15.0)).isEqualTo(24)
        assertThat(FrameRates.nearestPreset(27.0)).isEqualTo(25)
        assertThat(FrameRates.nearestPreset(28.0)).isEqualTo(30)
        assertThrows(IllegalArgumentException::class.java) { FrameRates.nearestPreset(0.0) }
    }

    private fun video(id: String, fps: Double?) = MediaRef(
        id, "content://$id", MediaKind.VIDEO, durationUs = 10_000_000,
        frameRateNum = fps?.let { FrameRates.fromFps(it)!!.num } ?: 0,
        frameRateDen = fps?.let { FrameRates.fromFps(it)!!.den } ?: 1,
    )

    private fun project(
        clips: List<Pair<String, Clip>>,
        media: List<MediaRef>,
        canvas: Canvas = Canvas(1080, 1920),
    ) = Project(
        id = "p", name = "p", canvas = canvas, media = media,
        tracks = listOf(Track("main", TrackKind.VIDEO, clips.map { it.second })),
    )

    private fun clip(id: String, media: String, start: Long, speed: Double = 1.0, ramp: SpeedRamp? = null) =
        Clip(id, media, start, 0, 2_000_000, speed = speed, speedRamp = ramp)

    @Test
    fun `automatico toma el primer video de la pista principal con frecuencia conocida`() {
        val p = project(
            listOf("a" to clip("c1", "unknown", 0), "b" to clip("c2", "fast", 2_000_000)),
            listOf(video("unknown", null), video("fast", 59.65)),
        )
        assertThat(FrameRates.autoFor(p)).isEqualTo(60)
        assertThat(FrameRates.autoFor(p.copy(media = listOf(video("unknown", null), video("fast", null))))).isNull()
    }

    @Test
    fun `follow solo actua en modo automatico y no toca un proyecto fijo`() {
        val clips = listOf("a" to clip("c1", "m", 0))
        val fixed = project(clips, listOf(video("m", 25.0)))
        assertThat(FrameRates.follow(fixed)).isSameInstanceAs(fixed)
        val auto = fixed.copy(canvas = fixed.canvas.copy(frameRateAuto = true))
        val followed = FrameRates.follow(auto)
        assertThat(followed.canvas.frameRateNum).isEqualTo(25)
        assertThat(followed.canvas.frameRateDen).isEqualTo(1)
        assertThat(followed.canvas.frameRateAuto).isTrue()
        assertThat(FrameRates.follow(followed)).isSameInstanceAs(followed)
    }

    // --- Necesidad de limitar cuadros ---

    @Test
    fun `un video de 60 en un lienzo de 30 necesita limitar y uno de 30 no`() {
        val clips = listOf("a" to clip("c1", "m", 0))
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 60.0))))).isTrue()
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 59.65))))).isTrue()
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 30.0))))).isFalse()
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 29.97))))).isFalse()
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 24.0))))).isFalse()
    }

    @Test
    fun `la velocidad multiplica los cuadros que entrega la fuente`() {
        val media = listOf(video("m", 59.65))
        // El caso medido: 59,65 a 2,5x llegan a 149 cuadros por segundo a un lienzo de 30.
        val fast = project(listOf("a" to clip("c1", "m", 0, speed = 2.5)), media)
        assertThat(FrameRates.needsCadence(fast)).isTrue()
        // A 60 cuadros de lienzo, 59,65 a velocidad normal no excede, a 1,5x sí.
        val canvas60 = Canvas(1080, 1920, 60, 1)
        assertThat(FrameRates.needsCadence(project(listOf("a" to clip("c1", "m", 0)), media, canvas60))).isFalse()
        assertThat(FrameRates.needsCadence(project(listOf("a" to clip("c1", "m", 0, speed = 1.5)), media, canvas60))).isTrue()
        // Una fuente de 24 a 1,5x no pasa de 36 y no excede un lienzo de 60.
        assertThat(FrameRates.needsCadence(project(listOf("a" to clip("c1", "m", 0, speed = 1.5)), listOf(video("m", 24.0)), canvas60))).isFalse()
    }

    @Test
    fun `una rampa cuenta por su punto mas rapido`() {
        val ramp = SpeedRamp.of(0f to 1f, 0.5f to 3f, 1f to 1f)
        assertThat(FrameRates.maxSpeed(clip("c", "m", 0, ramp = ramp))).isEqualTo(3.0)
        val p = project(listOf("a" to clip("c", "m", 0, ramp = ramp)), listOf(video("m", 24.0)), Canvas(1080, 1920, 50, 1))
        assertThat(FrameRates.needsCadence(p)).isTrue()
    }

    @Test
    fun `un medio sin medida siempre se limita al lienzo`() {
        val media = listOf(video("m", null))
        // Importaciones antiguas: un video de 60 a velocidad normal en un lienzo de 30 debe limitarse
        // aunque no se sepa su frecuencia.
        assertThat(FrameRates.needsCadence(project(listOf("a" to clip("c", "m", 0)), media))).isTrue()
        assertThat(FrameRates.needsCadence(project(listOf("a" to clip("c", "m", 0, speed = 2.5)), media))).isTrue()
        for (fps in FrameRates.PRESETS) {
            assertThat(FrameRates.needsCadence(project(listOf("a" to clip("c", "m", 0)), media, Canvas(1080, 1920, fps, 1)))).isTrue()
        }
        assertThat(FrameRates.unmeasuredVideos(project(listOf("a" to clip("c", "m", 0)), media)).map { it.id }).containsExactly("m")
        // Un medio sin medida que ningún clip usa no obliga a nada.
        val unused = project(listOf("a" to clip("c", "other", 0)), listOf(video("m", null), video("other", 30.0)))
        assertThat(FrameRates.needsCadence(unused)).isFalse()
        assertThat(FrameRates.hasUnmeasuredVideo(unused)).isFalse()
    }

    @Test
    fun `no hay margen, cualquier frecuencia por encima de la elegida se limita`() {
        val clips = listOf("a" to clip("c", "m", 0))
        // Lo que el margen del 2 % dejaba pasar: 30,5 y 30,1 en un lienzo de 30, 61 en uno de 60.
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 30.5))))).isTrue()
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 30.1))))).isTrue()
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 61.0)), Canvas(1080, 1920, 60, 1)))).isTrue()
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 25.5)), Canvas(1080, 1920, 25, 1)))).isTrue()
        // Velocidad por encima de 1 con la fuente justo en el lienzo.
        assertThat(FrameRates.needsCadence(project(listOf("a" to clip("c", "m", 0, speed = 1.01)), listOf(video("m", 30.0))))).isTrue()
        // En el lienzo o por debajo no se limita.
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 30.0))))).isFalse()
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 29.99))))).isFalse()
        assertThat(FrameRates.needsCadence(project(clips, listOf(video("m", 61.0)), Canvas(1080, 1920, 120, 1)))).isFalse()
    }

    @Test
    fun `las tasas fraccionarias se comparan exactas`() {
        fun fractional(num: Int, den: Int) = MediaRef("m", "content://m", MediaKind.VIDEO, durationUs = 10_000_000, frameRateNum = num, frameRateDen = den)
        val clips = listOf("a" to clip("c", "m", 0))
        // 30 sobre un lienzo de 29,97 excede; 29,97 sobre uno de 30 no.
        assertThat(FrameRates.needsCadence(project(clips, listOf(fractional(30, 1)), Canvas(1080, 1920, 30000, 1001)))).isTrue()
        assertThat(FrameRates.needsCadence(project(clips, listOf(fractional(30000, 1001)), Canvas(1080, 1920, 30, 1)))).isFalse()
        // La misma fracción, también sin simplificar, es la misma frecuencia: no se limita.
        assertThat(FrameRates.needsCadence(project(clips, listOf(fractional(30000, 1001)), Canvas(1080, 1920, 30000, 1001)))).isFalse()
        assertThat(FrameRates.needsCadence(project(clips, listOf(fractional(60000, 2002)), Canvas(1080, 1920, 30000, 1001)))).isFalse()
        assertThat(FrameRates.needsCadence(project(clips, listOf(fractional(120000, 1001)), Canvas(1080, 1920, 120000, 1001)))).isFalse()
        // 59,94 sobre 24000/1001 y 60 sobre 59,94 exceden; 23,976 sobre 24 no.
        assertThat(FrameRates.needsCadence(project(clips, listOf(fractional(60000, 1001)), Canvas(1080, 1920, 24000, 1001)))).isTrue()
        assertThat(FrameRates.needsCadence(project(clips, listOf(fractional(60, 1)), Canvas(1080, 1920, 60000, 1001)))).isTrue()
        assertThat(FrameRates.needsCadence(project(clips, listOf(fractional(24000, 1001)), Canvas(1080, 1920, 24, 1)))).isFalse()
        // Velocidad fraccionaria: 24 a 1,25x son 30, justo el lienzo, y a 1,2501 lo superan.
        assertThat(FrameRates.needsCadence(project(listOf("a" to clip("c", "m", 0, speed = 1.25)), listOf(fractional(24, 1))))).isFalse()
        assertThat(FrameRates.needsCadence(project(listOf("a" to clip("c", "m", 0, speed = 1.2501)), listOf(fractional(24, 1))))).isTrue()
        assertThat(FrameRates.exceeds(30.0, 30.0)).isFalse()
        assertThat(FrameRates.exceeds(30.0000001, 30.0)).isTrue()
    }

    @Test
    fun `imagenes y pistas ocultas no cuentan`() {
        val image = MediaRef("i", "content://i", MediaKind.IMAGE, durationUs = 0)
        val hidden = Track("t2", TrackKind.VIDEO, listOf(clip("c2", "m", 0, speed = 4.0)), hidden = true)
        val p = Project(
            id = "p", name = "p", canvas = Canvas(1080, 1920),
            media = listOf(image, video("m", 60.0)),
            tracks = listOf(Track("main", TrackKind.VIDEO, listOf(clip("c1", "i", 0))), hidden),
        )
        assertThat(FrameRates.needsCadence(p)).isFalse()
    }

    // --- Rejilla ---

    @Test
    fun `la rejilla de 30000 sobre 1001 no acumula error en una hora`() {
        val grid = FrameGrid(30000, 1001)
        var worst = 0.0
        for (slot in listOf(1L, 2L, 29L, 30L, 1000L, 107_892L, 215_784L)) {
            val exact = slot * 1_000_000.0 * 1001 / 30000
            worst = maxOf(worst, abs(grid.timeUs(slot) - exact))
        }
        assertThat(worst).isAtMost(0.5)
        // Una hora de 29,97 son 107 892 cuadros y 3 600 000 000 us redondeados una sola vez.
        assertThat(grid.timeUs(107_892)).isEqualTo(3_599_996_400L)
        assertThat(grid.frameDurationUs).isEqualTo(33_367L)
    }

    @Test
    fun `slotAt y timeUs son coherentes en todas las frecuencias del editor`() {
        for (fps in FrameRates.PRESETS + listOf(0)) {
            val grid = if (fps == 0) FrameGrid(60000, 1001) else FrameGrid(fps, 1)
            for (slot in 0L..2000L step 7) {
                // timeUs redondea al microsegundo, así que el cuadro se reconoce con un microsegundo de margen.
                assertThat(grid.slotAt(grid.timeUs(slot), toleranceUs = 1)).isEqualTo(slot)
                assertThat(grid.slotAt(grid.timeUs(slot) - 2)).isEqualTo(maxOf(slot - 1, -1))
            }
        }
    }

    @Test
    fun `las fracciones equivalentes dan la misma rejilla`() {
        assertThat(FrameGrid(60, 2)).isEqualTo(FrameGrid(30, 1))
        assertThat(FrameGrid(24000, 1001)).isNotEqualTo(FrameGrid(24, 1))
        assertThat(FrameGrid(24000, 1001).roundedFps).isEqualTo(24)
        assertThat(FrameGrid(30000, 1001).roundedFps).isEqualTo(30)
        assertThat(FrameGrid(60000, 1001).roundedFps).isEqualTo(60)
        assertThrows(IllegalArgumentException::class.java) { FrameGrid(0, 1) }
    }
}
