package dev.fotogramia.engine.model.edit

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectCodec
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.SpeedMap
import dev.fotogramia.engine.model.SpeedRamp
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.math.abs
import kotlin.math.floor

class SpeedCommandsTest {

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true)
    private val other = MediaRef("w", "content://w", MediaKind.VIDEO, durationUs = 4_000_000)
    private val image = MediaRef("i", "file://i.png", MediaKind.IMAGE, durationUs = 0)
    private val frame = MediaRef("f", "file://frames/f.png", MediaKind.IMAGE, durationUs = 0, width = 1080, height = 1920)

    private val base = EditCommand.InsertMedia("main", listOf(video, other), listOf("a", "b")).apply(
        Project(id = "p", name = "p", canvas = Canvas(1080, 1920), tracks = listOf(Track("main", TrackKind.VIDEO))),
    )

    private fun Project.clip(id: String): Clip = tracks.flatMap { it.clips }.first { it.id == id }

    @Test
    fun `la duracion constante sigue la formula de Media3`() {
        val map = SpeedMap(10_000_000, 3.0, null)
        assertThat(map.timelineDurationUs).isEqualTo(floor(10_000_000 / 3f.toDouble()).toLong())
        assertThat(map.sourceOffsetAt(1_000_000)).isEqualTo(3_000_000)
        assertThat(map.clipTimeAt(3_000_000)).isEqualTo(1_000_000)
    }

    @Test
    fun `una rampa se discretiza en escalones de un cuadro y conserva la ida y vuelta`() {
        val ramp = SpeedRamp.of(0f to 0.5f, 1f to 4f)
        val map = SpeedMap(6_000_000, 1.0, ramp)
        val steps = map.stepsBetween(0, 6_000_000)
        assertThat(steps.first().first).isEqualTo(0)
        assertThat(steps.last().second).isEqualTo(6_000_000)
        assertThat(steps.all { it.second - it.first <= SpeedMap.STEP_US }).isTrue()
        // Lenta al principio y rápida al final.
        assertThat(map.speedAtSource(0)).isLessThan(0.6f)
        assertThat(map.speedAtSource(5_990_000)).isGreaterThan(3.9f)
        val expected = floor(steps.sumOf { (s, e, v) -> (e - s) / v.toDouble() }).toLong()
        assertThat(map.timelineDurationUs).isEqualTo(expected)
        for (clipUs in listOf(0L, 500_000L, 2_000_000L, map.timelineDurationUs - 1)) {
            val source = map.sourceOffsetAt(clipUs)
            assertThat(abs(map.clipTimeAt(source) - clipUs)).isAtMost(2)
        }
        // Un tramo dura lo mismo medido con sus escalones que con la diferencia de tiempos.
        val part = map.clipDurationOf(1_000_000, 4_000_000)
        assertThat(abs(part - (map.clipTimeAt(4_000_000) - map.clipTimeAt(1_000_000)))).isAtMost(2)
    }

    @Test
    fun `cortar una rampa y volver a unirla reproduce la curva`() {
        val ramp = SpeedRamp.PRESETS.getValue("Héroe")
        val left = ramp.slice(0f, 0.45f)
        val right = ramp.slice(0.45f, 1f)
        assertThat(left.speedAt(1f)).isWithin(1e-4f).of(ramp.speedAt(0.45f))
        assertThat(right.speedAt(0f)).isWithin(1e-4f).of(ramp.speedAt(0.45f))
        val joined = left.concat(right, 0.45f)
        for (p in listOf(0f, 0.2f, 0.45f, 0.5f, 0.55f, 0.9f, 1f)) {
            assertThat(joined.speedAt(p)).isWithin(1e-3f).of(ramp.speedAt(p))
        }
    }

    @Test
    fun `la velocidad cambia la duracion y la pista principal se reacomoda`() {
        val fast = SetSpeed("a", 2.0, null, keepPitch = true).apply(base)
        assertThat(fast.clip("a").timelineDurationUs).isEqualTo(5_000_000)
        assertThat(fast.clip("b").timelineStartUs).isEqualTo(5_000_000)
        assertThat(ProjectValidator.validate(fast)).isEmpty()
        val ramped = SetSpeed("a", 1.0, SpeedRamp.PRESETS.getValue("Montaje"), keepPitch = false).apply(base)
        assertThat(ramped.clip("a").timelineDurationUs).isLessThan(10_000_000)
        assertThat(ramped.clip("b").timelineStartUs).isEqualTo(ramped.clip("a").timelineEndUs)
        assertThat(ProjectCodec.decode(ProjectCodec.encode(ramped))).isEqualTo(ramped)
        assertThrows(EditException::class.java) { SetSpeed("a", 20.0, null, true).apply(base) }
    }

    @Test
    fun `imagenes y texto no cambian de velocidad`() {
        val withImage = EditCommand.InsertMedia("main", listOf(image), listOf("img")).apply(base)
        assertThrows(EditException::class.java) { SetSpeed("img", 2.0, null, true).apply(withImage) }
        val withText = AddToLayer.text("t", "tx", 0, 1_000_000, TextSpec("Hola")).apply(base)
        assertThrows(EditException::class.java) { SetSpeed("t", 2.0, null, true).apply(withText) }
        val forced = withImage.copy(tracks = withImage.tracks.map { tr -> tr.copy(clips = tr.clips.map { if (it.id == "img") it.copy(speed = 2.0) else it }) })
        assertThat(ProjectValidator.validate(forced).map { it::class.simpleName }).contains("SpeedNotAllowed")
    }

    @Test
    fun `dividir un clip con rampa conserva la duracion total y el cuadro del corte`() {
        val ramped = SetSpeed("a", 1.0, SpeedRamp.PRESETS.getValue("Bala"), keepPitch = true).apply(base)
        val clip = ramped.clip("a")
        val cut = clip.timelineStartUs + clip.timelineDurationUs / 3
        val sourceAtCut = clip.toSourceTime(cut)
        val split = EditCommand.Split("a", cut, "a2").apply(ramped)
        val first = split.clip("a")
        val second = split.clip("a2")
        assertThat(abs(first.timelineDurationUs + second.timelineDurationUs - clip.timelineDurationUs)).isAtMost(SpeedMap.STEP_US)
        assertThat(abs(second.toSourceTime(second.timelineStartUs) - sourceAtCut)).isAtMost(SpeedMap.STEP_US)
        val joined = EditCommand.Join("a", "a2").apply(split)
        assertThat(joined.clip("a").sourceDurationUs).isEqualTo(clip.sourceDurationUs)
        assertThat(abs(joined.clip("a").timelineDurationUs - clip.timelineDurationUs)).isAtMost(SpeedMap.STEP_US)
    }

    @Test
    fun `un clip invertido reproduce su tramo desde el final y se divide en orden de reproduccion`() {
        val trimmed = EditCommand.Trim("a", 1_000_000, 4_000_000).apply(base)
        val reversed = SetReversed("a", true).apply(trimmed)
        val clip = reversed.clip("a")
        assertThat(clip.toSourceTime(0)).isEqualTo(5_000_000)
        assertThat(clip.toSourceTime(3_000_000)).isEqualTo(2_000_000)
        val split = EditCommand.Split("a", 1_000_000, "a2").apply(reversed)
        assertThat(split.clip("a").sourceStartUs).isEqualTo(4_000_000)
        assertThat(split.clip("a").sourceDurationUs).isEqualTo(1_000_000)
        assertThat(split.clip("a2").sourceStartUs).isEqualTo(1_000_000)
        assertThat(split.clip("a2").toSourceTime(split.clip("a2").timelineStartUs)).isEqualTo(4_000_000)
        assertThat(EditCommand.Join("a", "a2").apply(split)).isEqualTo(reversed)
        val withImage = EditCommand.InsertMedia("main", listOf(image), listOf("img")).apply(base)
        assertThrows(EditException::class.java) { SetReversed("img", true).apply(withImage) }
    }

    @Test
    fun `congelar divide el clip e inserta la imagen en la principal`() {
        val frozen = FreezeFrame("a", 4_000_000, frame, "fz", "a2").apply(base)
        val ids = frozen.tracks.single().clips.map { it.id }
        assertThat(ids).containsExactly("a", "fz", "a2", "b").inOrder()
        assertThat(frozen.clip("fz").timelineStartUs).isEqualTo(4_000_000)
        assertThat(frozen.clip("fz").timelineDurationUs).isEqualTo(FreezeFrame.DEFAULT_FREEZE_US)
        assertThat(frozen.clip("a2").timelineStartUs).isEqualTo(7_000_000)
        assertThat(frozen.durationUs).isEqualTo(base.durationUs + FreezeFrame.DEFAULT_FREEZE_US)
        assertThat(ProjectValidator.validate(frozen)).isEmpty()
        // En el borde no divide: la imagen va antes del clip.
        val atStart = FreezeFrame("b", 10_000_000, frame, "fz", "b2").apply(base)
        assertThat(atStart.tracks.single().clips.map { it.id }).containsExactly("a", "fz", "b").inOrder()
    }

    @Test
    fun `congelar en una pista libre desplaza lo que sigue`() {
        val overlay = AddToLayer(TrackKind.VIDEO, Clip("o", "w", 1_000_000, 0, 4_000_000), "over", other).apply(base)
        val later = AddToLayer(TrackKind.VIDEO, Clip("o2", "w", 6_000_000, 0, 1_000_000), "over2").apply(overlay)
        val frozen = FreezeFrame("o", 2_000_000, frame, "fz", "o-b", durationUs = 1_000_000).apply(later)
        val track = frozen.tracks.first { t -> t.clips.any { it.id == "fz" } }
        assertThat(track.clips.map { it.id }).containsExactly("o", "fz", "o-b", "o2").inOrder()
        assertThat(frozen.clip("o-b").timelineStartUs).isEqualTo(3_000_000)
        assertThat(frozen.clip("o2").timelineStartUs).isEqualTo(7_000_000)
        assertThat(ProjectValidator.validate(frozen)).isEmpty()
    }
}
