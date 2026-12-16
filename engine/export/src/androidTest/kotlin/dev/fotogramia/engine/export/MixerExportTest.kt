package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Compressor
import dev.fotogramia.engine.model.Ducking
import dev.fotogramia.engine.model.Equalizer
import dev.fotogramia.engine.model.Keyframe
import dev.fotogramia.engine.model.MasterBus
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TrackMixer
import dev.fotogramia.engine.model.dbToGain
import dev.fotogramia.engine.model.gainToDb
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.sqrt

/**
 * Mezclador de audio (ADR-0018) medido en el archivo exportado: ganancia y atenuación de pista,
 * ecualizador, compresor, balance, limitador maestro y volumen con keyframes. Los tonos son
 * sintéticos; el nivel se mide como raíz cuadrática media tras decodificar el AAC.
 */
@RunWith(AndroidJUnit4::class)
class MixerExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val durationUs = 6_000_000L

    private fun tone(id: String, hz: Double = 440.0, amplitude: Double = 0.5, us: Long = durationUs): MediaRef =
        SyntheticMedia.audioRef(id, SyntheticMedia.sineWav(context, "mixer-$id", us, hz, amplitude), us)

    private val picture: MediaRef by lazy {
        SyntheticMedia.imageRef("pic", SyntheticMedia.solidPng(context, "mixer-pic", Color.DKGRAY))
    }

    private fun export(name: String, media: List<MediaRef>, audio: List<Track>, master: MasterBus = MasterBus.DEFAULT): File {
        val project = Project(
            id = "mixer-$name", name = name, canvas = SyntheticMedia.canvas(),
            media = listOf(picture) + media,
            tracks = listOf(Track("main", TrackKind.VIDEO, listOf(Clip("p", "pic", 0, 0, durationUs)))) + audio,
            master = master,
        )
        val output = File(context.cacheDir, "mixer/$name.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }
        return output
    }

    private fun rms(file: File, fromUs: Long, toUs: Long) = SyntheticMedia.audioRms(file, fromUs, toUs)

    private fun audio(id: String, mediaId: String, mixer: TrackMixer = TrackMixer.DEFAULT, start: Long = 0, length: Long = durationUs, volume: AnimatedValue = AnimatedValue.of(1f)) =
        Track(id, TrackKind.AUDIO, listOf(Clip("$id-c", mediaId, start, 0, length, volume = volume)), mixer = mixer)

    @Test
    fun gananciaYAtenuacionDeLaPista() {
        val music = tone("music", 440.0, 0.5)
        val voice = tone("voice", 1500.0, 0.05, 1_000_000)
        val ducking = Ducking("voz", amountDb = -12f, attackMs = 250f, releaseMs = 500f)
        val file = export(
            "ducking", listOf(music, voice),
            listOf(
                audio("musica", "music", TrackMixer(gainDb = -6f, ducking = ducking)),
                audio("voz", "voice", start = 3_000_000, length = 1_000_000),
            ),
        )
        val musicRms = 0.5 / sqrt(2.0) * dbToGain(-6f)
        val voiceRms = 0.05 / sqrt(2.0)
        val ducked = sqrt((musicRms * dbToGain(-12f)).let { it * it } + voiceRms * voiceRms)
        val before = rms(file, 500_000, 2_500_000)
        val during = rms(file, 3_200_000, 3_800_000)
        val after = rms(file, 5_000_000, 5_800_000)
        val message = "antes=$before durante=$during después=$after (esperado $musicRms y $ducked)"
        assertWithMessage(message).that(before).isWithin(musicRms * 0.12).of(musicRms)
        assertWithMessage(message).that(during).isWithin(ducked * 0.2).of(ducked)
        assertWithMessage(message).that(after).isWithin(musicRms * 0.12).of(musicRms)
        // A mitad de la rampa de ataque (125 ms antes de la voz) la música va por -6 dB.
        val ramp = rms(file, 2_855_000, 2_895_000)
        assertWithMessage("rampa=$ramp").that(ramp).isWithin(musicRms * 0.2).of(musicRms * dbToGain(-6f))
    }

    @Test
    fun ecualizadorAtenuaLosGraves() {
        val bass = tone("bass", 60.0, 0.5)
        val flat = rms(export("eq-flat", listOf(bass), listOf(audio("a", "bass"))), 1_000_000, 5_000_000)
        val cut = rms(export("eq-cut", listOf(bass), listOf(audio("a", "bass", TrackMixer(eq = Equalizer(lowDb = -12f))))), 1_000_000, 5_000_000)
        val db = gainToDb((cut / flat).toFloat())
        // El estante de 120 Hz con -12 dB deja un tono de 60 Hz entre -10 y -12 dB.
        assertWithMessage("plano=$flat cortado=$cut ($db dB)").that(db.toDouble()).isWithin(1.5).of(-11.0)
        val treble = tone("treble", 3000.0, 0.5)
        val kept = rms(export("eq-treble", listOf(treble), listOf(audio("a", "treble", TrackMixer(eq = Equalizer(lowDb = -12f))))), 1_000_000, 5_000_000)
        assertWithMessage("agudo con graves cortados=$kept").that(kept).isWithin(0.04).of(0.5 / sqrt(2.0))
    }

    @Test
    fun compresorBajaLoQueSuperaElUmbral() {
        val loud = tone("loud", 440.0, 0.9)
        val noLimiter = MasterBus(limiter = false)
        val reference = rms(export("comp-ref", listOf(loud), listOf(audio("a", "loud")), noLimiter), 1_000_000, 5_000_000)
        val compressor = Compressor(thresholdDb = -20f, ratio = 4f, attackMs = 1f, releaseMs = 50f, makeupDb = 0f)
        val squeezed = rms(export("comp", listOf(loud), listOf(audio("a", "loud", TrackMixer(compressor = compressor))), noLimiter), 1_000_000, 5_000_000)
        val db = gainToDb((squeezed / reference).toFloat())
        // Pico a -0,9 dBFS, 19,1 dB sobre el umbral: con relación 4 baja 19,1 * 3/4 = 14,3 dB.
        assertWithMessage("referencia=$reference comprimido=$squeezed ($db dB)").that(db.toDouble()).isWithin(2.0).of(-14.3)
    }

    @Test
    fun balanceLlevaUnMonoAUnCanal() {
        val mono = tone("mono", 440.0, 0.5)
        val file = export("pan", listOf(mono), listOf(audio("a", "mono", TrackMixer(pan = 1f))))
        val channels = SyntheticMedia.audioChannelRms(file, 1_000_000, 5_000_000)
        val full = 0.5 / sqrt(2.0)
        assertWithMessage("canales=${channels.toList()}").that(channels.size).isEqualTo(2)
        assertWithMessage("izquierdo=${channels[0]}").that(channels[0]).isLessThan(0.02)
        assertWithMessage("derecho=${channels[1]}").that(channels[1]).isWithin(full * 0.12).of(full)
        // Con otra pista mono sin balance, la mezcla de fuentes de uno y dos canales sigue en estéreo.
        val other = tone("other", 880.0, 0.25)
        val mixed = export("pan-mix", listOf(mono, other), listOf(audio("a", "mono", TrackMixer(pan = -1f)), audio("b", "other")))
        val both = SyntheticMedia.audioChannelRms(mixed, 1_000_000, 5_000_000)
        val left = sqrt(full * full + (0.25 / sqrt(2.0)).let { it * it })
        assertWithMessage("canales=${both.toList()}").that(both[0]).isWithin(left * 0.15).of(left)
        assertWithMessage("canales=${both.toList()}").that(both[1]).isWithin(0.25 / sqrt(2.0) * 0.2).of(0.25 / sqrt(2.0))
    }

    @Test
    fun limitadorMaestroContieneLaSuma() {
        val a = tone("sum-a", 440.0, 0.8)
        val b = tone("sum-b", 440.0, 0.8)
        // Dos tonos iguales en fase suman 1,6 de pico: el limitador lo deja en el techo de -1 dBFS.
        val limited = rms(export("limiter", listOf(a, b), listOf(audio("a", "sum-a"), audio("b", "sum-b"))), 1_000_000, 5_000_000)
        val expected = dbToGain(-1f) / sqrt(2.0)
        assertWithMessage("limitado=$limited esperado=$expected").that(limited).isWithin(expected * 0.1).of(expected)
    }

    @Test
    fun volumenConKeyframesSigueLaCurva() {
        val music = tone("ramp", 440.0, 0.5)
        val volume = AnimatedValue(keyframes = listOf(Keyframe(0, 0f), Keyframe(4_000_000, 1f)))
        val file = export("volume-keys", listOf(music), listOf(audio("a", "ramp", volume = volume)))
        val full = 0.5 / sqrt(2.0)
        val quarter = rms(file, 950_000, 1_050_000)
        val half = rms(file, 1_950_000, 2_050_000)
        val end = rms(file, 4_500_000, 5_500_000)
        val message = "1 s=$quarter 2 s=$half 5 s=$end"
        assertWithMessage(message).that(quarter).isWithin(full * 0.06).of(full * 0.25)
        assertWithMessage(message).that(half).isWithin(full * 0.06).of(full * 0.5)
        assertWithMessage(message).that(end).isWithin(full * 0.1).of(full)
    }

    /**
     * Curva de la línea de tiempo (ADR-0026): bajada a -12 dB entre dos pares de puntos, con
     * fundidos de entrada y de salida, como la deja el modo Curva.
     */
    @Test
    fun curvaDeVolumenConFundidos() {
        val music = tone("dip", 440.0, 0.5)
        val dip = 0.25f
        val volume = AnimatedValue(
            keyframes = listOf(Keyframe(1_000_000, 1f), Keyframe(1_500_000, dip), Keyframe(3_500_000, dip), Keyframe(4_000_000, 1f)),
        )
        val track = Track(
            "a", TrackKind.AUDIO,
            listOf(Clip("a-c", "dip", 0, 0, durationUs, volume = volume, fadeInUs = 500_000, fadeOutUs = 500_000)),
        )
        val file = export("volume-curve", listOf(music), listOf(track))
        val full = 0.5 / sqrt(2.0)
        val fadingIn = rms(file, 100_000, 200_000)
        val before = rms(file, 600_000, 900_000)
        val low = rms(file, 2_000_000, 3_000_000)
        val after = rms(file, 4_300_000, 5_300_000)
        val fadingOut = rms(file, 5_850_000, 5_950_000)
        val message = "entrada=$fadingIn antes=$before bajada=$low despues=$after salida=$fadingOut"
        assertWithMessage(message).that(before).isWithin(full * 0.1).of(full)
        assertWithMessage(message).that(low).isWithin(full * 0.06).of(full * dip)
        assertWithMessage(message).that(after).isWithin(full * 0.1).of(full)
        assertWithMessage(message).that(fadingIn).isLessThan(full * 0.45)
        assertWithMessage(message).that(fadingOut).isLessThan(full * 0.3)
    }
}
