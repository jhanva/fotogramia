package dev.fotogramia.feature.editor

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.engine.model.Compressor
import dev.fotogramia.engine.model.Ducking
import dev.fotogramia.engine.model.Equalizer
import dev.fotogramia.engine.model.MasterBus
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TrackMixer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class MixerSection(val label: String) { LEVEL("Nivel"), EQ("EQ"), COMPRESSOR("Compresor"), DUCKING("Atenuar") }

private const val MASTER = "__maestro__"

/**
 * Mezclador del proyecto (ADR-0018): un canal por pista con sonido (nivel y balance, ecualizador,
 * compresor y atenuación automática) y el bus maestro con su limitador.
 */
@Composable
fun MixerPanel(
    project: Project,
    onTrackMixer: (trackId: String, TrackMixer) -> Unit,
    onMaster: (MasterBus) -> Unit,
    onClose: () -> Unit,
) {
    val tracks = project.soundTracks
    var selectedId by remember { mutableStateOf(tracks.firstOrNull()?.id ?: MASTER) }
    var section by remember { mutableStateOf(MixerSection.LEVEL) }
    val track = tracks.firstOrNull { it.id == selectedId }
    Panel("Mezclador", onClose, maxHeight = 280.dp) {
        ChipRow {
            tracks.forEach { t -> Chip(trackName(project, t), t.id == selectedId) { selectedId = t.id } }
            Chip("Maestro", track == null) { selectedId = MASTER }
        }
        if (track == null) {
            MasterStrip(project.master, onMaster)
            return@Panel
        }
        ChipRow {
            MixerSection.entries.forEach { entry -> Chip(entry.label, section == entry) { section = entry } }
        }
        val mixer = track.mixer
        val commit = { next: TrackMixer -> onTrackMixer(track.id, next) }
        when (section) {
            MixerSection.LEVEL -> LevelSection(mixer, commit)
            MixerSection.EQ -> EqSection(mixer, commit)
            MixerSection.COMPRESSOR -> CompressorSection(mixer, commit)
            MixerSection.DUCKING -> DuckingSection(project, track, tracks, mixer, commit)
        }
        if (track.muted) Hint("La pista está silenciada.")
    }
}

@Composable
private fun LevelSection(mixer: TrackMixer, commit: (TrackMixer) -> Unit) {
    ValueSlider("Ganancia", mixer.gainDb, TrackMixer.MIN_GAIN_DB..TrackMixer.MAX_GAIN_DB, ::decibels, neutral = 0f) {
        commit(mixer.copy(gainDb = halfDb(it)))
    }
    ValueSlider("Balance", mixer.pan, -1f..1f, ::balance, neutral = 0f) { commit(mixer.copy(pan = snapCenter(it))) }
    ChipRow { Chip("Restablecer", mixer.gainDb == 0f && mixer.pan == 0f) { commit(mixer.copy(gainDb = 0f, pan = 0f)) } }
}

@Composable
private fun EqSection(mixer: TrackMixer, commit: (TrackMixer) -> Unit) {
    val eq = mixer.eq
    val set = { next: Equalizer -> commit(mixer.copy(eq = next)) }
    ChipRow {
        EQ_PRESETS.forEach { (label, preset) -> Chip(label, eq == preset) { set(preset) } }
    }
    val range = -Equalizer.MAX_DB..Equalizer.MAX_DB
    ValueSlider("Graves", eq.lowDb, range, ::decibels, neutral = 0f) { set(eq.copy(lowDb = halfDb(it))) }
    ValueSlider("Medios", eq.midDb, range, ::decibels, neutral = 0f) { set(eq.copy(midDb = halfDb(it))) }
    ValueSlider("Frecuencia", eq.midHz, Equalizer.MIN_MID_HZ..Equalizer.MAX_MID_HZ, ::hertz) {
        set(eq.copy(midHz = (it / 50f).roundToInt() * 50f))
    }
    ValueSlider("Agudos", eq.highDb, range, ::decibels, neutral = 0f) { set(eq.copy(highDb = halfDb(it))) }
}

@Composable
private fun CompressorSection(mixer: TrackMixer, commit: (TrackMixer) -> Unit) {
    val c = mixer.compressor
    val set = { next: Compressor? -> commit(mixer.copy(compressor = next)) }
    ChipRow {
        Chip("Apagado", c == null) { set(null) }
        COMPRESSOR_PRESETS.forEach { (label, preset) -> Chip(label, c == preset) { set(preset) } }
    }
    if (c == null) {
        Hint("Iguala el nivel: baja lo que supera el umbral según la relación.")
        return
    }
    ValueSlider("Umbral", c.thresholdDb, -60f..0f, ::decibels) { set(c.copy(thresholdDb = halfDb(it))) }
    ValueSlider("Relación", c.ratio, 1f..20f, { String.format(Locale.ROOT, "%.1f:1", it) }) { set(c.copy(ratio = (it * 2).roundToInt() / 2f)) }
    ValueSlider("Ataque", c.attackMs, 0.1f..200f, ::millis) { set(c.copy(attackMs = it.coerceAtLeast(0.1f))) }
    ValueSlider("Liberación", c.releaseMs, 10f..2000f, ::millis) { set(c.copy(releaseMs = it)) }
    ValueSlider("Compensar", c.makeupDb, 0f..24f, ::decibels) { set(c.copy(makeupDb = halfDb(it))) }
}

@Composable
private fun DuckingSection(project: Project, track: Track, tracks: List<Track>, mixer: TrackMixer, commit: (TrackMixer) -> Unit) {
    val ducking = mixer.ducking
    val triggers = tracks.filter { it.id != track.id }
    if (triggers.isEmpty()) {
        Hint("Añade otra pista con sonido (una voz) para bajar esta mientras suena.")
        return
    }
    SectionLabel("Bajar mientras suena")
    ChipRow {
        Chip("Nunca", ducking == null) { commit(mixer.copy(ducking = null)) }
        triggers.forEach { t ->
            Chip(trackName(project, t), ducking?.triggerTrackId == t.id) {
                commit(mixer.copy(ducking = (ducking ?: Ducking(t.id)).copy(triggerTrackId = t.id)))
            }
        }
    }
    if (ducking == null) return
    val set = { next: Ducking -> commit(mixer.copy(ducking = next)) }
    ValueSlider("Cantidad", ducking.amountDb, -40f..0f, ::decibels) { set(ducking.copy(amountDb = halfDb(it))) }
    ValueSlider("Ataque", ducking.attackMs, 0f..2000f, ::millis) { set(ducking.copy(attackMs = (it / 10f).roundToInt() * 10f)) }
    ValueSlider("Liberación", ducking.releaseMs, 0f..4000f, ::millis) { set(ducking.copy(releaseMs = (it / 10f).roundToInt() * 10f)) }
}

@Composable
private fun MasterStrip(master: MasterBus, onMaster: (MasterBus) -> Unit) {
    ValueSlider("Ganancia", master.gainDb, -24f..12f, ::decibels, neutral = 0f) { onMaster(master.copy(gainDb = halfDb(it))) }
    ChipRow {
        Chip("Limitador", master.limiter) { onMaster(master.copy(limiter = !master.limiter)) }
    }
    if (master.limiter) {
        ValueSlider("Techo", master.ceilingDb, -12f..0f, ::decibels) { onMaster(master.copy(ceilingDb = halfDb(it))) }
        Hint("El limitador evita que la mezcla supere el techo.")
    } else {
        Hint("Sin limitador, la suma de pistas puede recortar.")
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = FotogramiaColors.TextSecondary,
        modifier = Modifier.padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs),
    )
}

/** Nombre de la pista en el mezclador: la principal, y las demás numeradas por tipo. */
internal fun trackName(project: Project, track: Track): String {
    if (project.isMainTrack(track.id)) return "Principal"
    val sameKind = project.tracks.filter { it.kind == track.kind && !project.isMainTrack(it.id) }
    val n = sameKind.indexOfFirst { it.id == track.id } + 1
    return when (track.kind) {
        TrackKind.VIDEO -> "Capa $n"
        TrackKind.AUDIO -> "Audio $n"
        TrackKind.TEXT -> "Texto $n"
    }
}

private val EQ_PRESETS = listOf(
    "Plano" to Equalizer.FLAT,
    "Voz" to Equalizer(lowDb = -6f, midDb = 3f, midHz = 2500f, highDb = 2f),
    "Cálido" to Equalizer(lowDb = 3f, highDb = -2f),
    "Brillante" to Equalizer(highDb = 4f),
)

private val COMPRESSOR_PRESETS = listOf("Voz" to Compressor.VOICE, "Suave" to Compressor.GENTLE, "Fuerte" to Compressor.STRONG)

private fun halfDb(value: Float) = (value * 2).roundToInt() / 2f

private fun snapCenter(value: Float) = if (abs(value) < 0.05f) 0f else (value * 20).roundToInt() / 20f

private fun decibels(value: Float) = String.format(Locale.ROOT, "%+.1f dB", value).replace("+0.0", "0.0")

private fun hertz(value: Float) = if (value >= 1000f) String.format(Locale.ROOT, "%.1f kHz", value / 1000f) else "${value.roundToInt()} Hz"

private fun millis(value: Float) = "${value.roundToInt()} ms"

private fun balance(value: Float): String {
    val percent = (abs(value) * 100).roundToInt()
    return when {
        percent == 0 -> "Centro"
        value < 0 -> "I $percent"
        else -> "D $percent"
    }
}
